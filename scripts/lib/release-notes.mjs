#!/usr/bin/env node
/**
 * Per-channel CHANGELOG / release notes extractor and validator.
 *
 * Supported channels:
 * - phone      (手机端)
 * - wear       (小米穿戴端: Watch APK + Vela 完整版 / Lite)
 * - vivo       (vivo 蓝河端)
 * - zepp       (华米 Amazfit 端)
 * - installer  (车控安装助手)
 * - companion  (手机与穿戴配套: combines phone + wear subsections only)
 *
 * Zero external dependencies; safe for Node 20/22 in GitHub Actions and local dev.
 */

import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

export const CHANNEL_META = Object.freeze({
  phone: Object.freeze({
    key: 'phone',
    label: '手机端',
    aliases: ['phone', '手机', '手机端'],
  }),
  wear: Object.freeze({
    key: 'wear',
    label: '小米穿戴端',
    aliases: ['wear', 'watch', 'vela', '穿戴', '穿戴端', '小米穿戴', '小米穿戴端', '腕上车控'],
  }),
  vivo: Object.freeze({
    key: 'vivo',
    label: 'vivo 蓝河端',
    aliases: ['vivo', 'blueos', 'vivo 蓝河', 'vivo 蓝河端', 'vivo/iqoo 蓝河端', '蓝河', '蓝河端'],
  }),
  zepp: Object.freeze({
    key: 'zepp',
    label: '华米 Amazfit 端',
    aliases: ['zepp', 'amazfit', '华米', '华米端', '华米 amazfit', '华米 amazfit 端', 'zepp os', 'zepp 端'],
  }),
  installer: Object.freeze({
    key: 'installer',
    label: '车控安装助手',
    aliases: ['installer', '安装助手', '车控安装助手'],
  }),
});

export const SINGLE_CHANNELS = Object.freeze(Object.keys(CHANNEL_META));
export const SUPPORTED_CHANNELS = Object.freeze([...SINGLE_CHANNELS, 'companion']);

const ALIAS_TO_CHANNEL = new Map();
for (const [key, meta] of Object.entries(CHANNEL_META)) {
  for (const alias of meta.aliases) {
    ALIAS_TO_CHANNEL.set(normalizeHeadingToken(alias), key);
  }
}

const PR_REF_CLUSTER_RE = /(?:#\d{2,}\s*[-–—~、,/]\s*#\d{2,}|（[^）]*#\d{2,}[^）]*）|\([^)]*#\d{2,}[^)]*\))/g;

function normalizeHeadingToken(raw) {
  return String(raw || '')
    .replace(/（[^）]*）/g, ' ')
    .replace(/\([^)]*\)/g, ' ')
    .replace(/\bv?\d{1,6}\.\d{1,6}\.\d{1,6}\b/gi, ' ')
    .replace(/[:：]+$/g, '')
    .trim()
    .replace(/\s+/g, ' ')
    .toLowerCase();
}

export function normalizeChannelKey(raw) {
  const cleaned = String(raw || '').trim().toLowerCase();
  if (cleaned === 'companion') return 'companion';
  const direct = ALIAS_TO_CHANNEL.get(normalizeHeadingToken(cleaned));
  if (direct) return direct;
  throw new Error(
    `不支持的发布通道: "${raw}"。可选通道: ${SUPPORTED_CHANNELS.join(', ')}`
  );
}

