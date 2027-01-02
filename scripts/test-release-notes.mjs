import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import {
  extractChannelReleaseNotes,
  validateReleaseNotes,
  normalizeChannelKey,
} from './lib/release-notes.mjs';

const PER_CHANNEL_SAMPLE = `# pocket-car-control 更新日志

## 1.0.10

### 手机端
- 用车账本支持按峰谷时段自动计算电费，明细更清晰。
- 优化蓝牙钥匙息屏解锁与进入车内后的省电策略。

### 小米穿戴端
- 优化 Lite 版实车图片显示与加载速度。
- 修正小鹏等车型图标识别效果。

### vivo 蓝河端
- 修复双通道并发发包时的偶发卡死问题，连接更稳定。

### 华米 Amazfit 端（0.2.2）
- 简化为纯文本单屏布局，抬腕查看车况更清晰。

### 车控安装助手
- 优化安装包版本识别与离线重试提示。

## 1.0.1

### 手机端
- 旧版本手机端说明。

## 手机/穿戴/vivo 1.0.9 zepp 0.2.1

- 账本峰谷电、Lite车图、小鹏图标、蓝牙钥匙息屏解锁、vivo双打包死锁、入车降扫描功耗（#539-#544）；zepp纯文本单屏0.2.1。
`;

test('extracts isolated user-readable notes for all five channels', () => {
  const phone = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'phone',
    version: '1.0.10',
  });
  assert.equal(phone.source, 'per_channel');
  assert.match(phone.notes, /峰谷时段/);
  assert.doesNotMatch(phone.notes, /Lite 版实车图片/);
  assert.doesNotMatch(phone.notes, /vivo|蓝河|Amazfit|安装助手/);

  const wear = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'wear',
    version: '1.0.10',
  });
  assert.equal(wear.source, 'per_channel');
  assert.match(wear.notes, /小鹏/);
  assert.doesNotMatch(wear.notes, /峰谷时段|安装助手|Amazfit/);

  const vivo = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'vivo',
    version: '1.0.10',
  });
  assert.equal(vivo.source, 'per_channel');
  assert.match(vivo.notes, /卡死/);
  assert.doesNotMatch(vivo.notes, /峰谷时段|安装助手|Amazfit/);

  const zepp = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'zepp',
    version: '1.0.10',
  });
  assert.equal(zepp.source, 'per_channel');
  assert.match(zepp.notes, /纯文本单屏/);
  assert.doesNotMatch(zepp.notes, /峰谷时段|蓝河|安装助手/);

  const installer = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'installer',
    version: '1.0.10',
  });
  assert.equal(installer.source, 'per_channel');
  assert.match(installer.notes, /离线重试提示/);
  assert.doesNotMatch(installer.notes, /峰谷时段|蓝河|Amazfit/);
});

test('companion combines only phone and wear subsections', () => {
  const companion = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'companion',
    version: '1.0.10',
  });
  assert.equal(companion.source, 'per_channel');
  assert.match(companion.notes, /### 手机端/);
  assert.match(companion.notes, /### 小米穿戴端/);
  assert.doesNotMatch(companion.notes, /vivo|蓝河|Amazfit|安装助手/);
});

test('matches exact version boundary so 1.0.1 does not match 1.0.10', () => {
  const res = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'phone',
    version: '1.0.1',
  });
  assert.equal(res.sectionHeading, '1.0.1');
  assert.equal(res.notes, '- 旧版本手机端说明。');
});

test('does not leak other channels when a channel subsection is missing', () => {
  const partial = `## 1.0.11\n\n### 手机端\n- 仅手机端更新。\n`;

  const fallback = extractChannelReleaseNotes(partial, {
    channel: 'vivo',
    version: '1.0.11',
    fallbackTitle: '腕上车控 vivo BlueOS 内测版 1.0.11',
  });
  assert.equal(fallback.source, 'fallback_missing_channel');
  assert.equal(fallback.notes, '腕上车控 vivo BlueOS 内测版 1.0.11');
  assert.ok(fallback.warnings.some((w) => w.includes('vivo 蓝河端')));

  assert.throws(
    () =>
      extractChannelReleaseNotes(partial, {
        channel: 'vivo',
        version: '1.0.11',
        strict: true,
      }),
    /缺少或为空.*vivo 蓝河端/
  );
});

