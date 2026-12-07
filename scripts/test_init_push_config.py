"""합성 임시 디렉터리에서만 키를 생성한다. 실제 운영 비밀을 읽지 않는다."""
import base64
import datetime as dt
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch

from init_push_config import SetupError, initialize


@unittest.skipUnless(os.name == "posix", "Linux/POSIX 권한 경계")
class InitPushConfigTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.directory = Path(self.tmp.name)
        self.directory.chmod(0o700)
        self.output = self.directory / ".env.push"
        self.subject = "mailto:ops@example.invalid"

    def tearDown(self):
        self.tmp.cleanup()

    def values(self):
        return dict(line.split("=", 1) for line in self.output.read_text("ascii").splitlines())

    def test_valid_config_and_keys(self):
        before = dt.datetime.now(dt.timezone.utc)
        self.assertTrue(initialize(self.output, self.subject))
        after = dt.datetime.now(dt.timezone.utc)
        values = self.values()
        self.assertTrue(set(values) == {
            "APP_PUSH_VAPID_PUBLIC_KEY", "APP_PUSH_VAPID_PRIVATE_KEY",
            "APP_PUSH_VAPID_SUBJECT", "APP_PUSH_STORAGE_KEY", "APP_PUSH_NOT_BEFORE",
        })
        self.assertNotIn("APP_PUSH_ENABLED", values)
        self.assertEqual(values["APP_PUSH_VAPID_SUBJECT"], self.subject)
        cutoff = dt.datetime.fromisoformat(values["APP_PUSH_NOT_BEFORE"].replace("Z", "+00:00"))
        self.assertTrue(before <= cutoff <= after)
        def decode(name, length):
            raw = base64.urlsafe_b64decode(values[name] + "=" * (-len(values[name]) % 4))
            self.assertTrue(len(raw) == length)
            self.assertTrue(base64.urlsafe_b64encode(raw).rstrip(b"=").decode() == values[name])
            return raw
        public = decode("APP_PUSH_VAPID_PUBLIC_KEY", 65)
        private = decode("APP_PUSH_VAPID_PRIVATE_KEY", 32)
        storage = decode("APP_PUSH_STORAGE_KEY", 32)
        self.assertTrue(storage != private and public[0] == 4)
        # 독립 OpenSSL 검증: 개인키로 구성한 SEC1 DER에서 공개키를 다시 계산한다.
        sec1 = bytes.fromhex("30310201010420") + private + bytes.fromhex("a00a06082a8648ce3d030107")
        proc = subprocess.run(["openssl", "ec", "-inform", "DER", "-pubout", "-outform", "DER",
                               "-conv_form", "uncompressed"], input=sec1, capture_output=True, timeout=15)
        self.assertTrue(proc.returncode == 0)
        self.assertTrue(proc.stdout == bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d030107034200") + public)
        self.assertEqual(stat.S_IMODE(self.output.stat().st_mode), 0o600)

    def test_existing_file_is_not_rotated(self):
        self.assertTrue(initialize(self.output, self.subject))
        old = self.output.read_bytes()
        self.assertFalse(initialize(self.output, "mailto:other@example.invalid"))
        self.assertTrue(self.output.read_bytes() == old)
        self.assertEqual(list(self.directory.iterdir()), [self.output])

    def test_previous_file_is_preserved_even_if_it_contains_switch(self):
        # 이전 초안이 만든 파일도 자동 수정/회전하지 않는다.
        self.assertTrue(initialize(self.output, self.subject))
        with self.output.open("ab") as stream:
            stream.write(b"APP_PUSH_ENABLED=true\n")
        old = self.output.read_bytes()
        self.assertFalse(initialize(self.output, self.subject))
        self.assertTrue(self.output.read_bytes() == old)
        # 이전 파일의 스위치는 Compose environment에서 명시적으로 덮어쓴다.

    def test_parallel_initialization_publishes_one_file(self):
        with ThreadPoolExecutor(max_workers=2) as workers:
            results = list(workers.map(lambda _: initialize(self.output, self.subject), range(2)))
        self.assertEqual(sorted(results), [False, True])
        self.assertEqual(list(self.directory.iterdir()), [self.output])
        self.assertEqual(len(self.values()), 5)
        self.assertNotIn("APP_PUSH_ENABLED", self.values())

    def test_unsafe_directory_or_file_is_rejected(self):
        self.directory.chmod(0o755)
        with self.assertRaises(SetupError):
            initialize(self.output, self.subject)
        self.directory.chmod(0o700)
        self.output.write_text("synthetic existing", encoding="ascii")
        self.output.chmod(0o644)
        with self.assertRaises(SetupError):
            initialize(self.output, self.subject)
        self.output.unlink()
        self.output.symlink_to(self.directory / "missing")
        with self.assertRaises(SetupError):
            initialize(self.output, self.subject)
        self.assertTrue(self.output.is_symlink())

    def test_collision_with_unsafe_file_is_rejected(self):
        # 최초 확인 직후 다른 작성자가 잘못된 파일을 넣어도 성공으로 처리하지 않는다.
        original_link = os.link
        def collide(source, destination, **kwargs):
            self.output.write_text("synthetic collision", encoding="ascii")
            self.output.chmod(0o644)
            return original_link(source, destination, **kwargs)
        with patch("init_push_config.os.link", side_effect=collide):
            with self.assertRaises(SetupError):
                initialize(self.output, self.subject)
        self.assertEqual(self.output.read_text("ascii"), "synthetic collision")
        self.assertEqual(list(self.directory.iterdir()), [self.output])

    def test_git_tree_and_unsafe_subject_are_rejected(self):
        (self.directory / ".git").mkdir()
        with self.assertRaises(SetupError):
            initialize(self.output, self.subject)
        (self.directory / ".git").rmdir()
        with self.assertRaises(SetupError):
            initialize(self.output, "mailto:x@example.invalid\nAPP_PUSH_ENABLED=false")
        self.assertFalse(self.output.exists())

    def test_cli_requires_activation_and_does_not_print_values(self):
        command = [sys.executable, str(Path(__file__).with_name("init_push_config.py")),
                   "--output", str(self.output), "--subject", self.subject]
        missing = subprocess.run(command, capture_output=True, timeout=20)
        self.assertNotEqual(missing.returncode, 0)
        self.assertFalse(self.output.exists())
        created = subprocess.run([*command, "--activate"], capture_output=True, timeout=20)
        self.assertEqual(created.returncode, 0)
        for value in self.values().values():
            self.assertTrue(value.encode() not in created.stdout + created.stderr)
        again = subprocess.run([*command, "--activate"], capture_output=True, timeout=20)
        self.assertEqual(again.returncode, 0)
        self.assertTrue("유지".encode() in again.stdout)


if __name__ == "__main__":
    unittest.main()
