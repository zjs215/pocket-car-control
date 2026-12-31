#!/usr/bin/env node
// Build & verification helper for the Huami / Amazfit (Zepp OS) Mini Program (`zepp/`).
// Note: `@zeppos/zeus-cli` v1.10+ requires Node.js >= 22 for `zeus build` (unit tests run on Node 18+).
// Usage: `node scripts/build-zepp-watch.mjs`

import { execSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..')
const zeppDir = path.join(repoRoot, 'zepp')
const appJsonPath = path.join(zeppDir, 'app.json')

const appJson = JSON.parse(fs.readFileSync(appJsonPath, 'utf8'))
const versionName = appJson?.app?.version?.name || '0.1.0'
const roundCount = appJson?.targets?.round?.platforms?.length || 0
const squareCount = appJson?.targets?.square?.platforms?.length || 0

console.log(`[zepp] Building Pocket Car Control Zepp OS Mini Program v${versionName} (${roundCount} round + ${squareCount} square targets)...`)

const nodeMajor = Number(process.versions.node.split('.')[0])
if (nodeMajor < 22) {
  console.error(`[zepp] @zeppos/zeus-cli requires Node.js >= 22.0.0 (detected ${process.version}). Please switch to Node 22+.`)
  process.exit(1)
}

execSync('node scripts/sync-wear-session-core.mjs --check', { cwd: repoRoot, stdio: 'inherit' })

if (!fs.existsSync(path.join(zeppDir, 'node_modules', '@zeppos', 'zeus-cli'))) {
  console.log('[zepp] Installing @zeppos/zeus-cli dependencies...')
  execSync('npm install --no-audit --no-fund --no-package-lock', { cwd: zeppDir, stdio: 'inherit' })
}

const distDir = path.join(zeppDir, 'dist')
if (fs.existsSync(distDir)) {
  fs.rmSync(distDir, { recursive: true, force: true })
}

execSync('npm test', { cwd: zeppDir, stdio: 'inherit' })
execSync('npm run build', { cwd: zeppDir, stdio: 'inherit' })

if (fs.existsSync(distDir)) {
  const files = fs.readdirSync(distDir).filter((f) => f.endsWith('.zab') || f.endsWith('.zpk'))
  console.log('[zepp] Build artifacts ready in zepp/dist/:', files.join(', '))
}
