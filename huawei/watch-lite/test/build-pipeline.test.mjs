import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

import {
  executePipeline,
  parseCliOptions,
  resolveSigningMaterials,
  scrubSecrets
} from '../../../scripts/build-huawei-watch.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..', '..', '..')
const projectDir = path.join(repoRoot, 'huawei', 'watch-lite')

function createCrossPlatformNodeStub(sandbox, baseName, jsSource) {
  const mjsPath = path.join(sandbox, `${baseName}.mjs`)
  fs.writeFileSync(mjsPath, `#!/usr/bin/env node\n${jsSource}`, { mode: 0o755 })
  if (process.platform === 'win32') {
    const cmdPath = path.join(sandbox, `${baseName}.cmd`)
    fs.writeFileSync(cmdPath, `@echo off\r\n"${process.execPath}" "${mjsPath}" %*\r\n`, 'utf8')
    return cmdPath
  }
  return mjsPath
}

test('parseCliOptions aligns 1:1 with scripts/build-huawei-watch.ps1 flags and rejects invalid modes', () => {
  const winOpts = parseCliOptions(['--mode', 'debug'], {}, 'win32')
  assert.equal(winOpts.mode, 'debug')
  assert.equal(winOpts.signingDir, 'D:\\zzz\\huawei-watch-signing')
  assert.equal(winOpts.validateOnly, false)
  assert.equal(winOpts.skipSign, false)

  const linuxOpts = parseCliOptions(
    ['--mode', 'release', '--signing-dir', '/tmp/hw-sign', '--output-dir', 'artifacts/huawei', '--skip-sign'],
    {},
    'linux'
  )
  assert.equal(linuxOpts.mode, 'release')
  assert.equal(linuxOpts.signingDir, '/tmp/hw-sign')
  assert.equal(linuxOpts.skipSign, true)
  assert.equal(linuxOpts.outputDir, path.join(repoRoot, 'artifacts', 'huawei'))

  assert.throws(() => parseCliOptions(['--mode', 'staging']), /Invalid --mode/)
})

test('resolveSigningMaterials enforces zero-default secrets and scrubSecrets redacts sensitive substrings', () => {
  const tmpSignDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-sign-unit-'))
  try {
    fs.writeFileSync(path.join(tmpSignDir, 'watch.p12'), Buffer.from('mock-store-bytes'))
    fs.writeFileSync(path.join(tmpSignDir, 'watch.cer'), Buffer.from('mock-cert-bytes'))
    fs.writeFileSync(path.join(tmpSignDir, 'watch.p7b'), Buffer.from('mock-profile-bytes'))

    assert.throws(
      () => resolveSigningMaterials(tmpSignDir, {}),
      /Missing required signing environment variables: HUAWEI_WATCH_KEYSTORE_PASSWORD, HUAWEI_WATCH_KEY_ALIAS, HUAWEI_WATCH_KEY_PASSWORD/
    )

    const mockStoreInput = 'SYNTHETIC_UNIT_STORE_INPUT'
    const mockAliasInput = 'SYNTHETIC_UNIT_ALIAS_INPUT'
    const mockKeyInput = 'SYNTHETIC_UNIT_KEY_INPUT'

    const mat = resolveSigningMaterials(tmpSignDir, {
      HUAWEI_WATCH_KEYSTORE_PASSWORD: mockStoreInput,
      HUAWEI_WATCH_KEY_ALIAS: mockAliasInput,
      HUAWEI_WATCH_KEY_PASSWORD: mockKeyInput
    })
    assert.ok(mat.keystoreFile.endsWith('watch.p12'))
    assert.ok(mat.appCertFile.endsWith('watch.cer'))
    assert.ok(mat.profileFile.endsWith('watch.p7b'))

    const scrubbed = scrubSecrets(
      `sign failed for alias=${mockAliasInput} store=${mockStoreInput} key=${mockKeyInput}`,
      [mockStoreInput, mockAliasInput, mockKeyInput]
    )
    assert.equal(scrubbed.includes(mockStoreInput), false)
    assert.equal(scrubbed.includes(mockAliasInput), false)
    assert.equal(scrubbed.includes(mockKeyInput), false)
    assert.match(scrubbed, /\*\*\*/)
  } finally {
    fs.rmSync(tmpSignDir, { recursive: true, force: true })
  }
})

