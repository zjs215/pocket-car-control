import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'

// blueos-pack silently drops imports after the first inline rule. Read in compiler order
// so Lite opacity checks and device CSS guards also cover the staged stylesheets.
export function garageStyles(srcRoot, page = 'index.ux') {
  const dir = path.join(srcRoot, 'Garage')
  const ux = fs.readFileSync(path.join(dir, page), 'utf8')
  let inline = ux.match(/<style>([\s\S]*?)<\/style>/)[1]
  const sheets = []
  for (;;) {
    const rule = inline.match(/^\s*@import\s+['"]([^'"]+)['"]\s*;/)
    if (!rule) break
    sheets.push(fs.readFileSync(path.join(dir, rule[1]), 'utf8'))
    inline = inline.slice(rule[0].length)
  }
  assert.doesNotMatch(inline, /@import\b/, 'BlueOS imports must precede inline styles')
  return [...sheets, inline].join('\n')
}
