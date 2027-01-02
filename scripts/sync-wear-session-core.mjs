#!/usr/bin/env node
// Synchronizes or checks the canonical wearable session state machine (`protocol/wear-garage-session-core.mjs`)
// into BlueOS (`vivo/watch/src/lib/wear-session-core.mjs`), Zepp OS (`zepp/shared/wear-session-core.mjs`),
// HarmonyOS Lite Wearable (`huawei/watch-lite/entry/src/main/js/MainAbility/lib/wear-session-core.mjs`),
// and HarmonyOS NEXT Stage Wearable (`huawei/watch/entry/src/main/ets/lib/wear-session-core.js`)
// source trees so each platform packager (`blueos-pack` / `zeus build` / `hvigorw`) bundles self-contained
// ES2015 modules with zero manual drift.
//
// Usage:
//   node scripts/sync-wear-session-core.mjs          # write synced copies
//   node scripts/sync-wear-session-core.mjs --check  # fail if any target differs from canonical source

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..')

const canonicalRel = 'protocol/wear-garage-session-core.mjs'
const canonicalPath = path.join(repoRoot, canonicalRel)

const targets = [
  'vivo/watch/src/lib/wear-session-core.mjs',
  'zepp/shared/wear-session-core.mjs',
  'huawei/watch-lite/entry/src/main/js/MainAbility/lib/wear-session-core.mjs',
  'huawei/watch/entry/src/main/ets/lib/wear-session-core.js'
]

const BANNER =
  '// @generated from protocol/wear-garage-session-core.mjs — DO NOT EDIT DIRECTLY.\n' +
  '// Run `node scripts/sync-wear-session-core.mjs` after modifying the canonical source.\n\n'

function normalizeLf(text) {
  return text.replace(/\r\n/g, '\n')
}

const sourceBody = normalizeLf(fs.readFileSync(canonicalPath, 'utf8'))
const expectedOutput = BANNER + sourceBody
const checkOnly = process.argv.includes('--check')

const drifted = []
for (const rel of targets) {
  const targetPath = path.join(repoRoot, rel)
  if (checkOnly) {
    if (!fs.existsSync(targetPath)) {
      drifted.push(`${rel} (missing)`)
      continue
    }
    const current = normalizeLf(fs.readFileSync(targetPath, 'utf8'))
    if (current !== expectedOutput) {
      drifted.push(rel)
    }
  } else {
    fs.mkdirSync(path.dirname(targetPath), { recursive: true })
    fs.writeFileSync(targetPath, expectedOutput, 'utf8')
    console.log(`[wear-session-core] Synced ${rel}`)
  }
}

if (checkOnly) {
  if (drifted.length > 0) {
    console.error(
      `[wear-session-core] Drift detected against ${canonicalRel}: ${drifted.join(', ')}.\n` +
      'Run `node scripts/sync-wear-session-core.mjs` to synchronize.'
    )
    process.exit(1)
  }
  console.log(`[wear-session-core] Verified ${targets.length} wearable targets match ${canonicalRel}.`)
}
