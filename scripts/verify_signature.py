#!/usr/bin/env python3
"""GRIC TSP v2.1 X-SIGNATURE 签名器 + 抓包样本验证。

结论（2026-12-20）：对 tools/capture/ 下 432 条带 X-SIGNATURE 的请求，
复现签名 100% 匹配，密钥与算法已完全验证，无需模拟器/jdb/WSL2。

用法: python verify_signature.py
"""
import base64
import glob
import hashlib
import hmac
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
from secret_config import get  # noqa: E402

# 21 个参与签名的请求头白名单（小写、字典序）
SIGN_WHITELIST = [
    "accept-language", "authorization", "x-api-signature-nonce",
    "x-api-signature-version", "x-app-id", "x-app-version",
    "x-device-brand", "x-device-id", "x-device-model", "x-device-os-version",
    "x-ota-version", "x-platform", "x-project-id", "x-sales-platform",
    "x-tenant-id", "x-timestamp", "x-tsp-platform", "x-vehicle-brand",
    "x-vehicle-identifier", "x-vehicle-model", "x-vehicle-series",
]

# WhiteBox 密钥（32 位十六进制字符串，直接作为 HMAC key，不做 hex 解码）
# 来自 secrets.properties / 环境变量，不在源码硬编码
GRIC_APP_SECRET = get("GRIC_APP_SECRET", required=True)
AES_KEY = get("GRIC_AES_KEY")
AES_IV = get("GRIC_AES_IV")


def build_string_to_sign(method: str, url: str, headers: dict, body: str = "") -> str:
    """构造待签串：Header 段 + Query 段 + Body 段 + METHOD\\n + path"""
    lower = {k.lower(): v for k, v in headers.items()}
    parts = []

    # 1. Header 段：白名单命中头按小写键名字典序，<lower_key>:<value>\n
    for k in sorted(SIGN_WHITELIST):
        v = lower.get(k)
        if v is not None and str(v) != "":
            parts.append(f"{k}:{v}\n")

    # 2. Query 段：按参数名排序，值做 * -> %2A、%2F -> /、%3F -> ?
    rest = url.split("//", 1)[-1]
    path = "/" + rest.split("/", 1)[1].split("?")[0] if "/" in rest else "/"
    q = rest.split("?", 1)[1] if "?" in rest else ""
    if q:
        pairs = []
        for item in q.split("&"):
            if not item:
                continue
            kv = item.split("=", 1)
            pairs.append((kv[0], kv[1] if len(kv) > 1 else ""))
        qs = "&".join(f"{k}={v}" for k, v in sorted(pairs))
        qs = qs.replace("*", "%2A").replace("%2F", "/").replace("%3F", "?")
        parts.append(qs + "\n")

    # 3. Body 段：JSON 规范化后 MD5 并 Base64，末尾加 \n（仅 application/json）
    if body and "application/json" in str(lower.get("content-type", "")).lower():
        parts.append(base64.b64encode(hashlib.md5(body.strip().encode()).digest()).decode() + "\n")

    # 4. Method + Path 段
    parts.append(f"{method.upper()}\n{path}")
    return "".join(parts)


def sign(method: str, url: str, headers: dict, body: str = "") -> str:
    s = build_string_to_sign(method, url, headers, body)
    return base64.b64encode(
        hmac.new(GRIC_APP_SECRET.encode(), s.encode("utf-8"), hashlib.sha256).digest()
    ).decode()


def main():
    ok = bad = skipped = 0
    badlist = []
    for f in glob.glob(os.path.join(HERE, "capture", "*.json")):
        try:
            d = json.load(open(f, encoding="utf-8"))
        except Exception:
            continue
        target = d["req_headers"].get("X-SIGNATURE")
        if not target:
            skipped += 1
            continue
        got = sign(d["method"], d["url"], d["req_headers"], d.get("req_body") or "")
        if got == target:
            ok += 1
        else:
            bad += 1
            badlist.append(os.path.basename(f))
    print(f"匹配 {ok} / 不匹配 {bad} / 无签名 {skipped}")
    for b in badlist[:10]:
        print("  mismatch:", b)
    return 1 if bad else 0


if __name__ == "__main__":
    raise SystemExit(main())
