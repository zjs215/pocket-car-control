import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { publishedAssets, renderReadme } from './readme-downloads.mjs'

const prefix = 'https://github.com/zjs215/pocket-car-control/releases/download/'
function release(tag, files, preview = false, date = '2026-12-01') {
  return {
    tag_name: tag, draft: false, prerelease: preview, published_at: date,
    assets: files.map(name => ({
      name, state: 'uploaded', size: 123, browser_download_url: prefix + tag + '/' + name
    }))
  }
}
const phone = ['pocket-car-control.apk', 'SHA256SUMS.txt']
const fixtures = [
  release('phone-v1.2.3', phone),
  release('wear-v1.2.1', ['wrist-car-control.rpk', 'wrist-car-control-lite.rpk', 'wrist-car-control-watch.apk']),
  release('installer-v0.9.3', ['wrist-car-control-installer.apk']),
  release('vivo-v1.0.0', ['wrist-car-control-vivo-1.0.0.rpk', 'wrist-car-control-vivo-lite-1.0.0.rpk'], true),
  release('zepp-v0.2.0', ['wrist-car-control-zepp-0.2.0.zab'], true)
]
const source = readFileSync(new URL('../README.md', import.meta.url), 'utf8')
const packs = [{ id: 'car' }, { id: 'bike', vehicle_type: 'two_wheel' }]

test('ignores drafts, wrong release lanes and empty assets', () => {
  const newer = '2026-12-02'
  const broken = release('phone-v3.0.0', phone, false, newer)
  broken.assets[0].size = 0
  broken.assets[1].state = 'new'
  const assets = publishedAssets([...fixtures, broken,
    release('phone-v4.0.0', phone, true, newer),
    release('v5.0.0', phone, false, newer),
    { ...release('phone-v6.0.0', phone, false, newer), draft: true }])
  assert.equal(assets[phone[0]].tag, 'phone-v1.2.3')
})

test('partial wear releases update only the uploaded package and keep other rows', () => {
  const partial = release('wear-v2.0.0', ['wrist-car-control-watch.apk'], false, '2026-12-03')
  const releases = [partial, ...fixtures]
  const text = renderReadme(source, releases, packs)
  assert.ok(text.includes(prefix + 'wear-v2.0.0/wrist-car-control-watch.apk'))
  assert.ok(text.includes(prefix + 'wear-v1.2.1/wrist-car-control-lite.rpk'))
  assert.ok(text.includes(prefix + 'phone-v1.2.3/SHA256SUMS.txt'))
  assert.ok(text.includes('2 个在线品牌适配包'))
  assert.equal(renderReadme(text, releases, packs), text)
})

test('rejects missing assets, mismatched checksums, ambiguous rows and unrecognized templates', () => {
  assert.throws(() => publishedAssets(fixtures.slice(1)), /缺少/)
  assert.throws(() => publishedAssets([...fixtures,
    release('phone-v2.0.0', [phone[0]], false, '2026-12-02')]), /校验文件/)
  assert.throws(() => renderReadme(source, [...fixtures,
    release('vivo-v1.0.1', ['wrist-car-control-vivo-1.0.1.rpk'], true, '2026-12-02')], packs), /多个版本/)
  assert.throws(() => renderReadme('# Blank', fixtures, packs), /格式变化/)
  assert.throws(() => renderReadme(source, fixtures, [...packs, ...packs]), /清单/)
})
