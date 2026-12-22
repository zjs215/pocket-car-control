import zlib from 'node:zlib';

export const ICON_SIZE = 48;
export const NEAR_MATCH_MAX_AVG = 6.0;
export const NEAR_MATCH_MIN_GAP = 5.0;
export const ALPHA_MATCH_MAX_AVG = 6.0;
export const ALPHA_MATCH_MIN_GAP = 5.0;
export const ALPHA_SAME_SILHOUETTE_MAX = 1.0;

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

/**
 * Pure-Node 8-bit PNG decoder (supports color types 0, 2, 3, 4, 6 and filters 0..4).
 * Returns { width, height, rgba: Uint8Array (width * height * 4), pixelsArgb: Int32Array }.
 */
export function decodePng(input) {
  const buf = Buffer.isBuffer(input) ? input : Buffer.from(input, 'base64');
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

  while (offset + 8 <= buf.length) {
    const length = buf.readUInt32BE(offset);
    const type = buf.toString('ascii', offset + 4, offset + 8);
    const dataStart = offset + 8;
    const dataEnd = dataStart + length;
    if (dataEnd + 4 > buf.length) {
      throw new Error(`Truncated PNG chunk: ${type}`);
    }
    const chunk = buf.subarray(dataStart, dataEnd);

    if (type === 'IHDR') {
      width = chunk.readUInt32BE(0);
      height = chunk.readUInt32BE(4);
      bitDepth = chunk[8];
      colorType = chunk[9];
      interlace = chunk[12];
      if (bitDepth !== 8) {
        throw new Error(`Unsupported PNG bit depth ${bitDepth} (expected 8-bit)`);
      }
      if (interlace !== 0) {
        throw new Error('Interlaced PNG is not supported');
      }
    } else if (type === 'PLTE') {
      palette = chunk;
    } else if (type === 'tRNS') {
      trns = chunk;
    } else if (type === 'IDAT') {
      idatChunks.push(chunk);
    } else if (type === 'IEND') {
      break;
    }
    offset = dataEnd + 4;
  }

  if (width <= 0 || height <= 0 || idatChunks.length === 0) {
    throw new Error('Incomplete PNG header or missing IDAT payload');
  }

  const channels = channelsForColorType(colorType);
  const bpp = channels; // 8-bit per channel
  const stride = width * bpp;
  const raw = zlib.inflateSync(Buffer.concat(idatChunks));
  const expectedLen = height * (1 + stride);
  if (raw.length < expectedLen) {
    throw new Error(`Inflated PNG data too short (${raw.length} < ${expectedLen})`);
  }

  const recon = new Uint8Array(height * stride);
  for (let y = 0; y < height; y++) {
    const filter = raw[y * (1 + stride)];
    const srcRow = y * (1 + stride) + 1;
    const dstRow = y * stride;
    const prevRow = (y - 1) * stride;

    for (let x = 0; x < stride; x++) {
      const byte = raw[srcRow + x];
      const left = x >= bpp ? recon[dstRow + x - bpp] : 0;
      const up = y > 0 ? recon[prevRow + x] : 0;
      const upLeft = y > 0 && x >= bpp ? recon[prevRow + x - bpp] : 0;

      let val = 0;
      switch (filter) {
        case 0:
          val = byte;
          break;
        case 1:
          val = (byte + left) & 0xff;
          break;
        case 2:
          val = (byte + up) & 0xff;
          break;
        case 3:
          val = (byte + ((left + up) >> 1)) & 0xff;
          break;
        case 4:
          val = (byte + paethPredictor(left, up, upLeft)) & 0xff;
          break;
        default:
          throw new Error(`Unsupported PNG scanline filter: ${filter}`);
      }
      recon[dstRow + x] = val;
    }
  }

  const rgba = new Uint8Array(width * height * 4);
  const pixelsArgb = new Int32Array(width * height);

  for (let i = 0; i < width * height; i++) {
    let r = 0;
    let g = 0;
    let b = 0;
    let a = 255;

    if (colorType === 6) {
      r = recon[i * 4];
      g = recon[i * 4 + 1];
      b = recon[i * 4 + 2];
      a = recon[i * 4 + 3];
    } else if (colorType === 2) {
      r = recon[i * 3];
      g = recon[i * 3 + 1];
      b = recon[i * 3 + 2];
      if (trns && trns.length >= 6) {
        if (r === trns[1] && g === trns[3] && b === trns[5]) a = 0;
      }
    } else if (colorType === 4) {
      r = g = b = recon[i * 2];
      a = recon[i * 2 + 1];
    } else if (colorType === 0) {
      r = g = b = recon[i];
      if (trns && trns.length >= 2 && r === trns[1]) a = 0;
    } else if (colorType === 3) {
      if (!palette) throw new Error('Indexed PNG missing PLTE chunk');
      const idx = recon[i];
      if (idx * 3 + 2 >= palette.length) throw new Error(`Palette index out of range: ${idx}`);
      r = palette[idx * 3];
      g = palette[idx * 3 + 1];
      b = palette[idx * 3 + 2];
      if (trns && idx < trns.length) a = trns[idx];
    }

    rgba[i * 4] = r;
    rgba[i * 4 + 1] = g;
    rgba[i * 4 + 2] = b;
    rgba[i * 4 + 3] = a;
    pixelsArgb[i] = ((a & 0xff) << 24) | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff);
  }

  return { width, height, rgba, pixelsArgb };
}

