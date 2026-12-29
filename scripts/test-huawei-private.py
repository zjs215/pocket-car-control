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
        with self.assertRaises(RuntimeError):
            gt.verify_profile(self.profile, root)
        for ids in ['AB', 'ABCDEE', 'ABCDEZ', 'ABCDa']:
            suspect = deepcopy(self.profile)
            suspect['debug-info']['device-ids'] = list(ids)
            with self.assertRaises(RuntimeError):
                gt.verify_profile(suspect, cert)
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