test('executePipeline drives hvigorw assembleHap + hap-sign-tool localSign + verify-app and cleans unsigned HAP', () => {
  const sandbox = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-pipeline-'))
  const hapOutDir = path.join(projectDir, 'entry/build/default/outputs/default')
  const hadExistingBuildDir = fs.existsSync(path.join(projectDir, 'entry/build'))
  try {
    const signDir = path.join(sandbox, 'signing')
    const artifactsDir = path.join(sandbox, 'out')
    const logFile = path.join(sandbox, 'invocations.json')
    fs.mkdirSync(signDir, { recursive: true })
    fs.writeFileSync(path.join(signDir, 'watch.p12'), Buffer.from('mock-p12'))
    fs.writeFileSync(path.join(signDir, 'watch.cer'), Buffer.from('mock-cer'))
    fs.writeFileSync(path.join(signDir, 'watch.p7b'), Buffer.from('mock-p7b'))
    fs.writeFileSync(logFile, '[]', 'utf8')

    const fakeJar = path.join(sandbox, 'hap-sign-tool.jar')
    fs.writeFileSync(fakeJar, Buffer.from('mock-jar'))

    const fakeHvigor = createCrossPlatformNodeStub(
      sandbox,
      'mock-hvigorw',
      `import fs from 'node:fs';
import path from 'node:path';
const args = process.argv.slice(2);
const logPath = ${JSON.stringify(logFile)};
const logs = JSON.parse(fs.readFileSync(logPath, 'utf8'));
logs.push({ tool: 'hvigorw', args });
fs.writeFileSync(logPath, JSON.stringify(logs), 'utf8');
if (args.includes('assembleHap')) {
  const dir = path.join(process.cwd(), 'entry/build/default/outputs/default');
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'entry-default-unsigned.hap'), Buffer.from('PK\\x03\\x04mock-unsigned-hap'));
}
process.exit(0);
`
    )

    const fakeJava = createCrossPlatformNodeStub(
      sandbox,
      'mock-java',
      `import fs from 'node:fs';
const args = process.argv.slice(2);
const logPath = ${JSON.stringify(logFile)};
const logs = JSON.parse(fs.readFileSync(logPath, 'utf8'));
const cmd = args[2];
logs.push({ tool: 'java', cmd, hasLocalSign: args.includes('localSign'), signAlg: args[args.indexOf('-signAlg') + 1] });
fs.writeFileSync(logPath, JSON.stringify(logs), 'utf8');
if (cmd === 'sign-app') {
  if (args[args.indexOf('-compatibleVersion') + 1] !== '10') process.exit(2);
  const outFile = args[args.indexOf('-outFile') + 1];
  fs.writeFileSync(outFile, Buffer.from('PK\\x03\\x04mock-signed-hap'));
} else if (cmd === 'verify-app') {
  if (!args.includes('-outCertChain')) process.exit(2);
  const outCert = args[args.indexOf('-outCertChain') + 1];
  const outProf = args[args.indexOf('-outProfile') + 1];
  fs.writeFileSync(outCert, 'mock-certchain');
  fs.writeFileSync(outProf, '{"mock":"profile"}');
}
process.exit(0);
`
    )

    executePipeline(
      ['--mode', 'release', '--signing-dir', signDir, '--output-dir', artifactsDir],
      {
        ...process.env,
        HUAWEI_WATCH_SKIP_UNIT_TESTS: '1',
        HVIGORW_BIN: fakeHvigor,
        OHPM_BIN: path.join(sandbox, 'nonexistent-ohpm'),
        HAP_SIGN_TOOL_JAR: fakeJar,
        JAVA_BIN: fakeJava,
        HUAWEI_WATCH_KEYSTORE_PASSWORD: 'SYNTHETIC_UNIT_STORE_INPUT',
        HUAWEI_WATCH_KEY_ALIAS: 'SYNTHETIC_UNIT_ALIAS_INPUT',
        HUAWEI_WATCH_KEY_PASSWORD: 'SYNTHETIC_UNIT_KEY_INPUT'
      }
    )

    const { app } = JSON.parse(fs.readFileSync(path.join(projectDir, 'entry/src/main/config.json'), 'utf8'))
    const name = `wrist-car-control-huawei-lite-${app.version.name}`
    const signedOut = path.join(artifactsDir, `${name}.hap`)
    const unsignedOut = path.join(artifactsDir, `${name}-unsigned.hap`)
    const sumsOut = path.join(artifactsDir, 'SHA256SUMS.txt')
    assert.equal(fs.existsSync(signedOut), true)
    assert.equal(fs.existsSync(unsignedOut), false)
    assert.equal(fs.existsSync(sumsOut), true)
    const digest = createHash('sha256').update(fs.readFileSync(signedOut)).digest('hex')
    assert.equal(fs.readFileSync(sumsOut, 'utf8'), `${digest}  ${name}.hap\n`)

    const invocations = JSON.parse(fs.readFileSync(logFile, 'utf8'))
    const assembleCall = invocations.find((i) => i.tool === 'hvigorw' && i.args.includes('assembleHap'))
    assert.ok(assembleCall)
    assert.ok(assembleCall.args.includes('buildMode=release'))
    const signCall = invocations.find((i) => i.tool === 'java' && i.cmd === 'sign-app')
    assert.ok(signCall && signCall.hasLocalSign)
    assert.equal(signCall.signAlg, 'SHA256withECDSA')
    const verifyCall = invocations.find((i) => i.tool === 'java' && i.cmd === 'verify-app')
    assert.ok(verifyCall)
  } finally {
    if (!hadExistingBuildDir) {
      fs.rmSync(path.join(projectDir, 'entry/build'), { recursive: true, force: true })
    } else if (fs.existsSync(hapOutDir)) {
      fs.rmSync(hapOutDir, { recursive: true, force: true })
    }
    fs.rmSync(sandbox, { recursive: true, force: true })
  }
})

