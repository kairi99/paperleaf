// SPDX-License-Identifier: GPL-3.0-or-later
// Owns the camera stream: opens it, closes it when the page is hidden, reopens it on return, reports failures.
export interface VideoLike { srcObject: MediaProvider | null; play(): Promise<void> }
export interface DocLike {
  readonly visibilityState: string
  addEventListener(t: 'visibilitychange', f: () => void): void
  removeEventListener(t: 'visibilitychange', f: () => void): void
}

export const CONSTRAINTS: MediaStreamConstraints = {
  video: { facingMode: 'environment', width: { ideal: 3840 }, height: { ideal: 2160 } },
}

export class CameraStream {
  stream: MediaStream | null = null
  private gen = 0 // bumps on every start/stop so a slow getUserMedia that returns late is dropped

  constructor(
    private media: Pick<MediaDevices, 'getUserMedia'> | undefined,
    private video: VideoLike,
    private doc: DocLike,
    private onError: (e: unknown) => void,
    private onStream: (s: MediaStream) => void = () => {},
  ) {
    this.onVis = this.onVis.bind(this)
    doc.addEventListener('visibilitychange', this.onVis)
  }

  async start(): Promise<void> {
    if (this.stream) return
    const gen = ++this.gen
    try {
      if (!this.media) throw new Error('no camera API')
      const s = await this.media.getUserMedia(CONSTRAINTS)
      if (gen !== this.gen) { s.getTracks().forEach((t) => t.stop()); return }
      this.stream = s
      this.video.srcObject = s
      await this.video.play()
      this.onStream(s)
    } catch (e) {
      this.stop()
      this.onError(e)
    }
  }

  stop(): void {
    this.gen++
    this.stream?.getTracks().forEach((t) => t.stop())
    this.stream = null
    this.video.srcObject = null
  }

  dispose(): void { this.stop(); this.doc.removeEventListener('visibilitychange', this.onVis) }

  private onVis(): void {
    if (this.doc.visibilityState === 'hidden') this.stop()
    else void this.start()
  }
}