test('handles legacy flat sections safely with warnings and detects PR-number soup', () => {
  const legacy = extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
    channel: 'phone',
    version: '1.0.9',
    fallbackTitle: '口袋车控 1.0.9',
  });
  assert.equal(legacy.source, 'legacy_flat');
  assert.ok(legacy.warnings.some((w) => w.includes('旧版全端共用格式')));
  assert.ok(legacy.warnings.some((w) => w.includes('堆叠 PR 号')));

  assert.throws(
    () =>
      extractChannelReleaseNotes(PER_CHANNEL_SAMPLE, {
        channel: 'phone',
        version: '1.0.9',
        allowLegacy: false,
      }),
    /旧版全端共用格式/
  );
});

test('validate checks all required channels and normalizes channel aliases', () => {
  assert.equal(normalizeChannelKey('手机端'), 'phone');
  assert.equal(normalizeChannelKey('小米穿戴端'), 'wear');
  assert.equal(normalizeChannelKey('blueos'), 'vivo');
  assert.equal(normalizeChannelKey('华米 Amazfit 端'), 'zepp');
  assert.equal(normalizeChannelKey('车控安装助手'), 'installer');
  assert.throws(() => normalizeChannelKey('unknown'), /不支持的发布通道/);

  const okReport = validateReleaseNotes(PER_CHANNEL_SAMPLE, {
    version: '1.0.10',
  });
  assert.equal(okReport.ok, true);
  assert.deepEqual(okReport.errors, []);

  const failReport = validateReleaseNotes(
    `## 1.0.11\n\n### 手机端\n- 手机端更新。\n`,
    { version: '1.0.11', channels: ['phone', 'wear', 'vivo'] }
  );
  assert.equal(failReport.ok, false);
  assert.equal(failReport.errors.length, 2);
});

test('CLI writes extracted channel notes cleanly to output file', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-notes-test-'));
  try {
    const clPath = path.join(tmpDir, 'CHANGELOG.md');
    const outPath = path.join(tmpDir, 'notes.md');
    fs.writeFileSync(clPath, PER_CHANNEL_SAMPLE, 'utf8');

    const stdout = execFileSync(
      process.execPath,
      [
        path.resolve('scripts/lib/release-notes.mjs'),
        'extract',
        '--file',
        clPath,
        '--channel',
        'vivo',
        '--version',
        '1.0.10',
        '--fallback-title',
        'fallback',
        '--output',
        outPath,
      ],
      { encoding: 'utf8' }
    );
    assert.match(stdout, /卡死/);
    assert.doesNotMatch(stdout, /峰谷时段|Amazfit|安装助手/);
    assert.equal(fs.readFileSync(outPath, 'utf8').trim(), stdout.trim());
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('channel subsection version wins over colliding older top-level section', () => {
  // wear 1.1.13 / installer 1.0.9 ship inside the phone 1.1.15 section, while
  // an older "## 1.1.13" phone section also exists. Extraction must use the
  // subsection heading version, not the colliding top-level heading.
  const sample = `## 1.1.15\n\n### 手机端\n- 手机新功能。\n\n### 小米穿戴端（1.1.13）\n- 手环大字排版。\n\n### 车控安装助手（1.0.9）\n- 内置穿戴包同步。\n\n## 1.1.13\n\n### 手机端\n- 旧手机说明。\n\n### 小米穿戴端（1.1.11）\n- 旧手环说明。\n`;
  const wear = extractChannelReleaseNotes(sample, { channel: 'wear', version: '1.1.13' });
  assert.equal(wear.sectionHeading, '1.1.15');
  assert.match(wear.notes, /手环大字排版/);
  assert.doesNotMatch(wear.notes, /旧手环说明|旧手机说明/);

  const installer = extractChannelReleaseNotes(sample, { channel: 'installer', version: '1.0.9' });
  assert.equal(installer.sectionHeading, '1.1.15');
  assert.match(installer.notes, /内置穿戴包同步/);

  const phone = extractChannelReleaseNotes(sample, { channel: 'phone', version: '1.1.15' });
  assert.match(phone.notes, /手机新功能/);
});
