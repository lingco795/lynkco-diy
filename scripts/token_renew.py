#!/usr/bin/env python3
"""领克 Token 续期工具（UAA + GRIC），用于 session.json 过期前换新 JWT。

背景（见《领克签名密钥链路分析.md》与《领克Token续期方案.md》）：
  - App 直连的是 GRIC 网关，请求头 AUTHORIZATION 为 RS256 JWT，有效期约 7 天。
  - 续期有两条链：
      A. GRIC 刷新：POST gric-api.geely.com/ms-midground-user/api/v1.0/user/auth/refresh/token
         body {"refreshToken": "<gric_refresh_token>"} → 新 accessToken + refreshToken
      B. UAA 链：UAA refreshToken → /auth/login/refresh 换新 UAA token
         → /auth/oauth2/access-code 取 accessCode
         → POST gric-api.../user/auth/get/token 换新 GRIC JWT
  - GRIC 刷新用本仓库 verify_signature.sign（v2.1，已验证）；UAA 网关用 H5 渠道密钥
    （X-Ca-Key 204644386，AliCloud HMAC-SHA256），--selftest 已对线上接口验证通过。

用法：
  python token_renew.py --selftest
  python token_renew.py --uaa-refresh-token <bearer...> --device-id <deviceId> --apply
  python token_renew.py --uaa-token <bearer...> --apply
  python token_renew.py --gric-refresh-token <jwt> --apply

--apply 把新 GRIC JWT 写回 LynkCoApp/app/src/main/assets/session.json 的 AUTHORIZATION。
凭据只在运行时从参数/响应读取，不写入本文件；勿把 refreshToken 留在 shell 历史里。
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from secret_config import get  # noqa: E402
from verify_signature import sign as gric_sign  # noqa: E402

SESSION_FILE = os.path.abspath(
    os.path.join(HERE, "..", "LynkCoApp", "app", "src", "main", "assets", "session.json")
)
UA = "https://app-services.lynkco.com.cn"
GRIC_API = "https://gric-api.geely.com"

# H5 渠道（API_DOCUMENTATION.md §2.1），线上验证通过
# 密钥来自 secrets.properties / 环境变量，不在源码硬编码
H5_KEY = "204644386"
H5_SECRET = get("UAA_H5_SECRET", required=True)

NO_PROXY = urllib.request.build_opener(urllib.request.ProxyHandler({}))


# ───────────────────────── UAA（AliCloud 网关，H5 渠道） ─────────────────────────

def uaa_sign(method: str, path_query: str, content_type: str = "application/json") -> dict:
    """按 API_DOCUMENTATION §2.1 生成 AliCloud 网关签名头。"""
    ts = str(int(time.time() * 1000))
    nonce = str(uuid.uuid4())
    accept = "*/*"
    items = [
        ("X-Ca-Key", H5_KEY),
        ("X-Ca-Nonce", nonce),
        ("X-Ca-Signature-Method", "HmacSHA256"),
        ("X-Ca-Timestamp", ts),
    ]
    lines = [method.upper(), accept, "", content_type, ""]
    lines += [f"{k}:{v}" for k, v in items]
    lines.append(path_query)
    string_to_sign = "\n".join(lines)
    sig = base64.b64encode(
        hmac.new(H5_SECRET.encode(), string_to_sign.encode("utf-8"), hashlib.sha256).digest()
    ).decode()
    return {
        "Accept": accept,
        "Content-Type": content_type,
        "X-Ca-Key": H5_KEY,
        "X-Ca-Nonce": nonce,
        "X-Ca-Signature-Method": "HmacSHA256",
        "X-Ca-Timestamp": ts,
        "X-Ca-Signature": sig,
        "X-Ca-Signature-Headers": "X-Ca-Key,X-Ca-Signature-Method,X-Ca-Nonce,X-Ca-Timestamp",
    }


def uaa_request(method: str, path: str, query: dict = None, token: str = None,
                body: dict = None, extra_headers: dict = None):
    """向 app-services.lynkco.com.cn 发请求；query 按参数名升序拼进待签串。"""
    qs = ""
    if query:
        items = sorted((k, "" if v is None else str(v)) for k, v in query.items())
        qs = "&".join(f"{k}={v}" for k, v in items)
        # 与 urllib 实际编码保持一致：空格/中文转义后参与签名会不一致，调用方传已安全的值
    path_query = path + ("?" + qs if qs else "")
    headers = uaa_sign(method, path_query)
    if token:
        headers["token"] = token
    if extra_headers:
        headers.update(extra_headers)
    data = None
    if body is not None:
        data = json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        headers["Content-Length"] = str(len(data))
    req = urllib.request.Request(UA + path_query, data=data, headers=headers, method=method)
    try:
        with NO_PROXY.open(req, timeout=25) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", "replace")
        raise RuntimeError(f"UAA HTTP {e.code}: {text[:300]}") from None


def uaa_refresh(refresh_token: str, device_id: str) -> dict:
    """§3.7 UAA token 刷新 → data.centerTokenDto。"""
    r = uaa_request(
        "GET", "/auth/login/refresh",
        query={"refreshToken": refresh_token, "deviceId": device_id},
        extra_headers={"OAUTH": "false", "x-requireToken": "false"},
    )
    if r.get("code") != "success":
        raise RuntimeError(f"UAA 刷新失败: {json.dumps(r, ensure_ascii=False)[:300]}")
    dto = (r.get("data") or {}).get("centerTokenDto") or {}
    if not dto.get("token"):
        raise RuntimeError(f"UAA 刷新响应缺少 token: {json.dumps(r, ensure_ascii=False)[:300]}")
    return dto


def uaa_access_code(uaa_token: str) -> str:
    """§3.8 用 UAA token 换 OAuth2 accessCode。"""
    r = uaa_request(
        "GET", "/auth/oauth2/access-code",
        query={"scope": "openid", "state": "vehiclenet"}, token=uaa_token,
    )
    code = (r.get("data") or {}).get("accessCode")
    if r.get("code") != "success" or not code:
        raise RuntimeError(f"获取 accessCode 失败: {json.dumps(r, ensure_ascii=False)[:300]}")
    return code


# ───────────────────────── GRIC（v2.1 签名，复用 verify_signature） ─────────────────────────

def _base_gric_headers(session_headers: dict) -> dict:
    """只保留设备/应用头，去掉车辆上下文头与 AUTHORIZATION（换票接口不需要）。"""
    drop = {"AUTHORIZATION", "X-VEHICLE-IDENTIFIER", "X-VEHICLE-BRAND",
            "X-VEHICLE-SERIES", "X-TSP-PLATFORM"}
    h = {k: v for k, v in session_headers.items() if k.upper() not in drop}
    h.setdefault("ACCEPT", "application/json; charset=UTF-8")
    h["Content-Type"] = "application/json; charset=UTF-8"
    return h


def gric_post(path: str, body: dict, session_headers: dict) -> dict:
    url = GRIC_API + path
    payload = json.dumps(body, ensure_ascii=False, separators=(",", ":"))
    h = _base_gric_headers(session_headers)
    h["X-API-SIGNATURE-NONCE"] = str(uuid.uuid4())
    h["X-TIMESTAMP"] = str(int(time.time() * 1000))
    h["X-SIGNATURE"] = gric_sign("POST", url, h, payload)
    req = urllib.request.Request(url, data=payload.encode("utf-8"), headers=h, method="POST")
    try:
        with NO_PROXY.open(req, timeout=25) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", "replace")
        raise RuntimeError(f"GRIC HTTP {e.code}: {text[:300]}") from None


def _gric_pick_tokens(r: dict) -> dict:
    if str(r.get("code")) != "0":
        raise RuntimeError(f"GRIC 换票失败: {json.dumps(r, ensure_ascii=False)[:300]}")
    d = r.get("data") or {}
    if not d.get("accessToken"):
        raise RuntimeError(f"GRIC 响应缺少 accessToken: {json.dumps(r, ensure_ascii=False)[:300]}")
    return {
        "accessToken": d.get("accessToken"),
        "refreshToken": d.get("refreshToken"),
        "accessExpiresTimestamp": d.get("accessExpiresTimestamp"),
        "refreshExpiresTimestamp": d.get("refreshExpiresTimestamp"),
    }


def gric_token_by_access_code(access_code: str, session_headers: dict) -> dict:
    """§3.9 accessCode → GRIC JWT。"""
    r = gric_post("/ms-midground-user/api/v1.0/user/auth/get/token",
                  {"authCode": access_code, "identityType": "1"}, session_headers)
    return _gric_pick_tokens(r)


def gric_refresh(refresh_token: str, session_headers: dict) -> dict:
    """§3.10 GRIC refreshToken → 新 JWT。"""
    r = gric_post("/ms-midground-user/api/v1.0/user/auth/refresh/token",
                  {"refreshToken": refresh_token}, session_headers)
    return _gric_pick_tokens(r)


# ───────────────────────── 落盘与自检 ─────────────────────────

def load_session() -> dict:
    return json.load(open(SESSION_FILE, encoding="utf-8"))


def apply_access_token(access_token: str) -> None:
    s = load_session()
    s["headers"]["AUTHORIZATION"] = access_token
    with open(SESSION_FILE, "w", encoding="utf-8") as f:
        json.dump(s, f, ensure_ascii=False, indent=2)
    safe = access_token[:36] + "..." if len(access_token) > 40 else access_token
    print(f"[apply] session.json AUTHORIZATION 已更新: {safe}")


def jwt_exp(token: str) -> int:
    try:
        p = token.split(".")[1]
        p += "=" * (-len(p) % 4)
        return int(json.loads(base64.urlsafe_b64decode(p)).get("exp", 0))
    except Exception:
        return 0


def describe(label: str, token: str) -> None:
    exp = jwt_exp(token)
    if exp:
        exp_s = exp / 1000 if exp > 1e11 else exp
        print(f"  {label}: exp={time.strftime('%Y-%m-%d %H:%M:%S', time.localtime(exp_s))}")


def save_tokens(note: str, **kv) -> None:
    path = os.path.join(HERE, "tokens.json")
    old = {}
    if os.path.exists(path):
        try:
            old = json.load(open(path, encoding="utf-8"))
        except Exception:
            old = {}
    old.update({k: v for k, v in kv.items() if v})
    old["updatedAt"] = time.strftime("%Y-%m-%d %H:%M:%S")
    old["note"] = note
    with open(path, "w", encoding="utf-8") as f:
        json.dump(old, f, ensure_ascii=False, indent=2)
    print(f"[tokens] 已写入 {path}（敏感，勿外传）")


def selftest() -> int:
    r = uaa_request("GET", "/auth/v1/security/config", query={"type": "GEE_TEST_V4"},
                    extra_headers={"tenantId": "569001643002"})
    ok = r.get("code") == "success" and (r.get("data") or {}).get("captchaId")
    print("UAA H5 签名自检:", "PASS" if ok else "FAIL", "|", json.dumps(r.get("data", {}), ensure_ascii=False)[:120])

    # GRIC 签名自检：用假 authCode 调 get/token，应返回业务错误（而不是签名/HTTP 错误）
    try:
        s = load_session()
        r2 = gric_post("/ms-midground-user/api/v1.0/user/auth/get/token",
                       {"authCode": "selftest-not-a-real-code", "identityType": "1"}, s["headers"])
        passed = str(r2.get("code")) != "0" and "sign" not in json.dumps(r2).lower()
        print("GRIC 签名自检:", "PASS" if passed else "CHECK", "|", json.dumps(r2, ensure_ascii=False)[:160])
    except Exception as e:
        print("GRIC 签名自检: ERROR |", e)
    return 0 if ok else 1


def main() -> int:
    ap = argparse.ArgumentParser(description="领克 Token 续期（UAA / GRIC）")
    ap.add_argument("--selftest", action="store_true", help="对线上接口验证两套签名")
    ap.add_argument("--uaa-refresh-token", help="UAA refreshToken（bearer...），走 §3.7 → §3.8 → §3.9")
    ap.add_argument("--device-id", help="与 UAA refreshToken 配对的 deviceId")
    ap.add_argument("--uaa-token", help="已有有效 UAA token（bearer...），只走 §3.8 → §3.9")
    ap.add_argument("--gric-refresh-token", help="GRIC refreshToken（JWT），走 §3.10")
    ap.add_argument("--apply", action="store_true", help="把新 GRIC JWT 写回 session.json")
    args = ap.parse_args()

    if args.selftest:
        return selftest()
    session = load_session()
    try:
        if args.uaa_refresh_token:
            if not args.device_id:
                raise SystemExit("--uaa-refresh-token 需要同时给 --device-id")
            dto = uaa_refresh(args.uaa_refresh_token, args.device_id)
            describe("UAA token", dto["token"])
            print("  UAA refreshToken:", "新" if dto.get("refreshToken") != args.uaa_refresh_token else "沿用")
            save_tokens("uaa_refresh", uaaToken=dto["token"], uaaRefreshToken=dto.get("refreshToken"),
                        deviceId=args.device_id)
            code = uaa_access_code(dto["token"])
            tok = gric_token_by_access_code(code, session["headers"])
        elif args.uaa_token:
            code = uaa_access_code(args.uaa_token)
            tok = gric_token_by_access_code(code, session["headers"])
        elif args.gric_refresh_token:
            tok = gric_refresh(args.gric_refresh_token, session["headers"])
        else:
            ap.print_help()
            return 0

        describe("GRIC accessToken", tok["accessToken"])
        if tok.get("accessExpiresTimestamp"):
            print("  accessExpiresTimestamp:", tok["accessExpiresTimestamp"])
        print("  GRIC refreshToken:", "有" if tok.get("refreshToken") else "无")
        save_tokens("gric", gricAccessToken=tok["accessToken"],
                    gricRefreshToken=tok.get("refreshToken"))
        if args.apply:
            apply_access_token(tok["accessToken"])
        else:
            print("[提示] 未加 --apply，未写回 session.json")
        return 0
    except SystemExit:
        raise
    except Exception as e:
        print("失败:", e)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
