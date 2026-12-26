// node scripts/readme-downloads.mjs [--write|--check]
// Reads GitHub Releases with gh. Only --write modifies the local README. Never publishes.
import { execFileSync } from 'node:child_process'
import { readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve } from 'node:path'

const root = new URL('../', import.meta.url)
const repo = 'zjs215/pocket-car-control'
const prefix = 'https://github.com/' + repo + '/releases/'
const channels = {
  phone: ['pocket-car-control.apk', 'SHA256SUMS.txt'],
  wear: ['wrist-car-control.rpk', 'wrist-car-control-lite.rpk', 'wrist-car-control-watch.apk'],
  installer: ['wrist-car-control-installer.apk'],
  vivo: ['wrist-car-control-vivo-$.rpk', 'wrist-car-control-vivo-lite-$.rpk'],
  zepp: ['wrist-car-control-zepp-$.zab']
}

export function publishedAssets(releases) {
  const found = {}
  const ordered = [...releases].sort((a, b) => Date.parse(b.published_at) - Date.parse(a.published_at))
  for (const release of ordered) {
    if (release.draft || !release.published_at) continue
    const match = /^(phone|wear|installer|vivo|zepp)-v(\d+\.\d+\.\d+)$/.exec(release.tag_name)
    if (!match) continue
    const [, lane, version] = match
    if (release.prerelease !== ['vivo', 'zepp'].includes(lane)) continue
    for (const pattern of channels[lane]) {
      if (found[pattern]) continue
      const name = pattern.replace('$', version)
      const url = prefix + 'download/' + release.tag_name + '/' + name
      if (release.assets.some(a => a.name === name && a.state === 'uploaded' && a.size > 0 && a.browser_download_url === url)) {
        found[pattern] = { lane, version, tag: release.tag_name, url }
      }
    }
  }
  const missing = Object.values(channels).flat().filter(k => !found[k])
  if (missing.length) throw new Error('缺少已上传的发布资产 · ' + missing.join(', '))
  if (found['pocket-car-control.apk'].tag !== found['SHA256SUMS.txt'].tag) {
    throw new Error('手机包与校验文件的发布版本不同')
  }
  return found
}

export function renderReadme(source, releases, packs) {
  const assets = publishedAssets(releases)
  const start = source.indexOf('## 下载')
  const end = source.indexOf('[车控安装助手](docs/wear-installer.md)会', start)
  if (start < 0 || end < 0) throw new Error('下载区域格式变化，请核对 README')
  let section = source.slice(start, end)
  const observed = new Set()
  const notes = new Map()
  section = section.replace(/^\|[^|\r\n]+\|[^|\r\n]+\|[^\r\n]+/gm, row => {
    const versions = new Set()
    const updated = row.replace(/https:\/\/github\.com\/zjs215\/pocket-car-control\/releases\/download\/[^/]+\/([^)]+)/g, (_, name) => {
      const key = name.replace(/-\d+\.\d+\.\d+\.(rpk|zab)$/, '-$.$1')
      const asset = assets[key]
      if (!asset || observed.has(key)) throw new Error('未知或重复的下载项 · ' + name)
      observed.add(key)
      versions.add(asset.version)
      if (!notes.has(asset.lane)) notes.set(asset.lane, asset.tag)
      return asset.url
    })
    if (!versions.size) return row
    if (versions.size > 1) throw new Error('同一行有多个版本，请拆分该行')
    const version = 'v' + [...versions][0]
    const cells = updated.split('|')
    if (!cells[2].includes('`' + version + '`')) cells[2] = ' `' + version + '` '
    return cells.join('|')
  })
  if (observed.size !== Object.keys(assets).length - 1) throw new Error('下载表缺少设备行')
  section = section.replace(/releases\/tag\/(phone|wear|installer|vivo|zepp)-v\d+\.\d+\.\d+/g,
    (_, lane) => 'releases/tag/' + notes.get(lane))
  section = section.replace(/https:\/\/github\.com\/zjs215\/pocket-car-control\/releases\/download\/phone-v[^/]+\/SHA256SUMS\.txt/g,
    assets['SHA256SUMS.txt'].url)
  if (section !== source.slice(start, end)) {
    section = section.replace(/^当前线上最新发布版本[^\r\n]*?试用包。/m,
      '手机、穿戴和安装助手按下表分别选包。vivo 蓝河与 Zepp OS 供预发布试用。')
  }
  if (!packs.length || new Set(packs.map(p => p.id)).size !== packs.length) throw new Error('品牌清单为空或重复')
  const two = packs.filter(p => p.vehicle_type === 'two_wheel').length
  const cars = packs.length - two
  const builtIn = source.match(/(\d+) 个内置品牌/)?.[1]
  if (!builtIn) throw new Error('无法识别内置品牌数')
  return (source.slice(0, start) + section + source.slice(end))
    .replace(/\d+ 个在线品牌适配包/g, packs.length + ' 个在线品牌适配包')
    .replace(/\d+ 个汽车(?=品牌|与)/g, cars + ' 个汽车')
    .replace(/\d+ 个两轮电动车品牌/g, two + ' 个两轮电动车品牌')
    .replace(/合计 \*\*\d+ 个品牌/g, '合计 **' + (Number(builtIn) + packs.length) + ' 个品牌')
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const mode = process.argv[2] || '--preview'
  if (!['--write', '--check', '--preview'].includes(mode)) throw new Error('仅支持 --preview、--check、--write')
  const pages = JSON.parse(execFileSync('gh', ['api', '--paginate', '--slurp',
    'repos/' + repo + '/releases?per_page=100'], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 }))
  const read = path => readFileSync(new URL(path, root), 'utf8')
  const packs = JSON.parse(read('brand-packs/active-brands.json')).brands.map(name => {
    if (!/^[a-z0-9_-]+$/i.test(name)) throw new Error('品牌清单中的文件名无效')
    return JSON.parse(read('brand-packs/' + name + '.json'))
  })
  const before = read('README.md')
  const after = renderReadme(before, pages.flat(), packs)
  if (mode === '--preview') console.log(after.slice(after.indexOf('## 下载'), after.indexOf('[车控安装助手](docs/wear-installer.md)会')))
  if (mode === '--write' && after !== before) writeFileSync(new URL('README.md', root), after)
  if (mode === '--check' && after !== before) throw new Error('下载表或品牌数需要同步，请运行 node scripts/readme-downloads.mjs --write')
}
