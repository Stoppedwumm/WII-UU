"""Regression tests for publication of Android APK and update feed."""
import hashlib
import importlib.util
import json
import tempfile
import unittest
from pathlib import Path
from unittest import mock

path = Path(__file__).resolve().parents[1] / 'stage-release-site.py'
spec = importlib.util.spec_from_file_location('release_site', path)
release_site = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release_site)


class AndroidSiteTests(unittest.TestCase):
    def test_publishes_apk_manifest_and_site_download_together(self):
        apk = b'test-apk'
        manifest = {'versionCode': 20002, 'versionName': '1.1.100.2',
                    'sha256': hashlib.sha256(apk).hexdigest()}
        urls = {'https://example.test/apk': apk,
                'https://example.test/feed': json.dumps(manifest).encode()}
        releases = [{'tag_name': 'v2.2.4-beta.100.2', 'draft': False,
                     'prerelease': True, 'assets': [
                        {'name': 'WII-UU-Android.apk', 'browser_download_url': 'https://example.test/apk'},
                        {'name': 'android-update.json', 'browser_download_url': 'https://example.test/feed'}]}]
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(release_site, 'fetch', side_effect=lambda url: urls[url]):
            root = Path(tmp)
            release_site.stage_android(root, releases)
            self.assertEqual((root / 'download/WII-UU-Android.apk').read_bytes(), apk)
            self.assertEqual((root / 'android/WII-UU-Android.apk').read_bytes(), apk)
            self.assertEqual(json.loads((root / 'android/android-update.json').read_text()), manifest)

    def test_rejects_mismatched_hash(self):
        manifest = {'versionCode': 20002, 'versionName': '1.1.100.2', 'sha256': '0' * 64}
        urls = {'feed': json.dumps(manifest).encode(), 'apk': b'wrong-apk'}
        releases = [{'tag_name': 'v2.2.4-beta.100.2', 'draft': False, 'prerelease': True, 'assets': [
            {'name': 'WII-UU-Android.apk', 'browser_download_url': 'apk'},
            {'name': 'android-update.json', 'browser_download_url': 'feed'}]}]
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(release_site, 'fetch', side_effect=lambda url: urls[url]):
            with self.assertRaisesRegex(ValueError, 'checksum mismatch'):
                release_site.stage_android(Path(tmp), releases)


if __name__ == '__main__':
    unittest.main()
