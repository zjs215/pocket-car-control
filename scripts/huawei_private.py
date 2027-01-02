"""Run on a disposable GitHub-hosted Linux runner. No signing payloads in logs."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile

BUNDLE = 'com.otrong.carcontrol.huawei'
DRIVE = 'https://www.googleapis.com/drive/v3/files/'
# WATCH GT6 JerryScript on-device TransformJsToBc hard C buffer (`INPUTJS_BUFFER_SIZE = 32 * 1024`).
INPUTJS_LIMIT = 32 * 1024
# Conservative per-profile size for GT installation tests. This is not a documented firmware limit.
MAX_PROFILE_UDIDS = 10
MAX_PROFILE_GROUPS = 10


def check(ok, message):
    if not ok:
        raise RuntimeError(message)


def required(name):
    value = os.environ.pop(name, '').strip()
    check(value, 'Missing ' + name)
    return value


def call(args, error, *, data=None, cwd=None):
    proc = subprocess.run(args, input=data, capture_output=True, cwd=cwd,
                          env={'PATH': os.environ['PATH'], 'LANG': 'C.UTF-8',
                               'HOME': str(cwd or Path.home())})
    if proc.returncode:
        if 'verify-app' in args and cwd is not None:
            # Only diagnostic output of verify-app (never key material or signer arguments).
            # Restrict access to the same recipient as the test binary.
            call(['openssl', 'cms', '-encrypt', '-binary', '-aes-256-gcm', '-outform', 'DER',
                  '-out', str(cwd.parent / 'gt-verify.cms'), str(cwd / 'recipient.pem')],
                 'Cannot seal verification report', data=proc.stdout + proc.stderr, cwd=cwd)
        # Never include the command or private tool logs in a public Actions log.
        code = re.search(rb'ERROR:\s*(\d{8})\b', proc.stdout + proc.stderr)
        raise RuntimeError(error + (' (vendor code ' + code[1].decode() + ')' if code else ''))
    return proc.stdout


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def prepare(root):
    file_id, digest, token = (required(k) for k in ('FILE_ID', 'TOOL_SHA256', 'DRIVE_TOKEN'))
    check(re.fullmatch(r'[\w-]{10,150}', file_id), 'Invalid Drive file ID')
    check(re.fullmatch('[a-fA-F0-9]{64}', digest), 'Invalid toolchain digest')
    check(re.fullmatch(r'[A-Za-z0-9_.~+/=-]+', token), 'Invalid Drive reader token')
    archive = root / 'tools.zip'
    # Use stdin to keep credentials out of the command line. Do not send the
    # bearer token to any host except the Google Drive API.
    call(['curl', '--fail', '--silent', '--proto', '=https', '--retry', '3',
          '--max-time', '780', '--config', '-', '--output', str(archive),
          DRIVE + file_id + '?alt=media&supportsAllDrives=true'],
         'Private Drive download failed. Check the reader, file permission and token lifetime.',
         data=('header = "Authorization: Bearer ' + token + '"\n').encode())
    check(sha(archive) == digest.lower(), 'Official toolchain digest mismatch')
    # Hvigor checks the full SDK, including native and previewer, even for FA Lite JS.
    # Omit only independent top-level applications on this disposable runner.
    skip = ['command-line-tools/' + x + '/*' for x in ('emulator', 'appanalyzer', 'codescanner')]
    with zipfile.ZipFile(archive) as z:
        needed = sum(i.file_size for i in z.infolist() if not i.filename.startswith(
            tuple(pattern[:-1] for pattern in skip)))
    check(shutil.disk_usage(root).free > needed, 'Insufficient space for the official SDK')
    call(['unzip', '-qo', str(archive), '-d', str(root), '-x', *skip],
         'Toolchain extraction failed')
    archive.unlink()
    cli = root / 'command-line-tools'
    jar = cli / 'sdk/default/openharmony/toolchains/lib/hap-sign-tool.jar'
    for exe in ['bin/hvigorw', 'bin/ohpm', 'tool/jre/bin/java', 'tool/node/bin/node']:
        check(os.access(cli / exe, os.X_OK), 'Missing CLI executable ' + exe)
    check(jar.is_file(), 'Missing signing tool')
    values = dict(COMMANDLINE_TOOL_DIR=cli, DEVECO_SDK_HOME=cli / 'sdk',
                  HVIGORW_BIN=cli / 'bin/hvigorw', OHPM_BIN=cli / 'bin/ohpm',
                  HAP_SIGN_TOOL_JAR=jar, JAVA_HOME=cli / 'tool/jre',
                  DEVECO_NODE_HOME=cli / 'tool/node')
    with open(os.environ['GITHUB_ENV'], 'a', encoding='utf-8') as f:
        for key, value in values.items():
            print(f'{key}={value}', file=f)
    print('Private toolchain checksum and CLI layout verified')


def verify_config(config):
    app = config.get('app', {})
    api = app.get('apiVersion', {})
    module = config.get('module', {})
    abilities = module.get('abilities') or []
    check(app.get('bundleName') == BUNDLE, 'Unexpected watch bundle')
    # Match complete 5.0.0(12) and 4.0.0(10) version codes and reject >=6.x/26.x compileSdkVersion stamps
    # that trigger Error 40 (ERR_APPEXECFWK_INSTALL_FAILED_PARSE_PROFILE_ERROR) on GT5/GT6 firmware.
    check((api.get('target'), api.get('compatible')) in ((12, 10), (50000012, 40000010)),
          'Unexpected target or compatible API')
    compile_ver = str(api.get('compileSdkVersion', '5.0.0.71'))
    check(compile_ver.startswith('5.'), 'Unexpected compileSdkVersion ' + compile_ver)
    check(module.get('deviceType') == ['liteWearable'], 'Unexpected watch type')
    check(len(abilities) == 1 and abilities[0].get('name') == '.MainAbility'
          and abilities[0].get('srcPath') == 'MainAbility', 'Unexpected Lite FA ability schema')
    check(abilities[0].get('iconId', 0) > 0 and abilities[0].get('labelId', 0) > 0,
          'Missing compiled iconId or labelId in Lite config.json')


def profile_data(value):
    if not value.lstrip().startswith(b'{'):
        value = call(['openssl', 'cms', '-verify', '-binary', '-inform', 'DER', '-noverify'],
                     'Profile integrity check failed', data=value)
    return json.loads(value)


def contains_certificate(chain, leaf):
    # Huawei exports a root-first PEM chain. verify-app may return leaf first.
    blocks = re.findall(rb'-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----',
                        chain, re.DOTALL)
    return any(base64.b64decode(b''.join(b.split()), validate=True) == leaf for b in blocks)


def decode_profile_blobs(raw_b64):
    text = raw_b64.strip()
    check(text, 'Missing PROFILE_B64')
    if text.startswith('['):
        entries = json.loads(text)
        check(isinstance(entries, list) and all(isinstance(x, str) for x in entries),
              'Invalid JSON array in PROFILE_B64')
        tokens = [x.strip() for x in entries if x.strip()]
    elif ',' in text or ';' in text:
        tokens = [part.strip() for part in re.split(r'[,;]+', text) if part.strip()]
    else:
        # Blank-line separated Base64 blocks also count as grouped profiles; single multi-line Base64 stays 1 profile.
        blocks = [blk.strip() for blk in re.split(r'\r?\n\s*\r?\n+', text) if blk.strip()]
        tokens = blocks
    check(1 <= len(tokens) <= MAX_PROFILE_GROUPS,
          f'Expected 1..{MAX_PROFILE_GROUPS} provisioning profiles in PROFILE_B64')
    return [base64.b64decode(''.join(tok.split()), validate=True) for tok in tokens]


def verify_profile(payload, chain, max_udids=MAX_PROFILE_UDIDS):
    check(payload['type'] == 'debug', 'Debug provisioning required')
    info = payload['bundle-info']
    check(info['bundle-name'] == BUNDLE, 'Profile bundle mismatch')
    valid = payload['validity']
    check(valid['not-before'] <= time.time() <= valid['not-after'], 'Profile expired or not yet valid')
    debug = payload['debug-info']
    raw_ids = debug['device-ids']
    check(type(max_udids) is int and 1 <= max_udids <= MAX_PROFILE_UDIDS, 'Invalid test group size')
    check(isinstance(raw_ids, list) and all(isinstance(item, str) and item.strip() for item in raw_ids),
          'Invalid watch device list')
    ids = [item.strip().lower() for item in raw_ids]
    check(debug['device-id-type'].lower() == 'udid'
          and len(ids) == len(raw_ids)
          and 1 <= len(ids) <= max_udids
          and len(ids) == len(set(ids)),
          f'Expected 1..{max_udids} unique watch UDIDs per profile')
    leaf = info['development-certificate'].encode('ascii')
    if b'BEGIN CERTIFICATE' not in leaf:
        leaf = base64.b64decode(leaf)
    if b'BEGIN CERTIFICATE' in leaf:
        leaf = call(['openssl', 'x509', '-outform', 'DER'], 'Invalid signer in profile', data=leaf)
    check(contains_certificate(chain, leaf), 'Certificate and Profile do not match')
    return leaf


def verify_profile_group(payloads, chain, max_udids=MAX_PROFILE_UDIDS):
    check(1 <= len(payloads) <= MAX_PROFILE_GROUPS, 'Invalid profile group count')
    shared_leaf = None
    seen_digests = set()
    for payload in payloads:
        leaf = verify_profile(payload, chain, max_udids=max_udids)
        if shared_leaf is None:
            shared_leaf = leaf
        else:
            check(leaf == shared_leaf, 'All grouped profiles must share the same development certificate')
        for item in payload['debug-info']['device-ids']:
            digest = hashlib.sha256(str(item).strip().lower().encode('utf-8')).hexdigest()
            check(digest not in seen_digests, 'Duplicate watch UDID across grouped profiles')
            seen_digests.add(digest)
    return shared_leaf


def sign(src, tmp):
    def material(name, filename):
        path = tmp / filename
        path.write_bytes(base64.b64decode(''.join(required(name).split()), validate=True))
        return path
    p12 = material('P12_B64', 'watch.p12')
    cert = material('CERT_B64', 'watch.cer')
    cert_bytes = cert.read_bytes()
    profile_blobs = decode_profile_blobs(required('PROFILE_B64'))
    provisions = [profile_data(blob) for blob in profile_blobs]
    leaf = verify_profile_group(provisions, cert_bytes)
    alias, key_pwd, store_pwd = (required(k) for k in ('KEY_ALIAS', 'KEY_PASS', 'STORE_PASS'))
    java = [str(Path(os.environ['JAVA_HOME']) / 'bin/java'), '-jar']
    tool = Path(os.environ['HAP_SIGN_TOOL_JAR'])
    signer = java + [str(tool)]

    def sign_file(infile, outfile, form, profile_path, tag):
        opts = ['-inForm', form]
        if form == 'zip':
            opts += ['-compatibleVersion', '10']
        else:
            opts += ['-profileSigned', '1']
        call(signer + ['sign-app', '-mode', 'localSign', *opts, '-keyAlias', alias,
                       '-signAlg', 'SHA256withECDSA', '-appCertFile', str(cert),
                       '-profileFile', str(profile_path), '-inFile', str(infile),
                       '-keystoreFile', str(p12), '-outFile', str(outfile),
                       '-keyPwd', key_pwd, '-keystorePwd', store_pwd],
             form + ' signing failed', cwd=tmp)
        check(outfile.is_file() and outfile.stat().st_size > infile.stat().st_size,
              form + ' signature output missing')
        if form == 'bin':
            # verify-app -inForm bin validates ELF files. A Lite Wearable BIN is not ELF.
            # Verify the signed HAP covering this exact BIN below.
            signed_bin = outfile.read_bytes()
            check(signed_bin.startswith(infile.read_bytes()) and profile_path.read_bytes() in signed_bin[infile.stat().st_size:],
                  'Signed Lite BIN data or embedded Profile differs')
            print(f'Signed Lite BIN ({tag}) SHA-256', sha(outfile))
            return
        chain, embedded = tmp / f'{tag}-{form}.cer', tmp / f'{tag}-{form}.p7b'
        call(signer + ['verify-app', '-inForm', form, '-inFile', str(outfile),
                       '-outCertChain', str(chain), '-outProfile', str(embedded)],
             form + ' verification failed', cwd=tmp)
        check(chain.is_file() and embedded.is_file(), form + ' verification outputs missing')
        check(embedded.read_bytes() == profile_path.read_bytes(), form + ' embedded Profile differs')
        check(contains_certificate(chain.read_bytes(), leaf), form + ' embedded certificate differs')
        print(f'Verified signed {form} ({tag}) and its embedded certificate and Profile')

    # Extract compiled inner binary once and reuse across all grouped profiles (`g1`, `g2`, ...).
    # Same order as Hvigor LegacySignLiteBin -> LegacyPackageHap -> SignHap.
    raw = tmp / 'entry-default-unsigned.bin'
    with zipfile.ZipFile(src) as archive:
        check(archive.namelist() == [raw.name], 'Unexpected Lite HAP layout')
        raw.write_bytes(archive.read(raw.name))
        check(raw.stat().st_size, 'Empty Lite binary')

    signed_haps = []
    for idx, blob in enumerate(profile_blobs, start=1):
        tag = f'g{idx}'
        group_dir = tmp / tag
        group_dir.mkdir()
        profile_path = group_dir / f'watch-{tag}.p7b'
        profile_path.write_bytes(blob)
        binary = group_dir / 'entry-default-signed.bin'
        sign_file(raw, binary, 'bin', profile_path, tag)
        repacked = group_dir / 'entry-default-unsigned.hap'
        call(java + [str(tool.with_name('app_packing_tool.jar')), '--mode', 'hap',
                     '--bin-path', str(binary), '--out-path', str(repacked), '--force', 'true'],
             'Lite HAP packaging failed', cwd=tmp)
        hap_name = 'watch.hap' if len(profile_blobs) == 1 else f'watch-{tag}.hap'
        signed = tmp / hap_name
        sign_file(repacked, signed, 'zip', profile_path, tag)
        with zipfile.ZipFile(signed) as archive:
            check(archive.namelist() == [binary.name] and archive.read(binary.name) == binary.read_bytes(),
                  'Final HAP does not contain the original signed Lite binary')
        check(signed.stat().st_size <= 2_000_000, 'GT installation test budget exceeded')
        signed_haps.append(signed)

    if len(signed_haps) == 1:
        return signed_haps[0]

    bundle_zip = tmp / 'watch-grouped-haps.zip'
    checksums = []
    with zipfile.ZipFile(bundle_zip, 'w', compression=zipfile.ZIP_STORED) as zf:
        for hap in signed_haps:
            digest = sha(hap)
            print(f'Grouped GT HAP {hap.name} size (bytes):', hap.stat().st_size, 'SHA-256', digest)
            checksums.append(f'{digest}  {hap.name}\n')
            zf.write(hap, hap.name)
        zf.writestr('SHA256SUMS.txt', ''.join(checksums))
    return bundle_zip


def check_archive(src, build):
    with zipfile.ZipFile(src) as archive:
        check(archive.namelist() == ['entry-default-unsigned.bin'], 'Unexpected Lite HAP layout')
        binary = archive.read('entry-default-unsigned.bin')
        check(binary, 'Empty Lite binary')
    # The Lite packer embeds the compiled config inside the binary, not at the HAP root.
    configs = list(build.glob('**/lite_source/default/config.json'))
    check(len(configs) == 1, 'Expected one fresh Lite compiler config')
    config = json.loads(configs[0].read_bytes())
    print('Lite build metadata:', config.get('app', {}).get('apiVersion'),
          config.get('app', {}).get('version'), config.get('module', {}).get('deviceType'))
    verify_config(config)
    check(config['app'].get('version') == {'name': '0.1.6', 'code': 7}, 'Unexpected watch version')
    js_root = configs[0].parent / 'assets/js/MainAbility'
    scripts = [p for p in js_root.rglob('*.js') if p.is_file()]
    check(scripts and all(0 < p.stat().st_size < INPUTJS_LIMIT for p in scripts),
          'Lite JS missing or exceeds 32 KB GT INPUTJS_BUFFER_SIZE (Error 34)')
    bins = [p for p in build.rglob('entry-default-unsigned.bin') if p.is_file()]
    check(bins and all(p.read_bytes() == binary for p in bins), 'Unexpected Lite compiler output')
    print('Matched the compiler binary, size', len(binary), 'SHA-256', hashlib.sha256(binary).hexdigest())


def seal(root, signed):
    sources = list((root / 'huawei-out').glob('*-unsigned.hap'))
    check(len(sources) == 1, 'Expected one fresh unsigned HAP')
    check_archive(sources[0], root / 'gt-stage/entry/build')
    with tempfile.TemporaryDirectory(dir=root) as name:
        tmp = Path(name)
        recipient = tmp / 'recipient.pem'
        recipient.write_bytes(base64.b64decode(required('RECIPIENT_B64'), validate=True))
        deliverable = sign(sources[0], tmp) if signed else sources[0]
        size = deliverable.stat().st_size
        print('GT deliverable size (bytes):', size)
        max_budget = 2_000_000 * (MAX_PROFILE_GROUPS if deliverable.suffix == '.zip' else 1)
        check(size <= max_budget, 'GT installation test budget exceeded')
        envelope = root / 'gt-output.cms'
        call(['openssl', 'cms', '-encrypt', '-binary', '-aes-256-gcm', '-outform', 'DER',
              '-in', str(deliverable), '-out', str(envelope), str(recipient)],
             'Cannot seal HAP for the recipient', cwd=tmp)
        check(envelope.stat().st_size > deliverable.stat().st_size, 'Empty or truncated envelope')
        print(('Verified signed deliverable' if signed else 'Unsigned HAP') + ' SHA-256 ' + sha(deliverable))


def main():
    os.umask(0o077)
    root = Path(required('RUNNER_TEMP')).resolve(strict=True)
    check(os.environ.get('GITHUB_ACTIONS') == 'true' and root.name == '_temp',
          'Expected a disposable Actions runner')
    task = sys.argv[1]
    if task == 'prepare':
        prepare(root)
    elif task in ('unsigned', 'sign'):
        seal(root, task == 'sign')
    elif task == 'clean':
        for folder in ['huawei-out', 'gt-stage', 'command-line-tools']:
            if (root / folder).is_dir():
                shutil.rmtree(root / folder)
        for file in ['tools.zip', 'gt-output.cms', 'gt-verify.cms']:
            (root / file).unlink(missing_ok=True)
    else:
        raise RuntimeError('Unknown build stage')


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        sys.exit(str(error) if type(error) is RuntimeError else 'Private stage failed: ' + type(error).__name__)
