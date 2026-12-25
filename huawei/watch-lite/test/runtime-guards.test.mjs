import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  THEME_SCENES,
  resolveActionIcon,
  resolveConfirmIcon,
  resolveThemeArt
} from '../entry/src/main/js/default/lib/appearance.mjs'
import { ACTIONS } from '../entry/src/main/js/default/lib/garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const watchRoot = path.resolve(__dirname, '..')
const jsRoot = path.join(watchRoot, 'entry/src/main/js/default')

function collectFiles(dir, extRegex) {
  const results = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) results.push(...collectFiles(full, extRegex))
    else if (extRegex.test(entry.name)) results.push(full)
  }
  return results
}

function stripComments(source) {
  return source
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
}

test('Lite Wearable JS/MJS files avoid forbidden JerryScript globals and unsupported CSS shorthands', () => {
  const forbidden = [
    /\bglobalThis\b/,
    /\bBigInt\b/,
    /\bTextEncoder\b/,
    /\bTextDecoder\b/,
    /\bBuffer\b/,
    /\bwindow\b/,
    /\bprocess\b/,
    /\bescape\s*\(/,
    /\bunescape\s*\(/,
    /\bsetBigUint64\b/,
    /\bgetBigUint64\b/
  ]
  const codeFiles = collectFiles(jsRoot, /\.(js|mjs)$/)
  assert.ok(codeFiles.length >= 8, 'expected Lite Wearable JS/MJS files')
  for (const file of codeFiles) {
    const rel = path.relative(watchRoot, file)
    const stripped = stripComments(fs.readFileSync(file, 'utf8'))
    for (const pattern of forbidden) {
      assert.equal(pattern.test(stripped), false, `${rel} contains forbidden Lite Wearable global ${pattern}`)
    }
  }

  const cssFiles = collectFiles(jsRoot, /\.css$/)
  assert.equal(cssFiles.length, 2)
  const unsupportedCss = [
    /\bflex\s*:/,
    /\bflex-grow\s*:/,
    /\bflex-shrink\s*:/,
    /\bmin-height\s*:/,
    /\bmax-width\s*:/,
    /\bbox-shadow\s*:/,
    /\brgba\s*\(/
  ]
  for (const cssFile of cssFiles) {
    const rel = path.relative(watchRoot, cssFile)
    const css = stripComments(fs.readFileSync(cssFile, 'utf8'))
    for (const rule of unsupportedCss) {
      assert.equal(rule.test(css), false, `${rel} contains unsupported Lite Wearable CSS ${rule}`)
    }
  }
})

test('only lib/runtime.js and lib/wearengine.js import @system.* native modules', () => {
  const codeFiles = collectFiles(jsRoot, /\.(js|mjs)$/)
  for (const file of codeFiles) {
    const rel = path.relative(jsRoot, file).replace(/\\/g, '/')
    const text = stripComments(fs.readFileSync(file, 'utf8'))
    const importsNative = /['"]@system\./.test(text)
    if (rel === 'lib/runtime.js' || rel === 'lib/wearengine.js') {
      assert.equal(importsNative, true, `${rel} must bind @system.* native modules`)
    } else {
      assert.equal(importsNative, false, `${rel} must remain pure and free of @system.* imports`)
    }
  }
})

test('WATCH GT6 HarmonyOS 6.0.0.173 redlines: API 18 faMode, <=22-char labels, 80+114 icons, <=48 KB pages, all assets present', () => {
  const config = JSON.parse(fs.readFileSync(path.join(watchRoot, 'entry/src/main/config.json'), 'utf8'))
  const rootProfile = JSON.parse(fs.readFileSync(path.join(watchRoot, 'build-profile.json5'), 'utf8'))
  const entryProfile = JSON.parse(fs.readFileSync(path.join(watchRoot, 'entry/build-profile.json5'), 'utf8'))
  const strings = JSON.parse(fs.readFileSync(path.join(watchRoot, 'entry/src/main/resources/base/element/string.json'), 'utf8'))

  assert.equal(config.app.bundleName, 'com.otrong.carcontrol.phone')
  assert.ok(config.app.bundleName.length <= 30, 'Lite Wearable bundleName must be <= 30 chars')
  assert.equal(config.app.apiVersion.compatible, 10)
  assert.equal(config.app.apiVersion.target, 18, 'target apiVersion must stay 18 (<20) to avoid GT6 Error 40')
  assert.deepEqual(config.module.deviceType, ['liteWearable'])
  assert.equal(entryProfile.apiType, 'faMode')
  assert.equal(rootProfile.app.products[0].compatibleSdkVersion, '4.0.0(10)')
  assert.equal(rootProfile.app.products[0].targetSdkVersion, '5.1.0(18)')

  for (const item of strings.string) {
    assert.ok(item.name.length <= 22, `string key ${item.name} exceeds 22-char Lite Wearable limit`)
  }

  const checkPngSize = (relPath, expectedW, expectedH) => {
    const png = fs.readFileSync(path.join(watchRoot, relPath))
    assert.equal(png.subarray(0, 8).toString('hex'), '89504e470d0a1a0a')
    assert.equal(png.readUInt32BE(16), expectedW)
    assert.equal(png.readUInt32BE(20), expectedH)
  }
  checkPngSize('entry/src/main/resources/base/media/icon.png', 114, 114)
  checkPngSize('entry/src/main/resources/base/media/icon_small.png', 80, 80)
  checkPngSize('AppScope/resources/base/media/app_icon.png', 114, 114)

  for (const page of config.module.js[0].pages) {
    let pageTotal = 0
    for (const ext of ['.hml', '.css', '.js']) {
      const full = path.join(jsRoot, page + ext)
      assert.equal(fs.existsSync(full), true, `missing ${page + ext}`)
      pageTotal += fs.statSync(full).size
    }
    assert.ok(pageTotal <= 24 * 1024, `page ${page} (${pageTotal} B) must stay well under 48 KB Lite Wearable ceiling`)
  }

  const assertAsset = relUrl => {
    const diskPath = path.join(jsRoot, relUrl)
    assert.equal(fs.existsSync(diskPath), true, `missing bundled asset ${relUrl}`)
  }

  for (const [sceneId] of THEME_SCENES) {
    if (sceneId === 'classic') continue
    for (const variant of ['day', 'night']) {
      for (const isRound of [false, true]) {
        assertAsset(resolveThemeArt({ themeId: sceneId, mode: 'fixed', variant }, variant, isRound))
      }
    }
  }
  for (const [actionId] of ACTIONS) {
    for (const themeDay of [false, true]) {
      assertAsset(resolveActionIcon(actionId, 'open', '', false, themeDay))
      assertAsset(resolveConfirmIcon(actionId, 'open', '', false, themeDay))
    }
  }
  for (const util of ['refresh.png', 'settings.png', 'back.png', 'chevron-down.png', 'energy-electric.png', 'energy-fuel.png']) {
    assertAsset('common/images/' + util)
    assertAsset('common/day-icons/' + util)
  }
})
