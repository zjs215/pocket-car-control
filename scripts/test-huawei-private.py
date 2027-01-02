"""No actual credentials or hardware are used for these CI checks."""
import base64
from copy import deepcopy
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
import zipfile

import huawei_private as gt


def valid_compiled_config():
    return {
        'app': {
            'bundleName': gt.BUNDLE,
            'apiVersion': {
                'compileSdkVersion': '5.0.0.71',
                'target': 50000012,
                'compatible': 40000010,
            },
            'version': {'name': '0.1.6', 'code': 7},
        },
        'module': {
            'deviceType': ['liteWearable'],
            'abilities': [
                {
                    'name': '.MainAbility',
                    'srcPath': 'MainAbility',
                    'iconId': 16777218,
                    'labelId': 16777216,
                }
            ],
        },
    }


class PrivateBuild(unittest.TestCase):
    def setUp(self):
        self.profile = {
            'type': 'debug',
            'bundle-info': {'bundle-name': gt.BUNDLE, 'development-certificate': 'YWJj'},
            'validity': {'not-before': 0, 'not-after': 4102444800},
            'debug-info': {'device-id-type': 'udid', 'device-ids': list('ABCDE')},
        }

    def test_profile_rejections(self):
        cert = b'-----BEGIN CERTIFICATE-----\nYWJj\n-----END CERTIFICATE-----\n'
        root = cert.replace(b'YWJj', b'eHl6')
        for chain in [cert, root + cert, cert + root]:
            self.assertEqual(gt.verify_profile(self.profile, chain), b'abc')
        # 1..10 unique watch UDIDs pass; 0, duplicates, or >10 (e.g. 11 / 20) reject.
        for valid_count in (1, 5, 10):
            ok_prof = deepcopy(self.profile)
            ok_prof['debug-info']['device-ids'] = [f'SYNTH_DEV_{i:02d}' for i in range(valid_count)]
            self.assertEqual(gt.verify_profile(ok_prof, cert), b'abc')
        with self.assertRaises(RuntimeError):
            gt.verify_profile(self.profile, root)
        invalid_id_sets = [
            [],
            ['A', ' '],
            [None],
            'ABCDE',
            list('ABCDEE'),
            list('ABCDa'),
            [f'SYNTH_DEV_{i:02d}' for i in range(11)],
            [f'SYNTH_DEV_{i:02d}' for i in range(20)],
        ]
        for ids in invalid_id_sets:
            suspect = deepcopy(self.profile)
            suspect['debug-info']['device-ids'] = ids
            with self.assertRaises(RuntimeError) as ctx:
                gt.verify_profile(suspect, cert)
            # Never echo any UDID value in error messages.
            self.assertNotIn('SYNTH_DEV_', str(ctx.exception))
        for section, key, value in [('validity', 'not-after', 1),
                                    ('bundle-info', 'bundle-name', 'unrelated')]:
            suspect = deepcopy(self.profile)
            suspect[section][key] = value
            with self.assertRaises(RuntimeError):
                gt.verify_profile(suspect, cert)
        with self.assertRaises(RuntimeError):
            gt.verify_profile(self.profile, b'wrong')
        with self.assertRaises(RuntimeError):
            gt.verify_profile(dict(self.profile, type='release'), cert)

    def test_multi_profile_grouping_and_20_udid_split_signing(self):
        cert = b'-----BEGIN CERTIFICATE-----\nYWJj\n-----END CERTIFICATE-----\n'
        g1 = deepcopy(self.profile)
        g2 = deepcopy(self.profile)
        g1['debug-info']['device-ids'] = [f'SYNTH_G1_{i:02d}' for i in range(10)]
        g2['debug-info']['device-ids'] = [f'SYNTH_G2_{i:02d}' for i in range(10)]
        self.assertEqual(gt.verify_profile_group([g1, g2], cert), b'abc')

        # Cross-group duplicate UDID rejected
        dup_g2 = deepcopy(g2)
        dup_g2['debug-info']['device-ids'][0] = 'synth_g1_00'
        with self.assertRaisesRegex(RuntimeError, 'Duplicate watch UDID'):
            gt.verify_profile_group([g1, dup_g2], cert)

        # Mismatched development certificate across groups rejected
        other_cert = b'-----BEGIN CERTIFICATE-----\neHl6\n-----END CERTIFICATE-----\n'
        diff_leaf_g2 = deepcopy(g2)
        diff_leaf_g2['bundle-info']['development-certificate'] = 'eHl6'
        with self.assertRaisesRegex(RuntimeError, 'same development certificate'):
            gt.verify_profile_group([g1, diff_leaf_g2], cert + other_cert)

        b1 = base64.b64encode(json.dumps(g1).encode()).decode()
        b2 = base64.b64encode(json.dumps(g2).encode()).decode()
        for joined in (f'{b1},{b2}', f'{b1}\n\n{b2}', json.dumps([b1, b2])):
            blobs = gt.decode_profile_blobs(joined)
            self.assertEqual(len(blobs), 2)

        with TemporaryDirectory() as temp:
            root = Path(temp)
            src = root / 'unsigned.hap'
            with zipfile.ZipFile(src, 'w') as zf:
                zf.writestr('entry-default-unsigned.bin', b'RAW_LITE_BIN')
            fake_tool = root / 'hap-sign-tool.jar'
            fake_tool.write_bytes(b'jar')

            def fake_call(args, _err, *, data=None, cwd=None):
                if '--mode' in args and 'hap' in args:
                    bin_p = Path(args[args.index('--bin-path') + 1])
                    out_p = Path(args[args.index('--out-path') + 1])
                    with zipfile.ZipFile(out_p, 'w') as zf:
                        zf.write(bin_p, bin_p.name)
                    return b''
                if 'sign-app' in args:
                    in_f = Path(args[args.index('-inFile') + 1])
                    out_f = Path(args[args.index('-outFile') + 1])
                    prof_f = Path(args[args.index('-profileFile') + 1])
                    form = args[args.index('-inForm') + 1]
                    if form == 'bin':
                        out_f.write_bytes(in_f.read_bytes() + b'|SIGNED|' + prof_f.read_bytes())
                    else:
                        with zipfile.ZipFile(in_f, 'r') as zin, zipfile.ZipFile(out_f, 'w') as zout:
                            zout.comment = b'HAP_SIG_BLOCK_' + prof_f.name.encode()
                            for item in zin.infolist():
                                zout.writestr(item, zin.read(item.filename))
                    return b''
                if 'verify-app' in args:
                    in_f = Path(args[args.index('-inFile') + 1])
                    out_c = Path(args[args.index('-outCertChain') + 1])
                    out_p = Path(args[args.index('-outProfile') + 1])
                    out_c.write_bytes(cert)
                    out_p.write_bytes(json.dumps(g1 if 'g1' in in_f.name else g2).encode())
                    return b''
                raise AssertionError('Unexpected tool call')

            work = root / 'work'
            work.mkdir()
            env_vars = {
                'JAVA_HOME': str(root),
                'HAP_SIGN_TOOL_JAR': str(fake_tool),
                'P12_B64': base64.b64encode(b'p12').decode(),
                'CERT_B64': base64.b64encode(cert).decode(),
                'PROFILE_B64': f'{b1},{b2}',
                'KEY_ALIAS': 'SYNTH_ALIAS',
                'KEY_PASS': 'SYNTH_KP',
                'STORE_PASS': 'SYNTH_SP',
            }
            with patch.dict(os.environ, env_vars), patch.object(gt, 'call', side_effect=fake_call):
                bundle = gt.sign(src, work)
            self.assertEqual(bundle.name, 'watch-grouped-haps.zip')
            with zipfile.ZipFile(bundle) as zf:
                self.assertEqual(sorted(zf.namelist()), ['SHA256SUMS.txt', 'watch-g1.hap', 'watch-g2.hap'])
                sums = zf.read('SHA256SUMS.txt').decode()
                self.assertIn('watch-g1.hap', sums)
                self.assertIn('watch-g2.hap', sums)

    def test_lite_version_pair_and_error40_guards(self):
        cfg = valid_compiled_config()
        gt.verify_config(cfg)
        for bad_target in (20, 60000020, 60000018, 50100018, 18, 12):
            suspect = deepcopy(cfg)
            suspect['app']['apiVersion']['target'] = bad_target
            with self.assertRaises(RuntimeError):
                gt.verify_config(suspect)
        for bad_compile in ('26.0.1.130', '6.0.0.47', '20.0.0'):
            suspect = deepcopy(cfg)
            suspect['app']['apiVersion']['compileSdkVersion'] = bad_compile
            with self.assertRaises(RuntimeError):
                gt.verify_config(suspect)
        missing_icon = deepcopy(cfg)
        missing_icon['module']['abilities'][0]['iconId'] = 0
        with self.assertRaises(RuntimeError):
            gt.verify_config(missing_icon)
        bad_ability = deepcopy(cfg)
        bad_ability['module']['abilities'][0]['name'] = 'default'
        with self.assertRaises(RuntimeError):
            gt.verify_config(bad_ability)

    def test_download_rejects_untrusted_origin_and_wrong_hash(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            with patch.dict(os.environ, FILE_ID='https://invalid.example/', TOOL_SHA256='0'*64,
                            DRIVE_TOKEN='synthetic'), patch.object(gt, 'call') as download:
                with self.assertRaises(RuntimeError):
                    gt.prepare(root)
                download.assert_not_called()
            def fake(args, _error, *, data):
                self.assertNotIn('synthetic', ' '.join(args))
                self.assertTrue(args[-1].startswith(gt.DRIVE))
                (root / 'tools.zip').write_bytes(b'wrong')
            with patch.dict(os.environ, FILE_ID='test_file_1', TOOL_SHA256='0'*64,
                            DRIVE_TOKEN='synthetic'), patch.object(gt, 'call', side_effect=fake):
                with self.assertRaisesRegex(RuntimeError, 'digest mismatch'):
                    gt.prepare(root)

    def test_sealed_hap_round_trip(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            key, pem = root / 'test-key.pem', root / 'test-cert.pem'
            gt.call(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
                     '-subj', '/CN=Test', '-keyout', str(key), '-out', str(pem)], 'Generate test keys')
            out = root / 'huawei-out'
            out.mkdir()
            src = out / 'test-unsigned.hap'
            cfg = valid_compiled_config()
            cfg['app']['apiVersion'] = {'compileSdkVersion': '5.0.0.71', 'target': 12, 'compatible': 10}
            build = root / 'build'
            folder = build / 'intermediates/lite_source/default'
            js_dir = folder / 'assets/js/MainAbility'
            js_dir.mkdir(parents=True)
            (js_dir / 'app.js').write_text('new ViewModel({});')
            (folder / 'config.json').write_text(json.dumps(cfg))
            binary = build / 'entry-default-unsigned.bin'
            binary.write_bytes(json.dumps(cfg).encode())
            with zipfile.ZipFile(src, 'w') as z:
                z.write(binary, binary.name)
            gt.check_archive(src, build)
            # Rejects any compiled .js >= 32,768 B (WATCH GT6 INPUTJS_BUFFER_SIZE Error 34 guard)
            (js_dir / 'oversized.js').write_bytes(b'x' * gt.INPUTJS_LIMIT)
            with self.assertRaisesRegex(RuntimeError, 'INPUTJS_BUFFER_SIZE'):
                gt.check_archive(src, build)
            (js_dir / 'oversized.js').unlink()
            binary.write_bytes(b'mismatch')
            with self.assertRaises(RuntimeError):
                gt.check_archive(src, build)
            with patch.object(gt, 'check_archive'), patch.dict(
                    os.environ, RECIPIENT_B64=base64.b64encode(pem.read_bytes()).decode()):
                gt.seal(root, False)
            cms = root / 'gt-output.cms'
            self.assertNotIn(gt.BUNDLE.encode(), cms.read_bytes())
            args = ['openssl', 'cms', '-decrypt', '-binary', '-inform', 'DER', '-in', str(cms),
                    '-recip', str(pem), '-inkey', str(key)]
            self.assertEqual(gt.call(args, 'Decrypt'), src.read_bytes())
            data = cms.read_bytes()
            cms.write_bytes(data[:-1] + bytes([data[-1] ^ 1]))
            with self.assertRaises(RuntimeError):
                gt.call(args, 'Damaged envelope rejected')


if __name__ == '__main__':
    unittest.main()
