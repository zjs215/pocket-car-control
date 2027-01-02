import assert from 'node:assert/strict';
import {
  createHash,
  createPrivateKey,
  createPublicKey,
  sign as cryptoSign,
  verify as cryptoVerify,
} from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const MAX_MANIFEST_BYTES = 64 * 1024;
const MAX_NOTICES = 32;
const MAX_NOTICE_DURATION_MS = 90 * 24 * 60 * 60 * 1000;
const NOTICE_ID_RE = /^[a-z0-9][a-z0-9._-]{2,63}$/;
const BRAND_ID_RE = /^[a-z0-9][a-z0-9_-]{0,23}$/;
const ALLOWED_LEVELS = new Set(['P0', 'P1', 'P2']);
const ALLOWED_STATUSES = new Set(['active', 'revoked']);
const ALLOWED_WEAR_PLATFORMS = new Set([
  'wear_os',
  'vela',
  'vivo',
  'zepp',
  'huawei_lite',
  'huawei_stage',
]);
const ALLOWED_APP_ROUTES = new Set([
  'pocket://brand-center',
  'pocket://settings',
  'pocket://updates',
  'pocket://feedback',
  'pocket://keepalive',
  'pocket://notices',
]);
const ALLOWED_HTTPS_HOSTS = new Set([
  'otrong.com',
  'car.otrong.com',
  'pan.quark.cn',
]);
const SINGLE_LINE_CONTROL_RE = /[\u0000-\u001F\u007F\uFFFD]/;
const MULTI_LINE_CONTROL_RE = /[\u0000-\u0009\u000B-\u001F\u007F\uFFFD]/;

export function isAllowedNoticeActionUrl(rawUrl) {
  if (typeof rawUrl !== 'string' || rawUrl.length === 0) return true;
  if (rawUrl.length > 256 || SINGLE_LINE_CONTROL_RE.test(rawUrl)) return false;
  if (ALLOWED_APP_ROUTES.has(rawUrl)) return true;
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return false;
  }
  if (parsed.protocol !== 'https:') return false;
  if (parsed.username || parsed.password || parsed.port) return false;
  if (!ALLOWED_HTTPS_HOSTS.has(parsed.hostname)) return false;
  if (
    parsed.hostname === 'pan.quark.cn' &&
    !parsed.pathname.startsWith('/s/')
  ) {
    return false;
  }
  return true;
}

export function validateSourceManifest(manifest) {
  assert(
    manifest && typeof manifest === 'object' && !Array.isArray(manifest),
    'Notice source manifest must be a JSON object'
  );
  assert.equal(manifest.schema, 1, 'schema must be 1');
  assert.equal(
    manifest.type,
    'notice-manifest-v1',
    'type must be "notice-manifest-v1"'
  );
  assert(
    Number.isInteger(manifest.seq) && manifest.seq >= 1,
    'Signed notice manifest seq must be an integer >= 1'
  );
  assert(
    typeof manifest.generatedAt === 'string' &&
      !Number.isNaN(Date.parse(manifest.generatedAt)),
    'generatedAt must be a valid ISO timestamp'
  );
  assert(
    Array.isArray(manifest.notices) && manifest.notices.length <= MAX_NOTICES,
    `notices must be an array of 0..${MAX_NOTICES} entries`
  );

  const seenIds = new Set();
  for (const item of manifest.notices) {
    assert(
      typeof item.id === 'string' && NOTICE_ID_RE.test(item.id),
      `Invalid notice id: ${item.id}`
    );
    assert(!seenIds.has(item.id), `Duplicate notice id: ${item.id}`);
    seenIds.add(item.id);
    assert(
      Number.isInteger(item.rev) && item.rev >= 1 && item.rev <= 1_000_000,
      `${item.id}: invalid rev`
    );
    assert(ALLOWED_LEVELS.has(item.level), `${item.id}: invalid level`);
    assert(
      ALLOWED_STATUSES.has(item.status ?? 'active'),
      `${item.id}: invalid status`
    );
    for (const [field, maxLen, re] of [
      ['title', 60, SINGLE_LINE_CONTROL_RE],
      ['summary', 160, SINGLE_LINE_CONTROL_RE],
      ['body', 1200, MULTI_LINE_CONTROL_RE],
    ]) {
      assert(
        typeof item[field] === 'string' &&
          item[field].trim().length > 0 &&
          item[field].length <= maxLen &&
          !re.test(item[field]),
        `${item.id}: invalid ${field}`
      );
    }
    const sMs = Date.parse(item.startsAt);
    const eMs = Date.parse(item.expiresAt);
    assert(
      !Number.isNaN(sMs) &&
        !Number.isNaN(eMs) &&
        eMs > sMs &&
        eMs - sMs <= MAX_NOTICE_DURATION_MS,
      `${item.id}: invalid startsAt/expiresAt duration`
    );
    if (item.brands !== undefined) {
      assert(Array.isArray(item.brands) && item.brands.length <= 32);
      for (const b of item.brands) assert(BRAND_ID_RE.test(b));
    }
    if (item.wearPlatforms !== undefined) {
      assert(
        Array.isArray(item.wearPlatforms) && item.wearPlatforms.length <= 8
      );
      for (const wp of item.wearPlatforms)
        assert(ALLOWED_WEAR_PLATFORMS.has(wp));
    }
    if (item.actionUrl !== undefined && item.actionUrl !== '') {
      assert(
        isAllowedNoticeActionUrl(item.actionUrl),
        `${item.id}: actionUrl not in whitelist`
      );
    }
  }
}

