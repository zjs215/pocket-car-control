#!/usr/bin/env node
/**
 * Pocket Car Control · Automated BrandPack Builder & Snapshot Simulation Harness (Phase 3)
 *
 * Ingests desensitized `.pccsnap.json` widget snapshots + optional unpacked APK directories
 * (AndroidManifest.xml / res / smali) and brand icon assets to synthesize self-contained
 * `schema: 3` (or `schema: 2` / `schema: 1`) `.brandpack` rule JSONs, analyze PendingIntent
 * foreground/background execution semantics, compute 48x48 perceptual icon collision matrices,
 * and verify the generated rules against captured snapshot frames before signing.
 */

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import zlib from 'node:zlib';

export const MAX_INLINE_ICON_BYTES = 12 * 1024;
const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

const TWO_WHEEL_ALLOWED_ACTIONS = new Set([
  'lock', 'unlock', 'power_on', 'engine', 'find', 'li_left', 'seat_open', 'trunk',
]);

// ---------------------------------------------------------------------------
// 1. Pure Node 8-bit PNG Decoder, 48x48 Resampler, digest16 & Premultiplied L1
// ---------------------------------------------------------------------------

function paethPredictor(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

/**
 * Decodes an 8-bit non-interlaced PNG buffer into `{ width, height, rgba: Uint8Array }`.
 */
export function decodePngRgba(buffer) {
  const buf = Buffer.isBuffer(buffer) ? buffer : Buffer.from(buffer);
  if (buf.length < 33 || !buf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    throw new Error('Invalid PNG signature');
  }
  let offset = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = 0;
  let interlace = 0;
  let palette = null;
  let trns = null;
  const idatChunks = [];

  while (offset + 12 <= buf.length) {
    const length = buf.readUInt32BE(offset);
    if (offset + 12 + length > buf.length) {
      throw new Error('Truncated PNG chunk');
    }
    const type = buf.toString('ascii', offset + 4, offset + 8);
    const data = buf.subarray(offset + 8, offset + 8 + length);
    if (type === 'acTL' || type === 'fcTL' || type === 'fdAT') {
      throw new Error('Animated APNG is not supported');
    }
    if (type === 'IHDR') {
      width = data.readUInt32BE(0);
      height = data.readUInt32BE(4);
      bitDepth = data[8];
      colorType = data[9];
      interlace = data[12];
    } else if (type === 'PLTE') {
      palette = data;
    } else if (type === 'tRNS') {
      trns = data;
    } else if (type === 'IDAT') {
      idatChunks.push(data);
    } else if (type === 'IEND') {
      break;
    }
    offset += 12 + length;
  }

  if (width < 1 || height < 1) throw new Error('Invalid PNG dimensions');
  if (bitDepth !== 8) throw new Error(`Unsupported PNG bit depth: ${bitDepth}`);
  if (interlace !== 0) throw new Error('Interlaced PNG is not supported');

  const channels =
    colorType === 6 ? 4 :
    colorType === 2 ? 3 :
    colorType === 4 ? 2 :
    colorType === 0 || colorType === 3 ? 1 : 0;
  if (channels === 0) throw new Error(`Unsupported PNG colorType: ${colorType}`);

  const raw = zlib.inflateSync(Buffer.concat(idatChunks));
  const bpp = channels;
  const stride = width * bpp;
  if (raw.length < height * (1 + stride)) {
    throw new Error('Inflated PNG data shorter than expected scanlines');
  }

  const recon = new Uint8Array(height * stride);
  let srcOff = 0;
  for (let y = 0; y < height; y++) {
    const filterType = raw[srcOff++];
    const rowStart = y * stride;
    const prevRowStart = (y - 1) * stride;
    for (let x = 0; x < stride; x++) {
      const byte = raw[srcOff++];
      const left = x >= bpp ? recon[rowStart + x - bpp] : 0;
      const up = y > 0 ? recon[prevRowStart + x] : 0;
      const upLeft = y > 0 && x >= bpp ? recon[prevRowStart + x - bpp] : 0;
      let val = byte;
      if (filterType === 1) val = (byte + left) & 0xff;
      else if (filterType === 2) val = (byte + up) & 0xff;
      else if (filterType === 3) val = (byte + ((left + up) >> 1)) & 0xff;
      else if (filterType === 4) val = (byte + paethPredictor(left, up, upLeft)) & 0xff;
      else if (filterType !== 0) throw new Error(`Invalid PNG filter type: ${filterType}`);
      recon[rowStart + x] = val;
    }
  }

  const rgba = new Uint8Array(width * height * 4);
  for (let i = 0; i < width * height; i++) {
    const dst = i * 4;
    if (colorType === 6) {
      const s = i * 4;
      rgba[dst] = recon[s];
      rgba[dst + 1] = recon[s + 1];
      rgba[dst + 2] = recon[s + 2];
      rgba[dst + 3] = recon[s + 3];
    } else if (colorType === 2) {
      const s = i * 3;
      rgba[dst] = recon[s];
      rgba[dst + 1] = recon[s + 1];
      rgba[dst + 2] = recon[s + 2];
      rgba[dst + 3] = trns && trns.length >= 6
        && recon[s] === trns[1] && recon[s + 1] === trns[3] && recon[s + 2] === trns[5]
        ? 0 : 255;
    } else if (colorType === 4) {
      const s = i * 2;
      rgba[dst] = recon[s];
      rgba[dst + 1] = recon[s];
      rgba[dst + 2] = recon[s];
      rgba[dst + 3] = recon[s + 1];
    } else if (colorType === 0) {
      const g = recon[i];
      rgba[dst] = g;
      rgba[dst + 1] = g;
      rgba[dst + 2] = g;
      rgba[dst + 3] = trns && trns.length >= 2 && g === trns[1] ? 0 : 255;
    } else if (colorType === 3) {
      if (!palette) throw new Error('Indexed PNG missing PLTE chunk');
      const idx = recon[i];
      const pOff = idx * 3;
      rgba[dst] = palette[pOff] ?? 0;
      rgba[dst + 1] = palette[pOff + 1] ?? 0;
      rgba[dst + 2] = palette[pOff + 2] ?? 0;
      rgba[dst + 3] = trns && idx < trns.length ? trns[idx] : 255;
    }
  }
  return { width, height, rgba };
}

/**
 * Converts `{ width, height, rgba }` to a 48x48 `Uint32Array` of `ARGB_8888` integers.
 */
export function toArgb48Pixels(decoded) {
  const { width, height, rgba } = decoded;
  const out = new Uint32Array(48 * 48);
  for (let y = 0; y < 48; y++) {
    const sy = width === 48 && height === 48 ? y : Math.min(height - 1, Math.floor(((y + 0.5) * height) / 48));
    for (let x = 0; x < 48; x++) {
      const sx = width === 48 && height === 48 ? x : Math.min(width - 1, Math.floor(((x + 0.5) * width) / 48));
      const off = (sy * width + sx) * 4;
      const r = rgba[off];
      const g = rgba[off + 1];
      const b = rgba[off + 2];
      const a = rgba[off + 3];
      out[y * 48 + x] = ((a << 24) | (r << 16) | (g << 8) | b) >>> 0;
    }
  }
  return out;
}

/**
 * Exact JavaScript port of `SnapshotRedactor.computeIconDigest16(int[] pixels48)`.
 * Output format: `<64-hex 16x16 alpha silhouette>:<16-hex 9x8 premultiplied luma dHash>`.
 */
export function computeIconDigest16(pixels48) {
  if (!pixels48 || pixels48.length !== 48 * 48) return '';
  const alphaBits = Buffer.alloc(32, 0);
  for (let cy = 0; cy < 16; cy++) {
    for (let cx = 0; cx < 16; cx++) {
      let alphaSum = 0;
      for (let dy = 0; dy < 3; dy++) {
        const rowOffset = (cy * 3 + dy) * 48 + cx * 3;
        for (let dx = 0; dx < 3; dx++) {
          alphaSum += (pixels48[rowOffset + dx] >>> 24) & 0xff;
        }
      }
      const bitIndex = cy * 16 + cx;
      if (alphaSum >= 9 * 48) {
        alphaBits[bitIndex >>> 3] |= 1 << (7 - (bitIndex & 7));
      }
    }
  }

  const lumaGrid = new Int32Array(9 * 8);
  for (let gy = 0; gy < 8; gy++) {
    const yStart = gy * 6;
    for (let gx = 0; gx < 9; gx++) {
      const xStart = Math.min(43, gx * 5 + 1);
      let sum = 0;
      let samples = 0;
      for (let y = yStart; y < yStart + 6 && y < 48; y++) {
        for (let x = xStart; x < xStart + 5 && x < 48; x++) {
          const p = pixels48[y * 48 + x] >>> 0;
          const a = (p >>> 24) & 0xff;
          const r = Math.trunc(((p >>> 16) & 0xff) * a + 127) / 255 | 0;
          const g = Math.trunc(((p >>> 8) & 0xff) * a + 127) / 255 | 0;
          const b = Math.trunc((p & 0xff) * a + 127) / 255 | 0;
          sum += (r * 77 + g * 150 + b * 29) >> 8;
          samples++;
        }
      }
      lumaGrid[gy * 9 + gx] = samples === 0 ? 0 : Math.trunc(sum / samples);
    }
  }

  let dHash = 0n;
  for (let gy = 0; gy < 8; gy++) {
    for (let gx = 0; gx < 8; gx++) {
      dHash <<= 1n;
      if (lumaGrid[gy * 9 + gx] > lumaGrid[gy * 9 + gx + 1]) {
        dHash |= 1n;
      }
    }
  }
  return `${alphaBits.toString('hex')}:${dHash.toString(16).padStart(16, '0')}`;
}

/**
 * Exact JavaScript port of `WidgetIcons.premultipliedL1Average(int[] sample, int[] reference)`.
 */
export function premultipliedL1Average(sample, reference) {
  if (!sample || !reference || sample.length === 0 || sample.length !== reference.length) {
    return Number.POSITIVE_INFINITY;
  }
  let cost = 0;
  for (let i = 0; i < sample.length; i++) {
    const a = sample[i] >>> 0;
    const b = reference[i] >>> 0;
    const aa = (a >>> 24) & 0xff;
    const ba = (b >>> 24) & 0xff;
    const ar = Math.trunc(((a >>> 16) & 0xff) * aa + 127) / 255 | 0;
    const ag = Math.trunc(((a >>> 8) & 0xff) * aa + 127) / 255 | 0;
    const ab = Math.trunc((a & 0xff) * aa + 127) / 255 | 0;
    const br = Math.trunc(((b >>> 16) & 0xff) * ba + 127) / 255 | 0;
    const bg = Math.trunc(((b >>> 8) & 0xff) * ba + 127) / 255 | 0;
    const bb = Math.trunc((b & 0xff) * ba + 127) / 255 | 0;
    cost += Math.abs(aa - ba) + Math.abs(ar - br) + Math.abs(ag - bg) + Math.abs(ab - bb);
  }
  return cost / (sample.length * 4.0);
}

export function hexHammingDistance(hexA, hexB) {
  if (typeof hexA !== 'string' || typeof hexB !== 'string' || hexA.length !== hexB.length) return -1;
  let dist = 0;
  for (let i = 0; i < hexA.length; i++) {
    const a = parseInt(hexA[i], 16);
    const b = parseInt(hexB[i], 16);
    if (Number.isNaN(a) || Number.isNaN(b)) return -1;
    let x = a ^ b;
    while (x > 0) {
      dist += x & 1;
      x >>= 1;
    }
  }
  return dist;
}

/**
 * Computes pairwise 48x48 L1 distances and digest16 Hamming distances across candidate icons.
 * Flags visual collisions (`l1 < collisionThreshold`, default `5.0`) and disabled-state risk pairs.
 */
export function analyzeIconCollisionMatrix(iconEntries, collisionThreshold = 5.0) {
  const normalized = iconEntries.map((entry) => {
    const pixels48 = entry.pixels48 ?? (entry.pngBuffer ? toArgb48Pixels(decodePngRgba(entry.pngBuffer)) : null);
    const digest16 = entry.digest16 || (pixels48 ? computeIconDigest16(pixels48) : '');
    return {
      name: entry.name,
      role: entry.role || '',
      pixels48,
      digest16,
    };
  });

  const pairs = [];
  const collisions = [];
  const recommendedExcludeIcons = new Set();

  for (let i = 0; i < normalized.length; i++) {
    for (let j = i + 1; j < normalized.length; j++) {
      const a = normalized[i];
      const b = normalized[j];
      const l1 = a.pixels48 && b.pixels48
        ? Number(premultipliedL1Average(a.pixels48, b.pixels48).toFixed(3))
        : null;
      let alphaDist = null;
      let dhashDist = null;
      if (a.digest16.length === 81 && b.digest16.length === 81) {
        alphaDist = hexHammingDistance(a.digest16.slice(0, 64), b.digest16.slice(0, 64));
        dhashDist = hexHammingDistance(a.digest16.slice(65), b.digest16.slice(65));
      }
      const pair = { a: a.name, b: b.name, l1, alphaDist, dhashDist };
      pairs.push(pair);

      const isCloseL1 = l1 !== null && l1 < collisionThreshold;
      const isCloseDigest = alphaDist !== null && alphaDist <= 12 && dhashDist !== null && dhashDist <= 4;
      if (isCloseL1 || isCloseDigest) {
        collisions.push(pair);
        for (const candidate of [a, b]) {
          if (/(?:_dis|_disable|_disabled|_gray|_grey|_off_dis|_invalid|skeleton)/i.test(candidate.name)) {
            recommendedExcludeIcons.add(candidate.name);
          }
        }
      }
    }
  }

  return {
    icons: normalized.map(({ name, role, digest16 }) => ({ name, role, digest16 })),
    pairs,
    collisions,
    recommendedExcludeIcons: [...recommendedExcludeIcons],
  };
}

// ---------------------------------------------------------------------------
// 2. Unpacked APK Directory Scanner (Manifest + Smali PendingIntent Analysis)
// ---------------------------------------------------------------------------

function walkFilesBounded(dirPath, maxFiles = 2500) {
  const results = [];
  if (!dirPath || !fs.existsSync(dirPath)) return results;
  const stack = [dirPath];
  while (stack.length > 0 && results.length < maxFiles) {
    const current = stack.pop();
    let entries;
    try {
      entries = fs.readdirSync(current, { withFileTypes: true });
    } catch {
      continue;
    }
    entries.sort((a, b) => a.name.localeCompare(b.name));
    for (const entry of entries) {
      const full = path.join(current, entry.name);
      if (entry.isDirectory()) {
        if (entry.name === '.git' || entry.name === 'build' || entry.name === 'original') continue;
        stack.push(full);
      } else if (entry.isFile()) {
        results.push(full);
        if (results.length >= maxFiles) break;
      }
    }
  }
  return results;
}

/**
 * Scans an unpacked APK directory (apktool / jadx output) for package metadata, widget providers,
 * PendingIntent execution semantics (`getActivity` vs `getBroadcast`), and 48x48 drawable assets.
 */
export function scanUnpackedApkDir(apkDir, options = {}) {
  if (!apkDir || !fs.existsSync(apkDir)) {
    return null;
  }
  const targetProviderHint = options.provider || '';
  const iconPrefixHint = options.iconPrefix || '';

  let packageName = '';
  let versionCode = 0;
  let versionName = '';
  const providers = [];

  const manifestPath = path.join(apkDir, 'AndroidManifest.xml');
  if (fs.existsSync(manifestPath)) {
    const xml = fs.readFileSync(manifestPath, 'utf8');
    const pkgMatch = xml.match(/\bpackage\s*=\s*"([^"]+)"/);
    if (pkgMatch) packageName = pkgMatch[1].trim();
    const vcMatch = xml.match(/android:versionCode\s*=\s*"(\d+)"/);
    if (vcMatch) versionCode = Number(vcMatch[1]);
    const vnMatch = xml.match(/android:versionName\s*=\s*"([^"]+)"/);
    if (vnMatch) versionName = vnMatch[1].trim();

    const receiverRegex = /<receiver\b([\s\S]*?)<\/receiver>/g;
    let m;
    while ((m = receiverRegex.exec(xml)) !== null) {
      const block = m[0];
      if (!block.includes('android.appwidget.action.APPWIDGET_UPDATE')) continue;
      const nameMatch = block.match(/android:name\s*=\s*"([^"]+)"/);
      if (nameMatch) {
        let cls = nameMatch[1].trim();
        if (cls.startsWith('.') && packageName) cls = `${packageName}${cls}`;
        else if (!cls.includes('.') && packageName) cls = `${packageName}.${cls}`;
        providers.push(cls);
      }
    }
  }

  const apktoolYmlPath = path.join(apkDir, 'apktool.yml');
  if (fs.existsSync(apktoolYmlPath)) {
    const yml = fs.readFileSync(apktoolYmlPath, 'utf8');
    if (!versionCode) {
      const vc = yml.match(/\bversionCode:\s*'?(\d+)'?/);
      if (vc) versionCode = Number(vc[1]);
    }
    if (!versionName) {
      const vn = yml.match(/\bversionName:\s*'?([^'\r\n]+)'?/);
      if (vn) versionName = vn[1].trim();
    }
  }

  const allFiles = walkFilesBounded(apkDir, 4000);
  const codeFiles = allFiles.filter((f) => /\.(?:smali|java|kt)$/i.test(f));

  const providerShort = targetProviderHint
    ? targetProviderHint.split('.').pop().toLowerCase()
    : '';
  let widgetActivityCalls = 0;
  let widgetBroadcastCalls = 0;
  let widgetServiceCalls = 0;
  const evidenceFiles = [];

  const getActivityPattern =
    /PendingIntent;->getActivit(?:y|ies)\b|PendingIntent\.getActivit(?:y|ies)\b/g;
  const getBroadcastPattern =
    /PendingIntent;->getBroadcast\b|PendingIntent\.getBroadcast\b/g;
  const getServicePattern =
    /PendingIntent;->get(?:Foreground)?Service\b|PendingIntent\.get(?:Foreground)?Service\b/g;

  for (const file of codeFiles) {
    const rel = path.relative(apkDir, file).replace(/\\/g, '/');
    const lowerRel = rel.toLowerCase();
    const isWidgetRelated =
      lowerRel.includes('widget') ||
      lowerRel.includes('appwidget') ||
      lowerRel.includes('glance') ||
      (providerShort && lowerRel.includes(providerShort));
    if (!isWidgetRelated) continue;

    let content;
    try {
      content = fs.readFileSync(file, 'utf8');
    } catch {
      continue;
    }
    const usesRemoteViews =
      content.includes('RemoteViews') ||
      content.includes('setOnClickPendingIntent') ||
      content.includes('AppWidget') ||
      content.includes('glance');
    if (!usesRemoteViews && !providerShort) continue;

    const actMatches = content.match(getActivityPattern);
    const bcastMatches = content.match(getBroadcastPattern);
    const svcMatches = content.match(getServicePattern);
    const aCount = actMatches ? actMatches.length : 0;
    const bCount = bcastMatches ? bcastMatches.length : 0;
    const sCount = svcMatches ? svcMatches.length : 0;
    if (aCount + bCount + sCount > 0) {
      widgetActivityCalls += aCount;
      widgetBroadcastCalls += bCount;
      widgetServiceCalls += sCount;
      evidenceFiles.push({
        file: rel,
        getActivity: aCount,
        getBroadcast: bCount,
        getService: sCount,
      });
    }
  }

  let recommendedExecutionMode = 'auto';
  let rationale = '未检出明确小组件 PendingIntent 字节码调用，默认使用 executionMode="auto" 交由客户端三层自动嗅探';
  if (widgetActivityCalls > 0 && widgetBroadcastCalls === 0 && widgetServiceCalls === 0) {
    recommendedExecutionMode = 'foreground';
    rationale = `小组件相关字节码仅检出 PendingIntent.getActivity (${widgetActivityCalls} 处)，零后台广播/服务点击意图`;
  } else if (widgetActivityCalls === 0 && (widgetBroadcastCalls > 0 || widgetServiceCalls > 0)) {
    recommendedExecutionMode = 'background';
    rationale = `小组件相关字节码仅检出后台 PendingIntent.getBroadcast/getService (${widgetBroadcastCalls + widgetServiceCalls} 处)，支持静默直控`;
  } else if (widgetActivityCalls > 0 && (widgetBroadcastCalls > 0 || widgetServiceCalls > 0)) {
    recommendedExecutionMode = 'auto';
    rationale = `小组件字节码同时包含 getActivity (${widgetActivityCalls} 处) 与 getBroadcast/getService (${widgetBroadcastCalls + widgetServiceCalls} 处)，属于混合跳前台/后台直控组件，推荐 executionMode="auto" 按槽位精细识别`;
  }

  // Scan candidate PNG icons in res/drawable* and res/mipmap*
  const pngDrawables = new Map();
  for (const file of allFiles) {
    const rel = path.relative(apkDir, file).replace(/\\/g, '/');
    if (!/^res\/(?:drawable|mipmap)[^/]*\/[^/]+\.png$/i.test(rel)) continue;
    if (/\.9\.png$/i.test(rel)) continue;
    const baseName = path.basename(file, '.png');
    if (iconPrefixHint && !baseName.startsWith(iconPrefixHint)) continue;
    if (!iconPrefixHint && !/(?:widget|wg_|lock|unlock|air|climate|trunk|find|horn|door|window|seat|start|power)/i.test(baseName)) {
      continue;
    }
    if (pngDrawables.has(baseName)) continue;
    try {
      const buf = fs.readFileSync(file);
      if (buf.length > 256 * 1024) continue;
      const decoded = decodePngRgba(buf);
      if (decoded.width > 256 || decoded.height > 256) continue;
      pngDrawables.set(baseName, {
        name: baseName,
        relPath: rel,
        pixels48: toArgb48Pixels(decoded),
      });
    } catch {
      // Skip non-8bit or malformed asset
    }
  }

  const collisionReport = analyzeIconCollisionMatrix([...pngDrawables.values()]);

  return {
    packageName,
    officialVersion: versionCode,
    officialVersionName: versionName,
    providers,
    executionModeReport: {
      recommendedExecutionMode,
      activityCallCount: widgetActivityCalls,
      broadcastCallCount: widgetBroadcastCalls,
      serviceCallCount: widgetServiceCalls,
      evidenceFiles,
      rationale,
    },
    drawableCount: pngDrawables.size,
    collisionReport,
  };
}

