// SPDX-License-Identifier: GPL-3.0-or-later
// The ID-card capture steps, as in Android's CameraSessionState (cardMode, waitingCard): the front makes a one-sided card
// page at once; the next capture is its back, unless the person skips it or goes back to Document mode.
import type { Page } from '../state'

export type Added = 'page' | 'front' | 'back'

export class CardFlow {
  cardMode = false
  /** The card page whose back is expected next. */
  waiting: Page | null = null

  setCardMode(on: boolean) { this.cardMode = on; if (!on) this.waiting = null }
  skipBack() { this.waiting = null }

  /** Files a captured page: a plain page, the front of a card (pushed), or the back of the waiting card (not pushed, no outline needed). */
  add(pages: Page[], captured: Page): Added {
    if (this.waiting) {
      const { original, quad, rotation, detected } = captured
      this.waiting.back = { original, quad, rotation, ...(detected && { detected }) }
      delete this.waiting.rendered
      this.waiting = null
      return 'back'
    }
    if (!this.cardMode) { pages.push(captured); return 'page' }
    captured.card = true; pages.push(captured); this.waiting = captured
    return 'front'
  }
}
