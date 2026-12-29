// Stage the single-page GT build used for the signed hardware test package.
// The private packer replaces the scripts by basename in the existing Lite resource bundle.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
import { execFileSync } from 'node:child_process'
import { assertGtScript } from '../../../scripts/lib/gt-no-regexp.mjs'
import { GT_COMPILED_JS_BUDGET_BYTES, GT_EXPECTED_COMPILED_BUNDLES } from '../../../scripts/lib/split-huawei-gt.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const output = process.argv[2]
if (!output || path.resolve(output) === here) throw new Error('Pass a separate private staging directory')
const deps = createRequire(path.join(here, '../../../band/package.json'))
const { minify } = deps('terser')
const acorn = deps('acorn')
const source = fs.readFileSync(path.join(here, 'index.js'), 'utf8')
assertGtScript(source, acorn)
// The Lite loader consumes the completion value. Keep the returning IIFE intact.
const { code } = await minify(source, { ecma: 5, compress: false, mangle: true })
const stub = 'new ViewModel({onCreate:function(){},onDestroy:function(){}});'
fs.mkdirSync(output, { recursive: true })
for (const label of GT_EXPECTED_COMPILED_BUNDLES) {
  const name = path.basename(label)
  const script = name === 'index.js' ? code : stub
  assertGtScript(script, acorn)
  if (Buffer.byteLength(script) > GT_COMPILED_JS_BUDGET_BYTES) throw new Error('Oversized ' + name)
  fs.writeFileSync(path.join(output, name), script)
}
execFileSync(process.execPath, [path.join(here, 'verify.cjs'), path.resolve(output, 'index.js')], { stdio: 'inherit' })
