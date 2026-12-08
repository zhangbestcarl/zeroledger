#!/usr/bin/env python3
"""解开零账导出的 .zlb 加密备份（在你自己的电脑上跑，不需要安装 App）。

格式（与 app/src/main/java/.../data/io/SecureBackup.kt 严格一致）：
  "ZLB1"[4] | salt[16] | iv[12] | iterations[4 大端] | AES-256-GCM 密文+tag

用法：
  python scripts/decrypt_backup.py 备份文件.zlb
  python scripts/decrypt_backup.py 备份文件.zlb -o 账目.csv
  # 口令不写在命令行上更安全（会进 shell 历史），可省略由交互输入
"""
import argparse
import getpass
import os
import struct
import sys

try:
    from cryptography.hazmat.primitives import hashes
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC
except ImportError:
    sys.exit("缺少 cryptography：pip install cryptography")

MAGIC = b"ZLB1"
SALT_LEN, IV_LEN = 16, 12


def decrypt(blob: bytes, password: str) -> bytes:
    if len(blob) < 4 + SALT_LEN + IV_LEN + 4:
        sys.exit("文件太短，不是完整的备份")
    if blob[:4] != MAGIC:
        sys.exit("不是零账的备份文件（magic 不匹配）")
    off = 4
    salt = blob[off:off + SALT_LEN]; off += SALT_LEN
    iv = blob[off:off + IV_LEN]; off += IV_LEN
    (iterations,) = struct.unpack(">I", blob[off:off + 4]); off += 4
    body = blob[off:]

    kdf = PBKDF2HMAC(algorithm=hashes.SHA256(), length=32, salt=salt, iterations=iterations)
    key = kdf.derive(password.encode("utf-8"))
    try:
        return AESGCM(key).decrypt(iv, body, None)
    except Exception:
        sys.exit("解密失败：密码不正确，或文件被改动过（GCM 完整性校验未通过）")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("file", help=".zlb 备份文件")
    ap.add_argument("-o", "--out", default=None, help="输出 CSV 路径")
    ap.add_argument("-p", "--password", default=None, help="口令（省略则交互输入）")
    args = ap.parse_args()

    with open(args.file, "rb") as fh:
        blob = fh.read()

    pw = args.password or getpass.getpass("备份密码: ")
    data = decrypt(blob, pw)

    out = args.out or os.path.splitext(args.file)[0] + ".csv"
    with open(out, "wb") as fh:
        fh.write(data)
    print(f"已解密 {len(data)} 字节 -> {out}")
    print("提示：明文 CSV 已落盘，导出后请自行妥善保管或删除。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
