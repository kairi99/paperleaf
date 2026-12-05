// SPDX-License-Identifier: GPL-3.0-or-later
// Port of safeFileName / cleanName in the Android app's export/ExportModel.kt.
const MAX_NAME = 80
const ILLEGAL = '\\/:*?"<>|'

function cleanName(name: string): string {
  let s = ''
  for (const ch of name.trim().normalize('NFC')) {
    const cp = ch.codePointAt(0)!
    if (cp < 0x20 || cp === 0x7f || (cp < 0x80 && ILLEGAL.includes(ch))) s += '-'
    else if (/^[\p{So}\p{Cs}]$/u.test(ch)) continue
    else if (cp === 0x200d || (cp >= 0xfe00 && cp <= 0xfe0f) || (cp >= 0xe0100 && cp <= 0xe01ef)) continue
    else s += ch
  }
  s = s.replace(/-{2,}/g, '-').replace(/ {2,}/g, ' ').replace(/^[. ]+/, '').replace(/[. ]+$/, '')
  if (s.length > MAX_NAME) {
    const hi = s.charCodeAt(MAX_NAME - 1)
    s = s.slice(0, hi >= 0xd800 && hi <= 0xdbff ? MAX_NAME - 1 : MAX_NAME).replace(/[. ]+$/, '')
  }
  return s
}

export function safeFileName(name: string, ext: string, fallback: string): string {
  return `${cleanName(name) || cleanName(fallback) || 'Scan'}.${ext}`
}

/** The file name without its extension, as safeFileName makes it (Android baseName). */
export const baseName = (name: string, fallback: string) => safeFileName(name, 'x', fallback).slice(0, -2)