test('workflow_dispatch build-huawei-watch.yml and PowerShell wrapper stay strictly aligned and secret-safe', () => {
  const wfPath = path.join(repoRoot, '.github/workflows/build-huawei-watch.yml')
  const psPath = path.join(repoRoot, 'scripts/build-huawei-watch.ps1')
  const validate = fs.readFileSync(wfPath, 'utf8')
  const dispatch = fs.readFileSync(path.join(repoRoot, '.github/workflows/build.yml'), 'utf8')
  assert.doesNotMatch(validate, /secrets\.|id-token: write|environment: huawei-gt-test/)
  assert.match(dispatch, /uses: \.\/\.github\/workflows\/build-huawei-watch\.yml/)
  const start = dispatch.indexOf('\n  gt-package:')
  const end = dispatch.indexOf('\n  build:', start)
  assert.ok(start > 0 && end > start)
  const wf = validate + dispatch.slice(start, end)
  assert.match(wf, /needs: gt/)
  assert.match(wf, /inputs\.huawei_test == 'unsigned' \|\| inputs\.huawei_test == 'signed'/)
  assert.match(wf, /access_token_scopes: https:\/\/www\.googleapis\.com\/auth\/drive\.readonly\s*\n/)
  assert.doesNotMatch(wf, /HUAWEI_DRIVE_READ_TOKEN|credentials_json/)
  const ps = fs.readFileSync(psPath, 'utf8')

  assert.match(wf, /workflow_dispatch:/)
  assert.equal(/\n\s*push:/.test(wf), false, 'no build on push')
  assert.match(wf, /workflow_call:/)
  assert.match(wf, /github.event_name == 'workflow_dispatch'/)
  assert.match(wf, /github\.actor == github\.repository_owner/)
  assert.match(wf, /github\.triggering_actor == github\.repository_owner/)
  assert.match(wf, /environment: huawei-gt-test/)
  assert.match(wf, /github\.ref == 'refs\/heads\/ci\/huawei-gt-private-test'/)
  assert.doesNotMatch(wf, /actions\/cache@|self-hosted|pull_request_target:|secrets: inherit/)
  const uploads = wf.split('uses: actions/upload-artifact@')
  assert.equal(uploads.length, 3)
  assert.match(uploads[1], /path: .*\/gt-output\.cms\s*\n/)
  assert.match(uploads[2], /path: .*\/gt-verify\.cms\s*\n/)
  assert.doesNotMatch(uploads.slice(1).join(''), /\.hap|\.p7b|\.p12|\.zip/)
  const compile = wf.slice(wf.indexOf('name: Compile'), wf.indexOf('name: Sign,'))
  assert.match(compile, /node scripts\/compile-huawei-gt\.mjs/)
  const staging = fs.readFileSync(new URL('../../../scripts/compile-huawei-gt.mjs', import.meta.url), 'utf8')
  assert.match(staging, /executePipeline\(\['--mode', 'debug', '--skip-sign'/)
  assert.doesNotMatch(staging, /HUAWEI_WATCH_(?:P12|PROFILE|KEYSTORE|KEY_PASSWORD)/)
  assert.doesNotMatch(compile, /secrets\./)
  assert.equal(/\n\s*pull_request:/.test(wf), false, 'build-huawei-watch.yml must not auto-run on pull_request')
  assert.match(wf, /scripts\/build-huawei-watch\.ps1/)
  assert.match(ps, /\[switch\]\$ValidateOnly/)
  assert.match(ps, /\[string\]\$Mode\s*=\s*'release'/)
  assert.match(ps, /\[string\]\$SigningDir/)
  assert.match(ps, /\[string\]\$OutputDir/)
  assert.match(ps, /\[switch\]\$SkipSign/)

  for (const secretName of [
    'HUAWEI_WATCH_P12_BASE64',
    'HUAWEI_WATCH_KEYSTORE_PASSWORD',
    'HUAWEI_WATCH_KEY_ALIAS',
    'HUAWEI_WATCH_KEY_PASSWORD',
    'HUAWEI_WATCH_CERT_BASE64',
    'HUAWEI_WATCH_PROFILE_P7B_BASE64',
    'HUAWEI_DRIVE_FILE_ID',
    'HUAWEI_OUTPUT_RECIPIENT_CERT_BASE64',
    'HUAWEI_CMDLINE_TOOLS_SHA256'
  ]) {
    assert.ok(wf.includes(`secrets.${secretName}`), `Workflow must reference secrets.${secretName}`)
  }
})
