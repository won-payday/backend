#!/usr/bin/env python3
"""승인된 최초 활성화용 설정만 생성한다. 실제 서버/DB/배포를 변경하지 않는다."""
import argparse
import base64
import datetime as dt
import os
from pathlib import Path
import re
import secrets
import stat
import subprocess
import sys


class SetupError(Exception):
    pass


def b64url(value):
    return base64.urlsafe_b64encode(value).rstrip(b"=").decode("ascii")


def openssl(*args, data=None):
    try:
        return subprocess.run(
            ["openssl", *args], input=data, stdin=None if data is not None else subprocess.DEVNULL,
            capture_output=True, check=True, timeout=15,
        ).stdout
    except (OSError, subprocess.SubprocessError):
        raise SetupError("OpenSSL P-256 키 생성 실패. 설치 및 실행 환경을 확인하세요.") from None


def generate_vapid():
    # OpenSSL의 named-curve SEC1 DER만 허용한다. 비밀키를 디스크/명령 인자에 쓰지 않는다.
    pem = openssl("ecparam", "-name", "prime256v1", "-genkey", "-noout")
    der = openssl("ec", "-inform", "PEM", "-outform", "DER", "-conv_form", "uncompressed", data=pem)
    prefix = bytes.fromhex("30770201010420")
    curve_and_public_header = bytes.fromhex("a00a06082a8648ce3d030107a144034200")
    if (len(der) != 121 or not der.startswith(prefix)
            or der[39:56] != curve_and_public_header or der[56] != 4):
        raise SetupError("지원하지 않는 P-256 키 인코딩입니다.")
    return der[56:], der[7:39]


def config_bytes(subject):
    # Compose env_file 파싱/변수 치환이 일어나지 않는 안전한 mailto 부분집합.
    if (len(subject) > 254 or not re.fullmatch(
            r"mailto:[A-Za-z0-9._+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,63}", subject)):
        raise SetupError("운영자 연락처는 유효한 mailto 이메일 형식으로 입력하세요.")
    public, private = generate_vapid()
    storage = secrets.token_bytes(32)
    while storage == private:
        storage = secrets.token_bytes(32)
    cutoff = dt.datetime.now(dt.timezone.utc).isoformat(timespec="microseconds").replace("+00:00", "Z")
    values = {
        "APP_PUSH_ENABLED": "true",
        "APP_PUSH_VAPID_PUBLIC_KEY": b64url(public),
        "APP_PUSH_VAPID_PRIVATE_KEY": b64url(private),
        "APP_PUSH_VAPID_SUBJECT": subject,
        "APP_PUSH_STORAGE_KEY": b64url(storage),
        "APP_PUSH_NOT_BEFORE": cutoff,
    }
    return "".join(f"{key}={value}\n" for key, value in values.items()).encode("ascii")


def private_directory(output):
    if os.name != "posix" or not hasattr(os, "O_NOFOLLOW"):
        raise SetupError("권한 보호를 위해 Linux/POSIX 운영 환경에서 실행하세요.")
    if not output.is_absolute() or output.name != ".env.push":
        raise SetupError("절대 경로의 .env.push 파일을 지정하세요.")
    try:
        parent = output.parent.resolve(strict=True)
    except (OSError, RuntimeError):
        raise SetupError("승인된 비밀 디렉터리(0700)를 먼저 준비하세요.") from None
    repo = Path(__file__).resolve().parents[1]
    if parent == repo or repo in parent.parents or any(
            (directory / ".git").exists() for directory in (parent, *parent.parents)):
        raise SetupError("Git 작업 트리 밖의 비밀 디렉터리를 사용하세요.")
    fd = os.open(parent, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        info = os.fstat(fd)
        if info.st_uid != os.getuid() or stat.S_IMODE(info.st_mode) != 0o700:
            raise SetupError("비밀 디렉터리는 실행 사용자 소유이고 권한이 0700이어야 합니다.")
        return fd
    except BaseException:
        os.close(fd)
        raise


def existing_secure_file(directory_fd, name):
    try:
        info = os.stat(name, dir_fd=directory_fd, follow_symlinks=False)
    except FileNotFoundError:
        return False
    if (not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid()
            or stat.S_IMODE(info.st_mode) != 0o600):
        raise SetupError("기존 파일의 소유권/권한/형식이 안전하지 않습니다. 변경하지 않았습니다.")
    return True


def initialize(output, subject):
    directory_fd = private_directory(output)
    temp_name = None
    try:
        if existing_secure_file(directory_fd, output.name):
            return False
        data = config_bytes(subject)
        # 다른 프로세스가 동시에 실행해도 기존 파일을 덮어쓰지 않는다.
        candidate = ".push-init-" + secrets.token_hex(16)
        fd = os.open(candidate, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                     0o600, dir_fd=directory_fd)
        temp_name = candidate
        with os.fdopen(fd, "wb") as stream:
            os.fchmod(stream.fileno(), 0o600)
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        try:
            os.link(temp_name, output.name, src_dir_fd=directory_fd,
                    dst_dir_fd=directory_fd, follow_symlinks=False)
        except FileExistsError:
            # link 직후 임시 이름이 남아 있을 수 있으므로 link 수 대신 소유권·권한을 검증한다.
            if not existing_secure_file(directory_fd, output.name):
                raise SetupError("동시 설정 변경을 감지했습니다. 다시 확인하세요.")
            return False
        finally:
            os.unlink(temp_name, dir_fd=directory_fd)
            temp_name = None
        os.fsync(directory_fd)
        return True
    finally:
        try:
            if temp_name is not None:
                os.unlink(temp_name, dir_fd=directory_fd)
        finally:
            os.close(directory_fd)


def main(argv=None):
    parser = argparse.ArgumentParser(description="승인된 최초 푸시 활성화 설정 생성 (재실행 시 덮어쓰기 금지)")
    parser.add_argument("--output", type=Path, required=True, help="Git 외부 0700 디렉터리의 .env.push 절대 경로")
    parser.add_argument("--subject", required=True, help="승인된 mailto 운영자 연락처")
    parser.add_argument("--activate", action="store_true", required=True,
                        help="최초 활성화가 승인되었음을 명시; 서버를 자동 실행하지 않음")
    args = parser.parse_args(argv)
    try:
        created = initialize(args.output, args.subject)
    except SetupError as exc:
        print(str(exc), file=sys.stderr)
        return 1
    except OSError:
        print("비밀 설정 파일 준비 실패. 대상 디렉터리 및 권한을 확인하세요.", file=sys.stderr)
        return 1
    if created:
        print("최초 푸시 설정 생성 완료. 승인된 WAS 런타임에 동일 파일을 연결하세요.")
    else:
        print("기존 푸시 설정 유지. 파일 내용 및 키를 변경하지 않았습니다.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