function escapeRegExp(value) {
  return String(value).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function normalizeVersion(raw) {
  const v = String(raw || '').trim().replace(/^v/i, '');
  if (!/^\d{1,6}\.\d{1,6}\.\d{1,6}$/.test(v)) {
    throw new Error(`无效的版本号格式: "${raw}"，应为 SemVer（例如 1.0.10）。`);
  }
  return v;
}

/**
 * Parse top-level `## ...` sections from CHANGELOG.md.
 */
export function parseChangelogSections(markdown) {
  const lines = String(markdown || '').replace(/\r\n/g, '\n').split('\n');
  const sections = [];
  let current = null;

  for (const line of lines) {
    const h2 = line.match(/^##\s+(.+?)\s*$/);
    if (h2) {
      if (current) {
        current.body = current.bodyLines.join('\n').trim();
        sections.push(current);
      }
      current = {
        heading: h2[1].trim(),
        bodyLines: [],
        body: '',
      };
      continue;
    }
    if (current) {
      current.bodyLines.push(line);
    }
  }
  if (current) {
    current.body = current.bodyLines.join('\n').trim();
    sections.push(current);
  }
  return sections;
}

function headingContainsVersion(heading, version) {
  const re = new RegExp(`(?<![0-9.])${escapeRegExp(version)}(?![0-9.])`);
  return re.test(heading);
}

/**
 * Parse `### <channel>` subsections inside a single version section body.
 */
export function parseChannelSubsections(sectionBody) {
  const lines = String(sectionBody || '').replace(/\r\n/g, '\n').split('\n');
  const preambleLines = [];
  const channels = new Map();
  const channelHeadings = new Map();
  const unrecognizedHeadings = [];
  let activeKey = null;
  let activeLines = [];

  const flush = () => {
    if (!activeKey) return;
    const text = activeLines.join('\n').trim();
    if (channels.has(activeKey)) {
      const prev = channels.get(activeKey);
      channels.set(activeKey, [prev, text].filter(Boolean).join('\n\n').trim());
    } else {
      channels.set(activeKey, text);
    }
    activeKey = null;
    activeLines = [];
  };

  for (const line of lines) {
    const h3 = line.match(/^###\s+(.+?)\s*$/);
    if (h3) {
      flush();
      const rawTitle = h3[1].trim();
      const key = ALIAS_TO_CHANNEL.get(normalizeHeadingToken(rawTitle));
      if (key) {
        activeKey = key;
        activeLines = [];
        const headings = channelHeadings.get(key) || [];
        headings.push(rawTitle);
        channelHeadings.set(key, headings);
      } else {
        unrecognizedHeadings.push(rawTitle);
        activeKey = null;
        activeLines = [];
      }
      continue;
    }
    if (activeKey) {
      activeLines.push(line);
    } else if (channels.size === 0 && unrecognizedHeadings.length === 0) {
      preambleLines.push(line);
    }
  }
  flush();

  return {
    hasSubsections: channels.size > 0 || unrecognizedHeadings.length > 0,
    preamble: preambleLines.join('\n').trim(),
    channels,
    channelHeadings,
    unrecognizedHeadings,
  };
}

export function detectPrSoupWarnings(text) {
  const warnings = [];
  const normalized = String(text || '');
  const lines = normalized.split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    if (PR_REF_CLUSTER_RE.test(trimmed)) {
      PR_REF_CLUSTER_RE.lastIndex = 0;
      warnings.push(`检测到疑似堆叠 PR 号的更新描述，建议改写为面向用户的通俗说明: "${trimmed}"`);
    }
    PR_REF_CLUSTER_RE.lastIndex = 0;
  }
  return warnings;
}

/**
 * Extract user-readable release notes for a single channel (or companion = phone + wear).
 */
export function extractChannelReleaseNotes(markdown, options) {
  const channel = normalizeChannelKey(options?.channel);
  const version = normalizeVersion(options?.version);
  const fallbackTitle = String(options?.fallbackTitle || '').trim();
  const strict = Boolean(options?.strict);
  const allowLegacy = options?.allowLegacy !== false;

  const sections = parseChangelogSections(markdown);
  // Per-channel versions live in subsection headings (e.g. "### 小米穿戴端（1.1.13）"
  // inside the "## 1.1.15" phone section). Prefer that exact channel+version
  // match over the top-level heading, otherwise a wear/installer version that
  // equals an older phone version (wear 1.1.13 vs "## 1.1.13") extracts the
  // wrong section. Fall back to the top-level heading for phone/companion and
  // legacy sections whose subsections carry no version.
  const subsectionSection = channel === 'companion'
    ? null
    : sections.find((s) => {
        const headings = parseChannelSubsections(s.body).channelHeadings.get(channel) || [];
        return headings.some((h) => headingContainsVersion(h, version));
      });
  const section = subsectionSection
    || sections.find((s) => headingContainsVersion(s.heading, version));

  if (!section) {
    const msg = `CHANGELOG.md 中未找到版本 ${version} 的章节（例如 "## ${version}"）。`;
    if (strict || !fallbackTitle) {
      throw new Error(msg);
    }
    return {
      channel,
      version,
      source: 'fallback_missing_version',
      notes: fallbackTitle,
      warnings: [msg],
      sectionHeading: null,
    };
  }

  const parsed = parseChannelSubsections(section.body);
  const warnings = [];

  if (parsed.hasSubsections) {
    if (parsed.unrecognizedHeadings.length > 0) {
      warnings.push(
        `版本 ${version} 存在未识别的通道子标题: ${parsed.unrecognizedHeadings.join(', ')}`
      );
    }

    if (channel === 'companion') {
      const phoneNotes = parsed.channels.get('phone') || '';
      const wearNotes = parsed.channels.get('wear') || '';
      const parts = [];
      if (phoneNotes) parts.push(`### 手机端\n\n${phoneNotes}`);
      if (wearNotes) parts.push(`### 小米穿戴端\n\n${wearNotes}`);
      if (parts.length === 0) {
        const msg = `版本 ${version} 已使用分端模板，但缺少 "### 手机端" 与 "### 小米穿戴端" 段落。`;
        if (strict || !fallbackTitle) {
          throw new Error(msg);
        }
        return {
          channel,
          version,
          source: 'fallback_missing_channel',
          notes: fallbackTitle,
          warnings: [...warnings, msg],
          sectionHeading: section.heading,
        };
      }
      if (!phoneNotes) warnings.push(`版本 ${version} 缺少 "### 手机端" 段落，companion 仅输出小米穿戴端说明。`);
      if (!wearNotes) warnings.push(`版本 ${version} 缺少 "### 小米穿戴端" 段落，companion 仅输出手机端说明。`);
      const notes = parts.join('\n\n').trim();
      warnings.push(...detectPrSoupWarnings(notes));
      return {
        channel,
        version,
        source: 'per_channel',
        notes,
        warnings,
        sectionHeading: section.heading,
      };
    }

    const channelNotes = parsed.channels.get(channel) || '';
    if (!channelNotes) {
      const meta = CHANNEL_META[channel];
      const msg =
        `版本 ${version} 已使用分端模板，但缺少或为空: "### ${meta.label}"（通道 ${channel}）。` +
        `为防止混入其他端更新内容，请补充该端专属的用户可读说明。`;
      if (strict || !fallbackTitle) {
        throw new Error(msg);
      }
      return {
        channel,
        version,
        source: 'fallback_missing_channel',
        notes: fallbackTitle,
        warnings: [...warnings, msg],
        sectionHeading: section.heading,
      };
    }

    warnings.push(...detectPrSoupWarnings(channelNotes));
    return {
      channel,
      version,
      source: 'per_channel',
      notes: channelNotes,
      warnings,
      sectionHeading: section.heading,
    };
  }

  // Legacy flat section (no `### <channel>` subheadings).
  const legacyMsg =
    `版本 ${version}（"${section.heading}"）仍为旧版全端共用格式，未按 "### 手机端 / 小米穿戴端 / vivo 蓝河端 / 华米 Amazfit 端 / 车控安装助手" 分段。`;
  if (strict || !allowLegacy) {
    throw new Error(`${legacyMsg} 请参照 docs/changelog-template.md 补齐分端段落。`);
  }
  const notes = section.body.trim() || fallbackTitle;
  if (!notes) {
    throw new Error(`版本 ${version} 章节内容为空，且未提供 fallback title。`);
  }
  return {
    channel,
    version,
    source: section.body.trim() ? 'legacy_flat' : 'fallback_empty_legacy',
    notes,
    warnings: [legacyMsg, ...detectPrSoupWarnings(notes)],
    sectionHeading: section.heading,
  };
}

/**
 * Validate that a version entry contains clean per-channel subsections for all requested channels.
 */
export function validateReleaseNotes(markdown, options) {
  const version = normalizeVersion(options?.version);
  const rawChannels = options?.channels && options.channels.length > 0
    ? options.channels
    : SINGLE_CHANNELS;
  const channels = rawChannels.map((c) => {
    const key = normalizeChannelKey(c);
    if (key === 'companion') {
      return ['phone', 'wear'];
    }
    return [key];
  }).flat();
  const uniqueChannels = [...new Set(channels)];

  const errors = [];
  const warnings = [];
  for (const ch of uniqueChannels) {
    try {
      const res = extractChannelReleaseNotes(markdown, {
        channel: ch,
        version,
        strict: true,
        allowLegacy: false,
      });
      warnings.push(...res.warnings.map((w) => `[${ch}] ${w}`));
    } catch (err) {
      errors.push(`[${ch}] ${err.message}`);
    }
  }
  return {
    ok: errors.length === 0,
    version,
    channels: uniqueChannels,
    errors,
    warnings,
  };
}

function parseCliArgs(argv) {
  const command = argv[0];
  const flags = {};
  for (let i = 1; i < argv.length; i += 1) {
    const arg = argv[i];
    if (!arg.startsWith('--')) continue;
    const key = arg.slice(2);
    const next = argv[i + 1];
    if (next === undefined || next.startsWith('--')) {
      flags[key] = true;
    } else {
      flags[key] = next;
      i += 1;
    }
  }
  return { command, flags };
}

function printUsage() {
  console.error(
    [
      '用法:',
      '  node scripts/lib/release-notes.mjs extract --channel <phone|wear|vivo|zepp|installer|companion> --version <X.Y.Z> [--file CHANGELOG.md] [--fallback-title "..."] [--output path] [--strict] [--no-legacy] [--json]',
      '  node scripts/lib/release-notes.mjs validate --version <X.Y.Z> [--channels phone,wear,vivo,zepp,installer] [--file CHANGELOG.md]',
    ].join('\n')
  );
}

function runCli(argv) {
  const { command, flags } = parseCliArgs(argv);
  if (!command || command === '--help' || command === '-h') {
    printUsage();
    process.exit(command ? 0 : 1);
  }

  const filePath = path.resolve(flags.file || 'CHANGELOG.md');
  if (!fs.existsSync(filePath)) {
    console.error(`找不到更新日志文件: ${filePath}`);
    process.exit(1);
  }
  const markdown = fs.readFileSync(filePath, 'utf8');

  if (command === 'extract') {
    const result = extractChannelReleaseNotes(markdown, {
      channel: flags.channel,
      version: flags.version,
      fallbackTitle: flags['fallback-title'] || '',
      strict: Boolean(flags.strict),
      allowLegacy: !flags['no-legacy'],
    });
    for (const warning of result.warnings) {
      if (process.env.GITHUB_ACTIONS === 'true') {
        console.error(`::warning::${warning}`);
      } else {
        console.error(`[release-notes] 警告: ${warning}`);
      }
    }
    if (flags.output) {
      const outPath = path.resolve(flags.output);
      fs.mkdirSync(path.dirname(outPath), { recursive: true });
      fs.writeFileSync(outPath, `${result.notes}\n`, 'utf8');
    }
    if (flags.json) {
      process.stdout.write(`${JSON.stringify(result, null, 2)}\n`);
    } else {
      process.stdout.write(`${result.notes}\n`);
    }
    return;
  }

  if (command === 'validate') {
    const channels = typeof flags.channels === 'string'
      ? flags.channels.split(',').map((s) => s.trim()).filter(Boolean)
      : SINGLE_CHANNELS;
    const report = validateReleaseNotes(markdown, {
      version: flags.version,
      channels,
    });
    for (const warning of report.warnings) {
      console.error(`[release-notes] 警告: ${warning}`);
    }
    if (!report.ok) {
      for (const err of report.errors) {
        console.error(`[release-notes] 错误: ${err}`);
      }
      process.exit(1);
    }
    process.stdout.write(`${JSON.stringify(report, null, 2)}\n`);
    return;
  }

  printUsage();
  process.exit(1);
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  try {
    runCli(process.argv.slice(2));
  } catch (err) {
    console.error(`[release-notes] 错误: ${err.message}`);
    process.exit(1);
  }
}
