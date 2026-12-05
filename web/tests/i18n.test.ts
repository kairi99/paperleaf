import { expect, test } from 'vitest'
import en from '../src/i18n/en.json'
import es from '../src/i18n/es.json'

// Strings that are the same in both languages on purpose (none yet; add the key with a reason).
const SAME = new Set<string>(['build', 'eco', 'formatPdf', 'manual', 'zoom']) // build: version label, no words; eco: the same word in Spanish; formatPdf: PDF is PDF; manual, zoom: the same word in Spanish

test('allStringsTranslated', () => {
  expect(Object.keys(es).sort()).toEqual(Object.keys(en).sort())
  for (const [k, v] of Object.entries(en)) {
    const s = (es as Record<string, string>)[k]
    expect(s.trim(), k).not.toBe('')
    expect(s.match(/\{\d\}/g)?.sort(), `${k} placeholders`).toEqual(v.match(/\{\d\}/g)?.sort())
    if (!SAME.has(k)) expect(s, `${k} is not translated`).not.toBe(v)
  }
})
