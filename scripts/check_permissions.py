#!/usr/bin/env python3
"""断言合并后 Manifest 的权限不超出白名单。

产品决策：全功能免费、完全离线。因此 INTERNET 已从"豁免"转为"禁止"——
它一旦被任何依赖重新注入，构建即失败，而不是等到隐私政策对不上才发现。
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
# 应用自身的包名前缀。AGP 会为 processFlavor 生成 <applicationId>.<flavor> 的
# 签名级权限（DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION），这类自有权限
# 不对外索取任何东西，不属于需要审计的系统权限。
APP_NAMESPACE = "com.autoledger.zeroledger"
# 应用自身声明的权限 + 依赖库自动注入的权限（库没法不带，属于必要项）
ALLOWED = {
    # 应用自身声明：只用真在用的两个
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    # WorkManager 注入
    "android.permission.WAKE_LOCK",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.ACCESS_NETWORK_STATE",
}
FORBIDDEN = {
    # 离线承诺：这条最硬，回归即失败
    "android.permission.INTERNET",
    # 无支付/广告，回归即失败
    "com.android.vending.BILLING",
    "com.google.android.gms.permission.AD_ID",
    # 声明了却没用（曾声明过 USE_BIOMETRIC / VIBRATE，代码里从未调用，已删）
    "android.permission.USE_BIOMETRIC",
    "android.permission.VIBRATE",
    # 隐私边界
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_SMS",
    "android.permission.READ_CALL_LOG",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.READ_CONTACTS",
    "android.permission.ACCESS_FINE_LOCATION",
}


def resolve_manifest(argv_path: str) -> str:
    """定位合并后的 Manifest。

    AGP 各版本的 intermediates 目录名不一致（merged_manifest /
    merged_manifests / packaged_manifests），CI 里写死的路径可能已失效。
    给定路径不存在时，按变体名在 intermediates 下回退搜索，
    优先选真正打进 APK 的 packaged_manifests。
    """
    if os.path.exists(argv_path):
        return argv_path

    variant = None
    for part in re.split(r"[\\/]", argv_path):
        if re.fullmatch(r"[A-Za-z]+(Debug|Release)", part):
            variant = part
    if variant is None:
        return argv_path

    hits = [
        p
        for p in glob.glob(os.path.join("app", "build", "intermediates", "**", "AndroidManifest.xml"),
                           recursive=True)
        if "/" + variant + "/" in p.replace("\\", "/")
    ]
    for marker in ("packaged_manifests", "merged_manifests", "merged_manifest"):
        for p in hits:
            if marker in p.replace("\\", "/"):
                print("resolved manifest:", p)
                return p
    if hits:
        print("resolved manifest (fallback):", hits[0])
        return hits[0]
    return argv_path


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: check_permissions.py <merged-manifest.xml>")
        return 2
    path = resolve_manifest(sys.argv[1])
    if not os.path.exists(path):
        print("FAIL: manifest not found:", path)
        return 2
    root = ET.parse(path).getroot()
    found = set()
    for node in root.iter("uses-permission"):
        name = node.get(ANDROID_NS + "name")
        if name:
            found.add(name)
    own = {p for p in found if p.startswith(APP_NAMESPACE)}
    found -= own
    if own:
        print("self-declared permissions (ignored):", sorted(own))
    extra = found - ALLOWED
    banned = found & FORBIDDEN
    if extra or banned:
        print("FAIL: unexpected permissions")
        if extra:
            print("  not in whitelist:", sorted(extra))
        if banned:
            print("  explicitly forbidden:", sorted(banned))
        return 1
    print("OK: permissions =", sorted(found))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