export function signNoticeManifest(sourceObj, privateKeyPem) {
  validateSourceManifest(sourceObj);
  const privKey = createPrivateKey(privateKeyPem);
  const pubKey = createPublicKey(privKey);
  const spkiDer = pubKey.export({ format: 'der', type: 'spki' });
  const kid = createHash('sha256').update(spkiDer).digest('hex').slice(0, 16);

  const payloadBytes = Buffer.from(JSON.stringify(sourceObj), 'utf8');
  const sigBytes = cryptoSign('sha256', payloadBytes, privKey);
  assert(
    cryptoVerify('sha256', payloadBytes, pubKey, sigBytes),
    'Self-verification of ECDSA signature failed'
  );

  const envelopeStr =
    JSON.stringify(
      {
        kid,
        payload: payloadBytes.toString('base64'),
        signature: sigBytes.toString('base64'),
      },
      null,
      2
    ) + '\n';
  assert(
    Buffer.byteLength(envelopeStr, 'utf8') <= MAX_MANIFEST_BYTES,
    'Signed notice envelope exceeds 64 KiB limit'
  );
  return { kid, envelopeStr };
}

function runCli() {
  const args = process.argv.slice(2);
  let inputPath = '';
  let outputPath = '';
  let keyFilePath = '';
  for (let i = 0; i < args.length; i += 1) {
    if (args[i] === '--input') inputPath = args[++i] ?? '';
    else if (args[i] === '--output') outputPath = args[++i] ?? '';
    else if (args[i] === '--key-file') keyFilePath = args[++i] ?? '';
    else throw new Error(`Unknown argument: ${args[i]}`);
  }
  assert(
    inputPath && outputPath && keyFilePath,
    'Usage: node scripts/sign-notices.mjs --input <notices.source.json> --output <active.json> --key-file <key.pem>'
  );

  const sourceObj = JSON.parse(readFileSync(inputPath, 'utf8'));
  const keyPem = readFileSync(keyFilePath, 'utf8');
  const { kid, envelopeStr } = signNoticeManifest(sourceObj, keyPem);
  mkdirSync(path.dirname(path.resolve(outputPath)), { recursive: true });
  writeFileSync(outputPath, envelopeStr, 'utf8');
  console.log(
    `Signed official notice manifest seq=${sourceObj.seq} (${sourceObj.notices.length} notice(s), kid=${kid}) -> ${outputPath}`
  );
}

const isMain =
  process.argv[1] &&
  path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  runCli();
}