// ---------------------------------------------------------------------------
// 3. Inline Brand Icon Validator (PNG / WebP <= 12 KB)
// ---------------------------------------------------------------------------

export function inspectBrandIconBuffer(buffer) {
  const buf = Buffer.isBuffer(buffer) ? buffer : Buffer.from(buffer);
  if (buf.length === 0) throw new Error('Brand icon file is empty');
  if (buf.length > MAX_INLINE_ICON_BYTES) {
    throw new Error(`Inline brand icon exceeds 12KB limit (${buf.length} bytes)`);
  }
  if (buf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    const png = decodePngRgba(buf);
    if (png.width > 512 || png.height > 512) {
      throw new Error(`PNG icon dimensions exceed 512x512 (${png.width}x${png.height})`);
    }
    return {
      mimeType: 'image/png',
      width: png.width,
      height: png.height,
      sha256: crypto.createHash('sha256').update(buf).digest('hex'),
      dataUri: `data:image/png;base64,${buf.toString('base64')}`,
    };
  }
  if (buf.length >= 20 && buf.toString('ascii', 0, 4) === 'RIFF' && buf.toString('ascii', 8, 12) === 'WEBP') {
    const chunkType = buf.toString('ascii', 12, 16);
    if (chunkType === 'VP8X' && (buf[20] & 0x02) !== 0) {
      throw new Error('Animated WebP is not supported for brand icons');
    }
    return {
      mimeType: 'image/webp',
      sha256: crypto.createHash('sha256').update(buf).digest('hex'),
      dataUri: `data:image/webp;base64,${buf.toString('base64')}`,
    };
  }
  throw new Error('Only PNG or WebP brand icons are supported');
}