/**
 * Decodes a PNG and normalizes it to 48x48 ARGB_8888 Int32Array via area-box resampling when needed.
 */
export function decodeToPixels48(input) {
  const decoded = decodePng(input);
  if (decoded.width === ICON_SIZE && decoded.height === ICON_SIZE) {
    return decoded.pixelsArgb;
  }
  return resampleRgbaTo48(decoded.rgba, decoded.width, decoded.height);
}

export function resampleRgbaTo48(rgba, srcW, srcH) {
  const out = new Int32Array(ICON_SIZE * ICON_SIZE);
  for (let ty = 0; ty < ICON_SIZE; ty++) {
    const y0 = Math.floor((ty * srcH) / ICON_SIZE);
    const y1 = Math.max(y0 + 1, Math.floor(((ty + 1) * srcH) / ICON_SIZE));
    for (let tx = 0; tx < ICON_SIZE; tx++) {
      const x0 = Math.floor((tx * srcW) / ICON_SIZE);
      const x1 = Math.max(x0 + 1, Math.floor(((tx + 1) * srcW) / ICON_SIZE));
      let sumA = 0;
      let sumPr = 0;
      let sumPg = 0;
      let sumPb = 0;
      let count = 0;
      for (let sy = y0; sy < y1 && sy < srcH; sy++) {
        for (let sx = x0; sx < x1 && sx < srcW; sx++) {
          const idx = (sy * srcW + sx) * 4;
          const a = rgba[idx + 3];
          sumA += a;
          sumPr += rgba[idx] * a;
          sumPg += rgba[idx + 1] * a;
          sumPb += rgba[idx + 2] * a;
          count++;
        }
      }
      const avgA = count > 0 ? Math.round(sumA / count) : 0;
      let r = 0;
      let g = 0;
      let b = 0;
      if (sumA > 0) {
        r = Math.min(255, Math.round(sumPr / sumA));
        g = Math.min(255, Math.round(sumPg / sumA));
        b = Math.min(255, Math.round(sumPb / sumA));
      }
      out[ty * ICON_SIZE + tx] = ((avgA & 0xff) << 24) | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff);
    }
  }
  return out;
}

/**
 * Encodes an ARGB_8888 Int32Array of size width*height into a valid 8-bit RGBA PNG Buffer.
 */
