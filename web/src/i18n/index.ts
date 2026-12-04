// SPDX-License-Identifier: GPL-3.0-or-later
// Every UI string goes through t(). {0}, {1} are filled from the arguments; "key_one" is used when the first argument is 1.
import en from './en.json'
import es from './es.json'

export const lang: 'en' | 'es' = navigator.language.toLowerCase().startsWith('es') ? 'es' : 'en'
if (typeof document !== 'undefined') document.documentElement.lang = lang
const table: Record<string, string> = lang === 'es' ? es : en

export type Key = keyof typeof en
export function t(k: Key, ...a: (string | number)[]): string {
  const s = (a[0] === 1 && table[`${k}_one`]) || table[k]
  return s.replace(/\{(\d)\}/g, (_, i) => String(a[+i]))
}
