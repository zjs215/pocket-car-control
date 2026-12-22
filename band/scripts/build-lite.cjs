const fs = require('fs')
const path = require('path')
const { execSync } = require('child_process')

const bandDir = path.resolve(__dirname, '..')
const stageRoot = path.join(bandDir, '.lite-build')
const stageDir = path.join(stageRoot, 'lite')
const srcDir = path.join(bandDir, 'src')
const stageSrc = path.join(stageDir, 'src')

fs.rmSync(stageRoot, { recursive: true, force: true })
fs.mkdirSync(stageSrc, { recursive: true })

fs.copyFileSync(path.join(bandDir, 'package.json'), path.join(stageDir, 'package.json'))
if (fs.existsSync(path.join(bandDir, 'quickapp.config.js'))) {
  fs.copyFileSync(path.join(bandDir, 'quickapp.config.js'), path.join(stageDir, 'quickapp.config.js'))
}
if (fs.existsSync(path.join(bandDir, 'sign'))) {
  fs.cpSync(path.join(bandDir, 'sign'), path.join(stageDir, 'sign'), { recursive: true })
}
if (fs.existsSync(path.join(bandDir, 'node_modules'))) {
  fs.symlinkSync(path.join(bandDir, 'node_modules'), path.join(stageDir, 'node_modules'), 'junction')
}

const baseManifest = JSON.parse(fs.readFileSync(path.join(srcDir, 'manifest.json'), 'utf8'))
const liteVersion = JSON.parse(fs.readFileSync(path.join(bandDir, 'lite-version.json'), 'utf8'))
const features = Array.isArray(baseManifest.features) ? baseManifest.features.slice() : []
if (!features.some(item => item && item.name === 'system.router')) {
  features.push({ name: 'system.router' })
}
const manifest = {
  ...baseManifest,
  ...liteVersion,
  features,
  router: {
    ...baseManifest.router,
    pages: {
      ...(baseManifest.router && baseManifest.router.pages),
      'pages/round': { component: 'index', path: '/round' }
    }
  }
}
fs.writeFileSync(path.join(stageSrc, 'manifest.json'), JSON.stringify(manifest, null, 2))
fs.copyFileSync(path.join(srcDir, 'app.ux'), path.join(stageSrc, 'app.ux'))
fs.mkdirSync(path.join(stageSrc, 'pages/garage'), { recursive: true })
fs.copyFileSync(path.join(srcDir, 'pages/garage/lite.ux'), path.join(stageSrc, 'pages/garage/index.ux'))
fs.mkdirSync(path.join(stageSrc, 'pages/round'), { recursive: true })
fs.copyFileSync(path.join(srcDir, 'pages/garage/lite-round.ux'), path.join(stageSrc, 'pages/round/index.ux'))

// Copy common scripts and icons without bundled theme wallpapers or settings icons.
const stageCommon = path.join(stageSrc, 'common')
fs.mkdirSync(stageCommon, { recursive: true })
for (const entry of fs.readdirSync(path.join(srcDir, 'common'), { withFileTypes: true })) {
  const from = path.join(srcDir, 'common', entry.name)
  const to = path.join(stageCommon, entry.name)
  if (entry.isFile()) {
    fs.copyFileSync(from, to)
    continue
  }
  if (entry.name === 'themes' || entry.name === 'day-icons') continue
  fs.cpSync(from, to, {
    recursive: true,
    filter: item => {
      const base = path.basename(item)
      const normalized = item.replace(/\\/g, '/')
      return base !== 'settings.png' && base !== 'back.png' && !normalized.includes('/confirm-icons/day')
    }
  })
}

fs.writeFileSync(path.join(stageCommon, 'lite-router.js'), [
  'export function redirectToLiteRound() {',
  '  try {',
  "    const router = require('@system.router')",
  "    if (!router || typeof router.replace !== 'function') return false",
  "    router.replace({ uri: '/round' })",
  '    return true',
  '  } catch (_) {',
  '    return false',
  '  }',
  '}',
  ''
].join('\n'))

const aiotBin = path.join(bandDir, 'node_modules/.bin', process.platform === 'win32' ? 'aiot.cmd' : 'aiot')
execSync(`"${aiotBin}" build`, { cwd: stageDir, stdio: 'inherit' })

const builtRpk = path.join(stageDir, 'dist', `${manifest.package}.debug.${manifest.versionName}.rpk`)
const outDist = path.join(bandDir, 'dist')
fs.mkdirSync(outDist, { recursive: true })
const outRpk = path.join(outDist, `${manifest.package}.lite.${manifest.versionName}.rpk`)
fs.copyFileSync(builtRpk, outRpk)

for (const route of ['pages/garage', 'pages/round']) {
  const outBuildJsDir = path.join(bandDir, 'build-lite', route)
  fs.mkdirSync(outBuildJsDir, { recursive: true })
  fs.copyFileSync(path.join(stageDir, 'build', route, 'index.js'), path.join(outBuildJsDir, 'index.js'))
}

fs.rmSync(stageRoot, { recursive: true, force: true })
console.log('Lite RPK built:', outRpk, fs.statSync(outRpk).size)