export function encodePngArgb(pixelsArgb, width = ICON_SIZE, height = ICON_SIZE) {
  if (!pixelsArgb || pixelsArgb.length !== width * height) {
    throw new Error(`Expected ${width * height} pixels, got ${pixelsArgb ? pixelsArgb.length : 0}`);
  }
  const stride = width * 4;
  const raw = Buffer.alloc(height * (1 + stride));
  for (let y = 0; y < height; y++) {
    const rowStart = y * (1 + stride);
    raw[rowStart] = 0; // Filter 0 (None)
    for (let x = 0; x < width; x++) {
      const p = pixelsArgb[y * width + x];
      const dst = rowStart + 1 + x * 4;
      raw[dst] = (p >>> 16) & 0xff;
      raw[dst + 1] = (p >>> 8) & 0xff;
      raw[dst + 2] = p & 0xff;
      raw[dst + 3] = (p >>> 24) & 0xff;
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // 8-bit
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const idat = zlib.deflateSync(raw, { level: 9 });
  return Buffer.concat([
    PNG_SIGNATURE,
    makePngChunk('IHDR', ihdr),
    makePngChunk('IDAT', idat),
    makePngChunk('IEND', Buffer.alloc(0)),
  ]);
}

/**
 * Exact bit-for-bit replica of Android WidgetIcons.nearMatch premultiplied-alpha L1 distance:
 * average per-channel L1 cost across 48*48*4 channels (0..255 scale).
 */
export function premultipliedL1Average(sample48, ref48) {
  if (!sample48 || !ref48 || sample48.length !== 2304 || ref48.length !== 2304) {
    throw new Error('premultipliedL1Average requires two 48x48 pixel buffers');
  }
  let cost = 0;
  for (let i = 0; i < 2304; i++) {
    const a = sample48[i];
    const b = ref48[i];
    const aa = (a >>> 24) & 0xff;
    const ba = (b >>> 24) & 0xff;
    const ar = Math.floor((((a >>> 16) & 0xff) * aa + 127) / 255);
    const ag = Math.floor((((a >>> 8) & 0xff) * aa + 127) / 255);
    const ab = Math.floor(((a & 0xff) * aa + 127) / 255);
    const br = Math.floor((((b >>> 16) & 0xff) * ba + 127) / 255);
    const bg = Math.floor((((b >>> 8) & 0xff) * ba + 127) / 255);
    const bb = Math.floor(((b & 0xff) * ba + 127) / 255);
    cost += Math.abs(aa - ba) + Math.abs(ar - br) + Math.abs(ag - bg) + Math.abs(ab - bb);
  }
  return cost / (2304 * 4.0);
}

/**
 * Exact bit-for-bit replica of Android WidgetIcons.alphaMatchForPixels silhouette L1 distance:
 * returns average alpha L1 difference (0..255), or Infinity if either icon is solid/empty.
 */
export function alphaSilhouetteAverage(sample48, ref48) {
  if (!sample48 || !ref48 || sample48.length !== 2304 || ref48.length !== 2304) {
    throw new Error('alphaSilhouetteAverage requires two 48x48 pixel buffers');
  }
  if (!hasUsableAlphaSilhouette(sample48) || !hasUsableAlphaSilhouette(ref48)) {
    return Number.POSITIVE_INFINITY;
  }
  let cost = 0;
  for (let i = 0; i < 2304; i++) {
    const aa = (sample48[i] >>> 24) & 0xff;
    const ba = (ref48[i] >>> 24) & 0xff;
    cost += Math.abs(aa - ba);
  }
  return cost / 2304.0;
}

/**
 * Exact bit-for-bit replica of Android WidgetIcons.localizedStrokeSeparated:
 * checks whether two reference icons differ sharply on a localized stroke region (>= 6 pixels at 48x48)
 * so opposite-direction icons sharing a common body disambiguate cleanly.
 */
export function hasLocalizedStrokeSeparation(refA48, refB48) {
  if (!refA48 || !refB48 || refA48.length !== 2304 || refB48.length !== 2304) return false;
  let diffPixels = 0;
  let diffSeparationSum = 0;
  for (let i = 0; i < 2304; i++) {
    const aa = (refA48[i] >>> 24) & 0xff;
    const ba = (refB48[i] >>> 24) & 0xff;
    const delta = Math.abs(aa - ba);
    if (delta < 64) continue;
    diffPixels++;
    diffSeparationSum += delta;
  }
  const minDiffPixels = Math.max(6, Math.floor(2304 / 384));
  return diffPixels >= minDiffPixels && diffSeparationSum >= diffPixels * 144;
}

export function hasLocalizedPremultipliedStrokeSeparation(refA48, refB48) {
  if (!refA48 || !refB48 || refA48.length !== 2304 || refB48.length !== 2304) return false;
  let diffPixels = 0;
  let diffSeparationSum = 0;
  for (let i = 0; i < 2304; i++) {
    const a = refA48[i];
    const b = refB48[i];
    const aa = (a >>> 24) & 0xff;
    const ba = (b >>> 24) & 0xff;
    const ar = Math.floor((((a >>> 16) & 0xff) * aa + 127) / 255);
    const ag = Math.floor((((a >>> 8) & 0xff) * aa + 127) / 255);
    const ab = Math.floor(((a & 0xff) * aa + 127) / 255);
    const br = Math.floor((((b >>> 16) & 0xff) * ba + 127) / 255);
    const bg = Math.floor((((b >>> 8) & 0xff) * ba + 127) / 255);
    const bb = Math.floor(((b & 0xff) * ba + 127) / 255);
    const delta = Math.max(Math.abs(aa - ba), Math.abs(ar - br), Math.abs(ag - bg), Math.abs(ab - bb));
    if (delta < 64) continue;
    diffPixels++;
    diffSeparationSum += delta;
  }
  const minDiffPixels = Math.max(6, Math.floor(2304 / 384));
  return diffPixels >= minDiffPixels && diffSeparationSum >= diffPixels * 92;
}

export function hasUsableAlphaSilhouette(pixels48) {
  let alphaSum = 0;
  for (let i = 0; i < 2304; i++) {
    alphaSum += (pixels48[i] >>> 24) & 0xff;
  }
  return alphaSum >= 2304 * 3 && alphaSum <= 2304 * 248;
}

/**
 * Exact bit-for-bit replica of SnapshotRedactor.computeIconDigest16(int[] pixels48):
 * returns "<64-hex 16x16 alpha silhouette>:<16-hex 9x8 premultiplied luma dHash>".
 */
export function computeIconDigest16(pixels48) {
  if (!pixels48 || pixels48.length !== 2304) return '';
  const alphaBytes = Buffer.alloc(32, 0);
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
        alphaBytes[bitIndex >>> 3] |= 1 << (7 - (bitIndex & 7));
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
          const p = pixels48[y * 48 + x];
          const a = (p >>> 24) & 0xff;
          const r = Math.floor((((p >>> 16) & 0xff) * a + 127) / 255);
          const g = Math.floor((((p >>> 8) & 0xff) * a + 127) / 255);
          const b = Math.floor(((p & 0xff) * a + 127) / 255);
          sum += (r * 77 + g * 150 + b * 29) >> 8;
          samples++;
        }
      }
      lumaGrid[gy * 9 + gx] = samples === 0 ? 0 : Math.floor(sum / samples);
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

  return `${alphaBytes.toString('hex')}:${dHash.toString(16).padStart(16, '0')}`;
}

function channelsForColorType(colorType) {
  switch (colorType) {
    case 0: return 1;
    case 2: return 3;
    case 3: return 1;
    case 4: return 2;
    case 6: return 4;
    default: throw new Error(`Unsupported PNG color type: ${colorType}`);
  }
}

function paethPredictor(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

function makePngChunk(type, data) {
  const typeBuf = Buffer.from(type, 'ascii');
  const lenBuf = Buffer.alloc(4);
  lenBuf.writeUInt32BE(data.length, 0);
  const crcInput = Buffer.concat([typeBuf, data]);
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(crcInput) >>> 0, 0);
  return Buffer.concat([lenBuf, crcInput, crcBuf]);
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    }
    table[n] = c >>> 0;
  }
  return table;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}