// ---------------------------------------------------------------------------
// 4. Snapshot-to-Schema-3 BrandPack Rule Synthesis
// ---------------------------------------------------------------------------

function sanitizeBrandId(rawId, packageName) {
  if (rawId && /^[A-Z][A-Z0-9_]{1,23}$/.test(rawId.trim().toUpperCase())) {
    return rawId.trim().toUpperCase();
  }
  const parts = (packageName || 'oem.brand').split('.').filter(
    (p) => !['com', 'cn', 'net', 'org', 'app', 'android', 'mobile', 'car', 'auto', 'vehicle'].includes(p.toLowerCase()),
  );
  const candidate = (parts[0] || 'CUSTOM').replace(/[^A-Za-z0-9_]/g, '').toUpperCase();
  const prefixed = /^[A-Z]/.test(candidate) ? candidate : `B_${candidate}`;
  return prefixed.slice(0, 24).padEnd(2, 'X');
}

function inferActionFromHintOrLabel(textOrId, vehicleType) {
  const s = (textOrId || '').toLowerCase();
  if (!s) return null;
  if (/(?:unlock|开锁|解锁|撤防|解防)/.test(s) && !/(?:trunk|尾门|后备|座桶)/.test(s)) {
    return { id: 'lock', label: '车锁', dirKey: 'unlock' };
  }
  if (/(?:lock|上锁|锁车|闭锁|设防|车锁)/.test(s)) {
    return { id: 'lock', label: '车锁', dirKey: 'unlock' };
  }
  if (vehicleType === 'two_wheel' && /(?:seat|cushion|bucket|座桶|鞍座)/.test(s)) {
    return { id: 'seat_open', label: '开座桶', dirKey: 'tap' };
  }
  if (vehicleType === 'two_wheel' && /(?:power|start|启动|上电|电源)/.test(s)) {
    return { id: 'power_on', label: '启动', dirKey: 'tap' };
  }
  if (/(?:trunk|tailgate|back_?door|后备箱|后备厢|尾门)/.test(s)) {
    return { id: 'trunk', label: vehicleType === 'two_wheel' ? '开座桶' : '后备箱', dirKey: 'open' };
  }
  if (/(?:climate|air|ac\b|hvac|空调)/.test(s)) {
    return vehicleType === 'two_wheel' ? null : { id: 'climate', label: '空调', dirKey: 'open' };
  }
  if (/(?:vent|透气|通风)/.test(s)) {
    return vehicleType === 'two_wheel' ? null : { id: 'window_vent', label: '车窗透气', dirKey: 'open' };
  }
  if (/(?:window|车窗)/.test(s)) {
    return vehicleType === 'two_wheel' ? null : { id: 'window_open', label: '车窗', dirKey: 'open' };
  }
  if (/(?:find|horn|flash|honk|whistle|call|寻车|鸣笛|闪灯|找车)/.test(s)) {
    return { id: 'find', label: '寻车', dirKey: 'tap' };
  }
  if (/(?:engine|remote_start|ble_start|发动机|远程启动|引擎)/.test(s)) {
    return { id: 'engine', label: vehicleType === 'two_wheel' ? '启动' : '远程启动', dirKey: 'tap' };
  }
  return null;
}

