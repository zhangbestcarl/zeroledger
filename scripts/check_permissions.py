#!/usr/bin/env python3
"""断言合并后 Manifest 的权限不超出白名单。

用户已确认：INTERNET 为正式豁免，仅用于高级版购买/授权校验。
其余任何新增权限都会导致 CI 失败。
"""
import sys
import xml.etree.ElementTree as ET

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
ALLOWED = {
    "android.permission.INTERNET",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.USE_BIOMETRIC",
    "android.permission.VIBRATE",
    "android.permission.RECEIVE_BOOT_COMPLETED",
}
FORBIDDEN = {
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_SMS",
    "android.permission.READ_CALL_LOG",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.READ_CONTACTS",
    "android.permission.ACCESS_FINE_LOCATION",
}


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: check_permissions.py <merged-manifest.xml>")
        return 2
    path = sys.argv[1]
    root = ET.parse(path).getroot()
    found = set()
    for node in root.iter("uses-permission"):
        name = node.get(ANDROID_NS + "name")
        if name:
            found.add(name)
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
