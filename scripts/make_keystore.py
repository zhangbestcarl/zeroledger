#!/usr/bin/env python3
"""生成零账的 release 签名密钥（PKCS12），无需本机安装 JDK。

为什么用 PKCS12 而不是 JKS：JKS 只有 keytool 能写，而 PKCS12 是标准容器，
Python 的 cryptography 库就能生成，Android 的 apksigner / AGP 也完整支持。

产出（默认 keys/ 目录，该目录不应提交到仓库）：
  zeroledger-release.p12  签名密钥本体
  keystore.base64.txt      可直接粘进 GitHub Secret 的单行 base64
  credentials.txt          口令与指纹（自行妥善保管后删除）

用法：
  python scripts/make_keystore.py                    # 随机口令
  python scripts/make_keystore.py --password 你的口令  # 指定口令
  python scripts/make_keystore.py --verify           # 只校验已有 keystore
"""
import argparse
import base64
import datetime
import hashlib
import os
import secrets
import string
import sys

try:
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.hazmat.primitives.serialization import pkcs12
    from cryptography.x509.oid import NameOID
except ImportError:
    sys.exit("缺少 cryptography：pip install cryptography")

REPO_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_DIR = os.path.join(REPO_DIR, "keys")
KEY_FILE = "zeroledger-release.p12"


def random_password(length: int = 28) -> str:
    # 去掉易混淆字符，方便手抄到 Secrets 界面
    alphabet = string.ascii_letters + string.digits + "!@#%^*-_=+"
    return "".join(secrets.choice(alphabet) for _ in range(length))


def build_key(alias: str, password: str, out_dir: str) -> str:
    key = rsa.generate_private_key(public_exponent=65537, key_size=4096)
    subject = issuer = x509.Name([
        x509.NameAttribute(NameOID.COMMON_NAME, "ZeroLedger Release"),
        x509.NameAttribute(NameOID.ORGANIZATION_NAME, "ZeroLedger"),
        x509.NameAttribute(NameOID.COUNTRY_NAME, "CN"),
    ])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (
        x509.CertificateBuilder()
        .subject_name(subject)
        .issuer_name(issuer)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=365 * 25))
        .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
        .sign(key, hashes.SHA256())
    )

    # PKCS12 里 friendlyName 就是 keyAlias，必须与 ANDROID_KEY_ALIAS 一致
    blob = pkcs12.serialize_key_and_certificates(
        name=alias.encode("utf-8"),
        key=key,
        cert=cert,
        cas=None,
        encryption_algorithm=serialization.BestAvailableEncryption(password.encode("utf-8")),
    )

    path = os.path.join(out_dir, KEY_FILE)
    with open(path, "wb") as fh:
        fh.write(blob)

    fp256 = hashlib.sha256(cert.public_bytes(serialization.Encoding.DER)).hexdigest().upper()
    fp256 = ":".join(fp256[i:i + 2] for i in range(0, len(fp256), 2))
    return path, fp256


def write_outputs(out_dir: str, path: str, alias: str, password: str, fp256: str) -> None:
    with open(path, "rb") as fh:
        b64 = base64.b64encode(fh.read()).decode("ascii")
    with open(os.path.join(out_dir, "keystore.base64.txt"), "w", encoding="utf-8") as fh:
        fh.write(b64)

    creds = f"""零账 release 签名材料（请立即转入密码管理器，然后删除本文件）

keystore 文件 : {path}
keystore 类型 : PKCS12
别名 keyAlias : {alias}
口令          : {password}
证书 SHA-256  : {fp256}

GitHub Secrets（名字必须完全一致）：
  ANDROID_KEYSTORE_BASE64  <- keystore.base64.txt 的全部内容（单行）
  ANDROID_KEYSTORE_PASSWORD <- {password}
  ANDROID_KEY_ALIAS         <- {alias}
  ANDROID_KEY_PASSWORD      <- {password}   （PKCS12 中密钥与库同口令）
  ANDROID_KEYSTORE_TYPE     <- PKCS12

注意：这个密钥一旦丢失，已上架的应用将无法再发更新（Play 要求同签名）。
      不要放进仓库，不要上传网盘，不要交给任何第三方。
"""
    cred_path = os.path.join(out_dir, "credentials.txt")
    with open(cred_path, "w", encoding="utf-8") as fh:
        fh.write(creds)
    print("口令与指纹已写入:", cred_path)


def verify(path: str, password: str) -> None:
    with open(path, "rb") as fh:
        blob = fh.read()
    key, cert, _ = pkcs12.load_key_and_certificates(blob, password.encode("utf-8"))
    if key is None or cert is None:
        sys.exit("校验失败：keystore 为空或不完整")
    print("校验通过：RSA", key.key_size, "位；证书 CN =",
          cert.subject.get_attributes_for_oid(NameOID.COMMON_NAME)[0].value)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=DEFAULT_DIR, help="输出目录（默认 keys/）")
    ap.add_argument("--alias", default="zeroledger", help="密钥别名")
    ap.add_argument("--password", default=None, help="口令；缺省则随机生成")
    ap.add_argument("--verify", action="store_true", help="只校验已有 keystore")
    args = ap.parse_args()

    path = os.path.join(args.out, KEY_FILE)

    if args.verify:
        if not os.path.exists(path):
            sys.exit(f"找不到 {path}")
        if not args.password:
            sys.exit("校验需要 --password")
        verify(path, args.password)
        return 0

    if os.path.exists(path):
        sys.exit(f"{path} 已存在。签名密钥不可随意更换（换了就无法覆盖安装老版本），"
                 "确认要重新生成请先手动备份并删除它。")

    os.makedirs(args.out, exist_ok=True)
    password = args.password or random_password()
    path, fp256 = build_key(args.alias, password, args.out)
    write_outputs(args.out, path, args.alias, password, fp256)

    print("生成完成:", path)
    print("证书 SHA-256:", fp256)
    print("base64 已写入:", os.path.join(args.out, "keystore.base64.txt"))
    print("\n下一步：把这 5 个值填进 GitHub Secrets，详见 docs/RELEASE_SIGNING.md")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