function isPlaceholderText(text) {
  if (!text) return true;
  const t = String(text).trim();
  return !t || t.includes('--') || t === '—' || t === '-';
}

function isHeaderAuxControl(node) {
  const s = `${node.id || ''} ${node.text || ''} ${node.desc || ''}`.toLowerCase();
  return /(?:refresh|reload|update_time|setting|config|刷新|设置|配置)/.test(s);
}

/**
 * Compiles a `schema: 3` (or `schema: 2`) BrandPack JSON object from a `.pccsnap.json` object
 * and optional unpacked APK scan + icon buffers.
 */
export function buildBrandPackFromInputs({
  snapshot,
  apkScan = null,
  id = '',
  name = '',
  version = 1,
  schema = 3,
  vehicleType = 'car',
  iconBuffer = null,
  darkIconBuffer = null,
  minPhoneVersionCode = null,
  actionHints = {},
  carAudioKeywords = [],
} = {}) {
  if (!snapshot || !Array.isArray(snapshot.frames) || snapshot.frames.length === 0) {
    throw new Error('Snapshot must contain at least one captured frame');
  }
  const target = snapshot.target || {};
  const packageName = target.packageName || apkScan?.packageName || '';
  const provider = target.provider || apkScan?.providers?.[0] || '';
  const officialVersion = Number(target.officialVersionCode || apkScan?.officialVersion || 1);
  const officialVersionName = String(target.officialVersionName || apkScan?.officialVersionName || '');
  const certificate = String(target.certificateSha256 || '').toLowerCase();
  if (!packageName || !provider) {
    throw new Error('Missing packageName or provider in snapshot target / apkScan');
  }
  if (!/^[0-9a-f]{64}$/.test(certificate)) {
    throw new Error('Missing or invalid 64-hex certificateSha256 in snapshot target');
  }

  const brandId = sanitizeBrandId(id || (target.brandId !== 'UNLISTED' ? target.brandId : ''), packageName);
  const brandName = (name || target.appLabel || brandId).trim().slice(0, 24);
  const resolvedType = vehicleType === 'two_wheel' ? 'two_wheel' : 'car';

  // Prefer the first ready frame with clickable children
  const primaryFrame =
    snapshot.frames.find((f) => Array.isArray(f.nodes) && f.nodes.some((n) => n.path !== '0' && n.vis === 'V' && n.click)) ||
    snapshot.frames[0];
  const rootLayout = primaryFrame.rootLayout || target.initialLayout || 'widget_root';
  const alternateLayouts = [
    ...new Set(
      snapshot.frames
        .map((f) => f.rootLayout)
        .filter((l) => l && l !== rootLayout),
    ),
  ];

  // Verify/compute 48x48 icon digests from snapshot.icons dictionary if png48 is embedded
  const snapshotIcons = snapshot.icons || {};
  const iconDigestMap = new Map();
  const snapshotIconEntries = [];
  for (const [iconRef, info] of Object.entries(snapshotIcons)) {
    let digest16 = info.digest16 || '';
    let pixels48 = null;
    if (info.png48) {
      const pngBuf = Buffer.from(info.png48, 'base64');
      pixels48 = toArgb48Pixels(decodePngRgba(pngBuf));
      const computed = computeIconDigest16(pixels48);
      if (!digest16) digest16 = computed;
    }
    if (digest16) {
      iconDigestMap.set(iconRef, digest16);
      snapshotIconEntries.push({ name: iconRef, digest16, pixels48 });
    }
  }
  const snapshotCollisionReport = analyzeIconCollisionMatrix(snapshotIconEntries);

  const nodes = primaryFrame.nodes || [];
  const byPath = new Map(nodes.map((n) => [n.path, n]));

  // Identify telemetry fields
  const fields = {};
  let refreshId = '';
  let settingsId = '';
  let vehicleContainerId = '';

  const rootChildrenContainers = nodes.filter(
    (n) => /^0\.\d+$/.test(n.path) && n.vis === 'V' && n.id && /(?:Layout|Group|View)/i.test(n.cls || ''),
  );
  if (rootChildrenContainers.length > 0) {
    vehicleContainerId = rootChildrenContainers[0].id;
  } else {
    const rootNode = byPath.get('0');
    vehicleContainerId = rootNode?.id || '';
  }

  for (const node of nodes) {
    const nid = node.id || '';
    if (!nid) continue;
    const lowerId = nid.toLowerCase();
    const txt = node.text || '';
    const hints = Array.isArray(node.hints) ? node.hints : [];

    if (!fields.login && (/(?:no_?login|unlogin|guest|visitor)/.test(lowerId) || hints.includes('login_gate'))) {
      if (node.vis !== 'V') fields.login = nid;
    }
    if (!fields.noCar && (/(?:no_?car|unbind|empty_?car|add_?car)/.test(lowerId) || hints.includes('nocar_gate'))) {
      if (node.vis !== 'V') fields.noCar = nid;
    }
    if (!refreshId && node.click && /(?:refresh|reload|update_time|sx\b)/.test(lowerId)) {
      refreshId = nid;
    }
    if (!settingsId && node.click && /(?:setting|config|edit)/.test(lowerId)) {
      settingsId = nid;
    }
    if (node.vis !== 'V') continue;

    if (!fields.vehicleImage && node.imageSkipped === 'LARGE_HERO_IMAGE') {
      fields.vehicleImage = nid;
    }
    if (node.progress && !node.progress.indeterminate) {
      if (resolvedType !== 'two_wheel' && /(?:fuel|oil)/.test(lowerId)) {
        fields.fuelBars = fields.fuelBars || [];
        if (!fields.fuelBars.includes(nid)) fields.fuelBars.push(nid);
      } else {
        fields.electricBars = fields.electricBars || [];
        if (!fields.electricBars.includes(nid)) fields.electricBars.push(nid);
      }
      continue;
    }

    if (!/(?:TextView|Button)/i.test(node.cls || '')) continue;

    if (!fields.time && (/(?:time|update|sync)/.test(lowerId) || /<HH:MM|<DATE>|分钟前|小时前|刚刚|更新于/.test(txt))) {
      fields.time = nid;
      continue;
    }
    if (!fields.electric && (/(?:elec|ev_?range|power_?range|endurance|range|mileage|autonomie)/.test(lowerId) || /\bkm\b|公里/i.test(txt))) {
      if (resolvedType !== 'two_wheel' && /(?:fuel|oil)/.test(lowerId)) {
        fields.fuel = nid;
      } else if (/(?:total|comprehensive|综合)/.test(lowerId)) {
        fields.total = nid;
      } else {
        fields.electric = nid;
      }
      continue;
    }
    if (!fields.battery && (/(?:soc|battery|percent|power_?pct)/.test(lowerId) || /%/.test(txt))) {
      if (resolvedType !== 'two_wheel' && /(?:fuel|oil)/.test(lowerId)) {
        fields.fuelPercent = nid;
      } else {
        fields.battery = nid;
      }
      continue;
    }
    if (!fields.motion && (/(?:status|state|motion|lock_?state|park)/.test(lowerId) || /(?:驻车|锁车|已锁|未锁|停放|休眠|在线)/.test(txt))) {
      fields.motion = nid;
      continue;
    }
    if (!fields.vehicleName && /(?:name|title|model|plate|nick)/.test(lowerId)) {
      fields.vehicleName = nid;
    }
  }

  // Determine telemetryPolicy automatically
  const hasAnyEnergyField = Boolean(
    fields.total || fields.electric || fields.battery || fields.fuel || fields.fuelPercent ||
    fields.electricBars || fields.fuelBars,
  );
  const allDeclaredEnergyPlaceholder = hasAnyEnergyField && [
    fields.total, fields.electric, fields.battery, fields.fuel, fields.fuelPercent,
  ]
    .filter(Boolean)
    .every((fid) => {
      const matchNode = nodes.find((n) => n.id === fid && n.vis === 'V');
      return !matchNode || isPlaceholderText(matchNode.text);
    }) && !fields.electricBars && !fields.fuelBars;

  if (!hasAnyEnergyField) {
    fields.telemetryPolicy = 'control_only';
    fields.defaultStatusLabel = `${brandName}车控`;
    if (vehicleContainerId) {
      fields.controlOnlyReadyWhenVisible = [vehicleContainerId];
    }
  } else if (allDeclaredEnergyPlaceholder || !fields.time) {
    fields.telemetryPolicy = 'optional_when_controls_ready';
    if (!fields.time) fields.timePolicy = 'host_observed';
  }

  // Identify clickable control slots and pair with descendant/self icon + label nodes
  const clickableCandidates = nodes.filter(
    (n) => n.path !== '0' && n.vis === 'V' && n.click && n.id && !isHeaderAuxControl(n),
  );

  // Track Frame B icon transitions on the same node path/id (e.g., stateful lock toggle!)
  const frameB = snapshot.frames.length > 1 ? snapshot.frames[1] : null;
  const frameBDigestByNodeId = new Map();
  if (frameB && Array.isArray(frameB.nodes)) {
    for (const bNode of frameB.nodes) {
      const d = bNode.digest16 || (bNode.iconRef ? iconDigestMap.get(bNode.iconRef) : '');
      if (bNode.id && d) frameBDigestByNodeId.set(bNode.id, d);
      if (bNode.path && d) frameBDigestByNodeId.set(`path:${bNode.path}`, d);
    }
  }

  const slots = [];
  const actionsById = new Map();
  const usedContainers = new Set();
  const usedIconIds = new Set();

  const defaultCycleActions = resolvedType === 'two_wheel'
    ? [
        { id: 'lock', label: '车锁', dirKey: 'unlock' },
        { id: 'seat_open', label: '开座桶', dirKey: 'tap' },
        { id: 'find', label: '寻车', dirKey: 'tap' },
        { id: 'power_on', label: '启动', dirKey: 'tap' },
      ]
    : [
        { id: 'lock', label: '车锁', dirKey: 'unlock' },
        { id: 'climate', label: '空调', dirKey: 'open' },
        { id: 'trunk', label: '后备箱', dirKey: 'open' },
        { id: 'find', label: '寻车', dirKey: 'tap' },
      ];

  for (let idx = 0; idx < clickableCandidates.length && slots.length < 8; idx++) {
    const clickNode = clickableCandidates[idx];
    if (usedContainers.has(clickNode.id)) continue;

    const prefix = `${clickNode.path}.`;
    const descendants = nodes.filter((n) => n.vis === 'V' && (n.path === clickNode.path || n.path.startsWith(prefix)));
    const iconNode = descendants.find((n) => n.digest16 || (n.iconRef && iconDigestMap.get(n.iconRef)));
    const labelNode = descendants.find((n) => /(?:TextView|Button)/i.test(n.cls || '') && n.text && !isPlaceholderText(n.text));
    if (!iconNode && !labelNode) continue;

    const iconId = iconNode?.id || clickNode.id;
    if (iconNode && usedIconIds.has(iconId) && iconId !== clickNode.id) {
      // Collection or shared child ID; skip duplicate raw ID unless distinct container
    }
    usedContainers.add(clickNode.id);
    if (iconId) usedIconIds.add(iconId);

    const slotEntry = { container: clickNode.id, icon: iconId };
    if (labelNode?.id && labelNode.id !== clickNode.id && !slots.some((s) => s.label === labelNode.id)) {
      slotEntry.label = labelNode.id;
    }
    slots.push(slotEntry);

    const digestA = iconNode?.digest16 || (iconNode?.iconRef ? iconDigestMap.get(iconNode.iconRef) : '');
    const digestB = iconNode
      ? (frameBDigestByNodeId.get(iconNode.id) || frameBDigestByNodeId.get(`path:${iconNode.path}`) || '')
      : '';

    const explicitHint = actionHints[clickNode.id] || actionHints[String(slots.length - 1)] || null;
    const inferred =
      (explicitHint && {
        id: explicitHint.id,
        label: explicitHint.label || explicitHint.id,
        dirKey: explicitHint.dirKey || (explicitHint.id === 'lock' ? 'unlock' : explicitHint.id === 'find' ? 'tap' : 'open'),
      }) ||
      inferActionFromHintOrLabel(`${clickNode.id} ${iconId} ${labelNode?.text || ''} ${clickNode.desc || ''}`, resolvedType) ||
      defaultCycleActions[(slots.length - 1) % defaultCycleActions.length];

    if (!inferred) continue;
    if (resolvedType === 'two_wheel' && !TWO_WHEEL_ALLOWED_ACTIONS.has(inferred.id)) continue;

    let actionObj = actionsById.get(inferred.id);
    if (!actionObj) {
      actionObj = { id: inferred.id, label: inferred.label };
      actionsById.set(inferred.id, actionObj);
    }

    if (digestA) {
      const tokenA = `digest16:${digestA}`;
      actionObj[inferred.dirKey] = actionObj[inferred.dirKey] || [];
      if (!actionObj[inferred.dirKey].includes(tokenA)) {
        actionObj[inferred.dirKey].push(tokenA);
      }
      if (digestB && digestB !== digestA) {
        const oppositeDir =
          inferred.id === 'lock' ? (inferred.dirKey === 'unlock' ? 'lock' : 'unlock') :
          inferred.dirKey === 'open' ? 'close' :
          inferred.dirKey === 'close' ? 'open' : null;
        if (oppositeDir) {
          const tokenB = `digest16:${digestB}`;
          actionObj[oppositeDir] = actionObj[oppositeDir] || [];
          if (!actionObj[oppositeDir].includes(tokenB)) {
            actionObj[oppositeDir].push(tokenB);
          }
        }
      }
    } else if (labelNode?.text && slotEntry.label) {
      actionObj.tapLabels = actionObj.tapLabels || [];
      if (!actionObj.tapLabels.includes(labelNode.text)) {
        actionObj.tapLabels.push(labelNode.text);
      }
    }
  }

  // Determine foregroundLaunch / executionMode from bytecode report + snapshot evidence
  const hasRealControlSlots = slots.length > 0 && actionsById.size > 0;
  const apkMode = apkScan?.executionModeReport?.recommendedExecutionMode || 'auto';
  const snapshotRedirected = Boolean(snapshot.redirectedToOfficialApp) && hasRealControlSlots;
  const effectiveExecutionMode =
    apkMode === 'foreground' || snapshotRedirected ? 'foreground' :
    apkMode === 'background' && !snapshotRedirected ? 'background' :
    'auto';

  const rules = {
    schema,
    id: brandId,
    name: brandName,
    version,
  };
  if (resolvedType === 'two_wheel') {
    rules.vehicle_type = 'two_wheel';
  }
  if (minPhoneVersionCode !== null && minPhoneVersionCode !== undefined) {
    rules.minPhoneVersionCode = Number(minPhoneVersionCode);
  } else if (schema === 2) {
    rules.minPhoneVersionCode = Number(snapshot.environment?.appVersionCode || 220);
  }
  if (officialVersionName || schema === 2) {
    rules.officialVersionName = officialVersionName || '1.0.0';
  }
  rules.packageName = packageName;
  rules.provider = provider;
  rules.officialVersion = officialVersion;
  rules.certificate = certificate;
  rules.layout = rootLayout;

  if (iconBuffer) {
    const inspected = inspectBrandIconBuffer(iconBuffer);
    if (schema >= 3) {
      rules.iconInline = inspected.dataUri;
    } else {
      const ext = inspected.mimeType === 'image/png' ? 'png' : 'webp';
      rules.icon = {
        path: `${brandId.toLowerCase()}/v${version}/icon.${ext}`,
        sha256: inspected.sha256,
      };
    }
  }
  if (darkIconBuffer && schema >= 3) {
    const inspectedDark = inspectBrandIconBuffer(darkIconBuffer);
    rules.darkIconInline = inspectedDark.dataUri;
  }
  rules.changeNotes = `基于端侧脱敏快照自动生成 ${brandName} v${version} 适配规则。`;
  rules.fields = fields;

  if (hasRealControlSlots) {
    const controls = {
      profile: 'icon_buttons',
      vehicleContainer: vehicleContainerId || rootLayout,
      iconMatching: {
        allowRasterAlpha: true,
        allowDirectionalPair: true,
      },
      slots,
      actions: [...actionsById.values()],
    };
    if (alternateLayouts.length > 0) {
      controls.alternateLayout = alternateLayouts.length === 1 ? alternateLayouts[0] : alternateLayouts;
    }
    if (refreshId) {
      controls.refresh = refreshId;
    } else if (schema < 3) {
      controls.refresh = fields.time || '__dsl_no_refresh';
    }
    if (settingsId) {
      controls.settings = settingsId;
    }
    if (schema < 3) {
      controls.iconPrefix = 'ic_widget_';
    }
    if (effectiveExecutionMode === 'foreground') {
      controls.foregroundLaunch = true;
      controls.executionMode = 'foreground';
    } else {
      controls.foregroundLaunch = false;
      controls.executionMode = effectiveExecutionMode;
    }
    const mergedExcludes = [
      ...(apkScan?.collisionReport?.recommendedExcludeIcons || []),
      ...(snapshotCollisionReport.recommendedExcludeIcons || []),
    ].filter((n) => /^[a-zA-Z_][a-zA-Z_0-9]{0,79}$/.test(n));
    if (mergedExcludes.length > 0) {
      controls.excludeIcons = [...new Set(mergedExcludes)].slice(0, 16);
    }
    rules.controls = controls;
  }

  if (Array.isArray(carAudioKeywords) && carAudioKeywords.length > 0) {
    rules.companionHints = {
      carAudioKeywords: carAudioKeywords.map((k) => String(k).trim()).filter((k) => k.length >= 2),
    };
  }

  const simulation = simulatePackAgainstSnapshot(rules, snapshot);

  return {
    rules,
    report: {
      brandId,
      brandName,
      schema,
      vehicleType: resolvedType,
      executionMode: effectiveExecutionMode,
      executionModeDetail: apkScan?.executionModeReport || {
        recommendedExecutionMode: effectiveExecutionMode,
        rationale: snapshotRedirected
          ? '快照实测存在真实控车槽位且 redirectedToOfficialApp=true，标记 foreground'
          : '无解包字节码输入，默认启用客户端三层自动嗅探 (executionMode="auto")',
      },
      snapshotCollisionReport,
      apkCollisionReport: apkScan?.collisionReport || null,
      simulation,
    },
  };
}

// ---------------------------------------------------------------------------
// 5. Deterministic Snapshot Simulation Harness
// ---------------------------------------------------------------------------

/**
 * Simulates `BrandPack` + `WidgetTree` + `WidgetIcons` interpretation of `rules` against every
 * frame in `snapshot`, reporting layout hits, login/noCar gates, telemetry readiness, and slot matches.
 */
export function simulatePackAgainstSnapshot(rules, snapshot) {
  const warnings = [];
  const errors = [];
  if (!rules || !snapshot || !Array.isArray(snapshot.frames) || snapshot.frames.length === 0) {
    return { passed: false, frameReports: [], matchedSlots: 0, totalDeclaredSlots: 0, telemetryReady: false, warnings, errors: ['Empty rules or snapshot frames'] };
  }

  const snapshotIcons = snapshot.icons || {};
  const allowedLayouts = new Set([rules.layout]);
  const alt = rules.controls?.alternateLayout;
  if (typeof alt === 'string' && alt) allowedLayouts.add(alt);
  else if (Array.isArray(alt)) alt.forEach((x) => allowedLayouts.add(x));

  // Build digest16 lookup table from rules.controls.actions
  const digestTable = new Map();
  const labelTable = new Map();
  for (const act of rules.controls?.actions || []) {
    for (const dirKey of ['unlock', 'lock', 'open', 'close', 'tap']) {
      for (const item of act[dirKey] || []) {
        if (typeof item === 'string' && item.startsWith('digest16:')) {
          digestTable.set(item.slice('digest16:'.length), { action: act.id, direction: dirKey });
        }
      }
    }
    for (const lbl of act.tapLabels || []) {
      labelTable.set(lbl, { action: act.id, direction: 'tap' });
    }
  }

  const maxAlphaDist = rules.controls?.iconMatching?.maxAlphaDistance ?? 24;
  const maxDhashDist = rules.controls?.iconMatching?.maxDhashDistance ?? 10;

  function matchDigest(liveDigest) {
    if (!liveDigest || liveDigest.length !== 81) return null;
    if (digestTable.has(liveDigest)) return digestTable.get(liveDigest);
    let best = null;
    for (const [refDigest, target] of digestTable.entries()) {
      const aDist = hexHammingDistance(liveDigest.slice(0, 64), refDigest.slice(0, 64));
      const dDist = hexHammingDistance(liveDigest.slice(65), refDigest.slice(65));
      if (aDist >= 0 && aDist <= maxAlphaDist && dDist >= 0 && dDist <= maxDhashDist) {
        if (!best || aDist < best.aDist || (aDist === best.aDist && dDist < best.dDist)) {
          best = { target, aDist, dDist };
        }
      }
    }
    return best ? best.target : null;
  }

  const declaredSlots = rules.controls?.slots || [];
  const frameReports = [];
  let anyReadyFramePassed = false;
  let bestMatchedSlots = 0;

  for (const frame of snapshot.frames) {
    const nodes = frame.nodes || [];
    const visibleById = new Map();
    for (const n of nodes) {
      if (n.vis === 'V' && n.id && !visibleById.has(n.id)) {
        visibleById.set(n.id, n);
      }
    }

    const layoutMatched =
      allowedLayouts.has(frame.rootLayout) ||
      (String(rules.layout || '').startsWith('root_alias_') && String(frame.rootLayout || '').startsWith('root_alias_'));

    const f = rules.fields || {};
    const noCarIds = Array.isArray(f.noCar) ? f.noCar : (f.noCar ? [f.noCar] : []);
    const blockedByOverlay =
      Boolean(f.login && visibleById.has(f.login)) ||
      noCarIds.some((id) => visibleById.has(id));

    const containerId = rules.controls?.vehicleContainer || '';
    const containerVisible = !containerId || containerId === frame.rootLayout || visibleById.has(containerId);

    // Match slots in this frame
    const slotMatches = [];
    for (const slot of declaredSlots) {
      const containerNode = visibleById.get(slot.container);
      if (!containerNode) {
        slotMatches.push({ slot: slot.container, matched: false, reason: 'container_hidden_or_missing' });
        continue;
      }
      const prefix = `${containerNode.path}.`;
      const subNodes = nodes.filter((n) => n.vis === 'V' && (n.path === containerNode.path || n.path.startsWith(prefix)));
      const iconNode = subNodes.find((n) => n.id === slot.icon) || subNodes.find((n) => n.digest16 || n.iconRef);
      const labelNode = slot.label ? subNodes.find((n) => n.id === slot.label) : null;
      const liveDigest = iconNode?.digest16 || (iconNode?.iconRef ? snapshotIcons[iconNode.iconRef]?.digest16 : '') || '';

      let hit = liveDigest ? matchDigest(liveDigest) : null;
      if (!hit && labelNode?.text && labelTable.has(labelNode.text)) {
        hit = labelTable.get(labelNode.text);
      }
      slotMatches.push({
        slot: slot.container,
        matched: Boolean(hit),
        action: hit?.action || null,
        direction: hit?.direction || null,
        digest16: liveDigest,
        reason: hit ? 'ok' : 'icon_or_label_unmatched',
      });
    }

    const matchedSlotCount = slotMatches.filter((s) => s.matched).length;
    if (matchedSlotCount > bestMatchedSlots) bestMatchedSlots = matchedSlotCount;

    // Check telemetry readiness
    const policy = f.telemetryPolicy || 'strict';
    const energyKeys = [f.total, f.electric, f.battery, f.fuel, f.fuelPercent].flat().filter(Boolean);
    const barKeys = [...(f.electricBars || []), ...(f.fuelBars || [])];
    const hasLiveNumber =
      energyKeys.some((k) => {
        const n = visibleById.get(k);
        return n && n.text && !isPlaceholderText(n.text) && (/\d|<NUM:|<DEC:/.test(n.text));
      }) ||
      barKeys.some((k) => {
        const n = visibleById.get(k);
        return n && n.progress && !n.progress.indeterminate && n.progress.val > 0 && n.progress.val !== 50;
      });

    let telemetryReady = false;
    let blocker = '';
    if (!layoutMatched) {
      blocker = `layout_mismatch(${frame.rootLayout} != ${rules.layout})`;
    } else if (blockedByOverlay) {
      blocker = 'login_or_nocar_overlay';
    } else if (!containerVisible) {
      blocker = `vehicle_container_hidden(${containerId})`;
    } else if (policy === 'control_only') {
      const readyReqs = f.controlOnlyReadyWhenVisible || [];
      const blockedReqs = f.controlOnlyBlockedWhenVisible || [];
      telemetryReady =
        readyReqs.every((id) => id === frame.rootLayout || visibleById.has(id)) &&
        !blockedReqs.some((id) => visibleById.has(id));
      if (!telemetryReady) blocker = 'control_only_panel_not_ready';
    } else if (hasLiveNumber) {
      telemetryReady = true;
    } else if (policy === 'optional_when_controls_ready' && matchedSlotCount > 0) {
      telemetryReady = true;
    } else {
      blocker = 'energy_empty';
    }

    const controlsOk = declaredSlots.length === 0 || matchedSlotCount > 0;
    if (layoutMatched && !blockedByOverlay && telemetryReady && controlsOk) {
      anyReadyFramePassed = true;
    }

    frameReports.push({
      label: frame.label || 'frame',
      rootLayout: frame.rootLayout || '',
      layoutMatched,
      blockedByOverlay,
      telemetryReady,
      blocker,
      matchedSlotCount,
      totalDeclaredSlots: declaredSlots.length,
      slotMatches,
    });
  }

  if (!anyReadyFramePassed) {
    const reasons = frameReports.map((r) => `${r.label}:${r.blocker || 'no_slots_matched'}`).join(', ');
    errors.push(`Simulation did not pass on any frame (${reasons})`);
  }
  if (declaredSlots.length > 0 && bestMatchedSlots < declaredSlots.length) {
    warnings.push(`Matched ${bestMatchedSlots}/${declaredSlots.length} control slots across snapshot frames`);
  }

  return {
    passed: anyReadyFramePassed && errors.length === 0,
    frameReports,
    matchedSlots: bestMatchedSlots,
    totalDeclaredSlots: declaredSlots.length,
    telemetryReady: frameReports.some((r) => r.telemetryReady),
    warnings,
    errors,
  };
}

// ---------------------------------------------------------------------------
// 6. ECDSA BrandPack Envelope Signer
// ---------------------------------------------------------------------------

export function signBrandPackEnvelope(rulesObjectOrBuffer, privateKeyPem) {
  const payloadBuf = Buffer.isBuffer(rulesObjectOrBuffer)
    ? rulesObjectOrBuffer
    : Buffer.from(`${JSON.stringify(rulesObjectOrBuffer, null, 2)}\n`, 'utf8');
  const privKey = crypto.createPrivateKey(privateKeyPem);
  const pubDer = crypto.createPublicKey(privKey).export({ type: 'spki', format: 'der' });
  const kid = crypto.createHash('sha256').update(pubDer).digest('hex').slice(0, 16);
  const sig = crypto.sign('sha256', payloadBuf, privKey);
  return {
    kid,
    payload: payloadBuf.toString('base64'),
    signature: sig.toString('base64'),
  };
}

// ---------------------------------------------------------------------------
// 7. CLI Entrypoint
// ---------------------------------------------------------------------------

function parseCliArgs(argv) {
  const opts = {
    schema: 3,
    version: 1,
    vehicleType: 'car',
    carAudioKeywords: [],
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--snapshot') opts.snapshotPath = argv[++i];
    else if (arg === '--apk-dir') opts.apkDir = argv[++i];
    else if (arg === '--id') opts.id = argv[++i];
    else if (arg === '--name') opts.name = argv[++i];
    else if (arg === '--version') opts.version = Number(argv[++i]);
    else if (arg === '--schema') opts.schema = Number(argv[++i]);
    else if (arg === '--vehicle-type') opts.vehicleType = argv[++i];
    else if (arg === '--icon') opts.iconPath = argv[++i];
    else if (arg === '--dark-icon') opts.darkIconPath = argv[++i];
    else if (arg === '--min-phone-version') opts.minPhoneVersionCode = Number(argv[++i]);
    else if (arg === '--car-audio-keyword') opts.carAudioKeywords.push(argv[++i]);
    else if (arg === '--sign-key') opts.signKeyPath = argv[++i];
    else if (arg === '--out') opts.outPath = argv[++i];
    else if (arg === '--out-pack') opts.outPackPath = argv[++i];
    else if (arg === '--report') opts.reportPath = argv[++i];
    else if (arg === '--help' || arg === '-h') opts.help = true;
    else throw new Error(`Unknown CLI option: ${arg}`);
  }
  return opts;
}

export function runCli(argv = process.argv.slice(2)) {
  const opts = parseCliArgs(argv);
  if (opts.help || !opts.snapshotPath) {
    process.stdout.write(
      'Usage: node scripts/brandpack-builder.mjs --snapshot <file.pccsnap.json> [--apk-dir <dir>] [--id BRAND] [--name 名称] [--vehicle-type car|two_wheel] [--icon icon.webp] [--schema 3] [--sign-key key.pem] [--out brand.json] [--out-pack brand-v1.brandpack] [--report report.json]\n',
    );
    return opts.help ? 0 : 1;
  }
  const snapshot = JSON.parse(fs.readFileSync(opts.snapshotPath, 'utf8'));
  const apkScan = opts.apkDir ? scanUnpackedApkDir(opts.apkDir, { provider: snapshot.target?.provider }) : null;
  const iconBuffer = opts.iconPath ? fs.readFileSync(opts.iconPath) : null;
  const darkIconBuffer = opts.darkIconPath ? fs.readFileSync(opts.darkIconPath) : null;

  const { rules, report } = buildBrandPackFromInputs({
    snapshot,
    apkScan,
    id: opts.id,
    name: opts.name,
    version: opts.version,
    schema: opts.schema,
    vehicleType: opts.vehicleType,
    iconBuffer,
    darkIconBuffer,
    minPhoneVersionCode: opts.minPhoneVersionCode ?? null,
    carAudioKeywords: opts.carAudioKeywords,
  });

  const formattedRules = `${JSON.stringify(rules, null, 2)}\n`;
  if (opts.outPath) {
    fs.mkdirSync(path.dirname(path.resolve(opts.outPath)), { recursive: true });
    fs.writeFileSync(opts.outPath, formattedRules, 'utf8');
  } else {
    process.stdout.write(formattedRules);
  }

  if (opts.reportPath) {
    fs.mkdirSync(path.dirname(path.resolve(opts.reportPath)), { recursive: true });
    fs.writeFileSync(opts.reportPath, `${JSON.stringify(report, null, 2)}\n`, 'utf8');
  }

  if (opts.signKeyPath) {
    const pem = fs.readFileSync(opts.signKeyPath, 'utf8');
    const envelope = signBrandPackEnvelope(Buffer.from(formattedRules, 'utf8'), pem);
    const packOut =
      opts.outPackPath ||
      (opts.outPath
        ? opts.outPath.replace(/\.json$/i, '') + `-v${rules.version}.brandpack`
        : `${rules.id.toLowerCase()}-v${rules.version}.brandpack`);
    fs.mkdirSync(path.dirname(path.resolve(packOut)), { recursive: true });
    fs.writeFileSync(packOut, `${JSON.stringify(envelope)}\n`, 'ascii');
  }

  return report.simulation.passed ? 0 : 2;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const code = runCli();
    process.exitCode = code;
  } catch (err) {
    process.stderr.write(`brandpack-builder error: ${err.message}\n`);
    process.exitCode = 1;
  }
}
