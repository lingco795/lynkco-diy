#!/usr/bin/env python3
"""领克 GRIC 车联网最小客户端原型（只读）。

从 tools/capture/ 里最近一条真实抓包中读取会话凭据（JWT、deviceId、车辆上下文头），
自行生成 nonce/timestamp 与 X-SIGNATURE，直接请求吉利云端读取实时车况。

用途：验证「签名器 + 请求头 + token」链路在真实网络下可用，作为后续 Android / PWA
客户端 Repository 层的 Python 参考实现。默认只发只读请求，不会操作车辆。

用法:
    python lynkco_client.py                # 读取并打印实时车况摘要
    python lynkco_client.py --raw out.json # 同时保存完整车况 JSON
    python lynkco_client.py --dry-run      # 只组装请求头并计算签名，不联网

安全: 凭据在运行时从抓包文件读取，不写入本文件；抓包目录含 token，请勿外传。
"""
import argparse
import base64
import glob
import gzip
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.request
import uuid
from datetime import datetime

from verify_signature import GRIC_APP_SECRET, AES_KEY, AES_IV, SIGN_WHITELIST, sign

HERE = os.path.dirname(os.path.abspath(__file__))
CAPTURE = os.path.join(HERE, "capture")
STATUS_URL = ("https://gric-hf-api.geely.com/ms-vehicle-status/api/v2.0/"
              "vehicle/status/latest?latest=&target=new")

# 由客户端自行生成 / 由 HTTP 栈提供，不从抓包复用
GENERATED = {"X-API-SIGNATURE-NONCE", "X-TIMESTAMP", "X-SIGNATURE"}
NETWORK = {"Host", "Connection", "Accept-Encoding", "User-Agent", "Content-Length"}


def load_credentials():
    """读取会话凭据：优先 Android 工程 assets/session.json（可被 token_renew.py 更新），
    否则取最近一次车况抓包的请求头。"""
    session_file = os.path.abspath(
        os.path.join(HERE, "..", "LynkCoApp", "app", "src", "main", "assets", "session.json")
    )
    if os.path.exists(session_file):
        try:
            s = json.load(open(session_file, encoding="utf-8"))
            h = {k: v for k, v in s["headers"].items()
                 if k.upper() not in GENERATED and k not in NETWORK}
            if h.get("AUTHORIZATION"):
                return h, "assets/session.json"
        except Exception:
            pass
    files = sorted(
        glob.glob(os.path.join(CAPTURE, "*vehicle_status_latest*.json")),
        key=lambda f: int(os.path.basename(f).split("_")[1]),
    )
    if not files:
        raise RuntimeError("未找到车况抓包样本，请检查 tools/capture/")
    d = json.load(open(files[-1], encoding="utf-8"))
    h = {k: v for k, v in d["req_headers"].items()
         if k.upper() not in GENERATED and k not in NETWORK}
    return h, os.path.basename(files[-1])


def aes_encrypt_vin(vin: str) -> str:
    """AES/CBC/PKCS7 + Base64，用于 X-VEHICLE-IDENTIFIER。"""
    from Crypto.Cipher import AES
    pad = 16 - len(vin.encode()) % 16
    data = vin.encode() + bytes([pad]) * pad
    return base64.b64encode(
        AES.new(AES_KEY.encode(), AES.MODE_CBC, AES_IV.encode()).encrypt(data)
    ).decode()


def build_headers(base: dict) -> dict:
    h = dict(base)
    h["X-API-SIGNATURE-NONCE"] = str(uuid.uuid4())
    h["X-TIMESTAMP"] = str(int(time.time() * 1000))
    h["X-SIGNATURE"] = sign("GET", STATUS_URL, h)
    return h


def request(headers: dict) -> dict:
    req = urllib.request.Request(STATUS_URL, headers=headers, method="GET")
    # 显式不走环境代理，直连吉利云
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(req, timeout=20) as resp:
        raw = resp.read()
        if resp.headers.get("Content-Encoding") == "gzip":
            raw = gzip.decompress(raw)
        return {"status": resp.status, "json": json.loads(raw)}


def summarize(data: dict) -> None:
    """按截图首页需要的核心字段打印摘要（字段名已对真实响应核对）。"""
    b = data.get("basic", {})
    r = data.get("runningStatus", {})
    c = data.get("climateStatus", {})
    s = data.get("drivingSafetyStatus", {})
    m = data.get("additionalMaintenanceStatus", {})
    p = b.get("position", {}) or {}
    ts = int(data.get("updateTime", 0))
    age = (time.time() * 1000 - ts) / 60000 if ts else -1
    print("─" * 52)
    print(f"  数据时间     : {datetime.fromtimestamp(ts/1000):%Y-%m-%d %H:%M:%S}  (距今 {age:.1f} 分钟)")
    print(f"  续航/油量    : {b.get('distanceToEmpty')} km / {r.get('fuelLevelPct')}% ({r.get('fuelLevel')} L)")
    print(f"  总里程       : {m.get('odometer')} km  小计 {r.get('tripMeter1')} / {r.get('tripMeter2')} km")
    print(f"  油耗/均速    : {r.get('aveFuelConsumption')} L/100km  /  {r.get('avgSpeed')} km/h")
    print(f"  车内温度     : {c.get('interiorTemp')} °C   PM2.5: {data.get('pollutionStatus',{}).get('interiorPM25Level')}")
    print(f"  引擎/空调    : engine={b.get('engineStatus')}  preClimate={c.get('preClimateActive')}  blower={c.get('airBlowerActive')}")
    print(f"  中控锁/哨兵  : {s.get('centralLockingStatus')}  /  {b.get('strangerModeActive')}")
    print(f"  四门开启     : 主驾{s.get('doorOpenStatusDriver')} 副驾{s.get('doorOpenStatusPassenger')} "
          f"左后{s.get('doorOpenStatusDriverRear')} 右后{s.get('doorOpenStatusPassengerRear')} "
          f"后备箱{s.get('trunkOpenStatus')} 前机盖{s.get('engineHoodOpenStatus')}")
    print(f"  车窗/天窗    : 主驾{c.get('winPosDriver')} 副驾{c.get('winPosPassenger')} "
          f"左后{c.get('winPosDriverRear')} 右后{c.get('winPosPassengerRear')} 天窗{c.get('sunroofPos')}")
    print(f"  四轮胎压 kPa : {m.get('tyreStatusDriver')} / {m.get('tyreStatusPassenger')} / "
          f"{m.get('tyreStatusDriverRear')} / {m.get('tyreStatusPassengerRear')}")
    print(f"  胎温 °C      : {m.get('tyreTempDriver')} / {m.get('tyreTempPassenger')} / "
          f"{m.get('tyreTempDriverRear')} / {m.get('tyreTempPassengerRear')}")
    print(f"  电压/保养    : {m.get('voltage')} V  /  {m.get('daysToService')} 天 · {m.get('distanceToService')} km")
    print(f"  座椅加热/通风: 主驾 {c.get('drvHeatLv')}/{c.get('drvVentDetail')} 副驾 {c.get('passHeatLv')}/{c.get('passVentDetail')}")
    print(f"  坐标         : {p.get('latitude')}, {p.get('longitude')}  (mars={p.get('marsCoordinates')}, trust={p.get('posCanBeTrusted')})")
    print("─" * 52)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", metavar="FILE", help="保存完整车况 JSON")
    ap.add_argument("--dry-run", action="store_true", help="只组装请求头，不联网")
    args = ap.parse_args()

    base, src = load_credentials()
    headers = build_headers(base)
    print(f"凭据来源: {src[:60]}")
    print(f"JWT 摘要: {str(headers.get('AUTHORIZATION',''))[:40]}... (完整值不打印)")
    print(f"nonce   : {headers['X-API-SIGNATURE-NONCE']}")
    print(f"ts      : {headers['X-TIMESTAMP']}")
    print(f"X-SIGNATURE: {headers['X-SIGNATURE']}")

    # 自检：VIN 加密头能由原始车架号复现
    vin = "LSYDEMO00000000001"
    if aes_encrypt_vin(vin) == headers.get("X-VEHICLE-IDENTIFIER"):
        print("VIN 加密  : 复现一致 (AES/CBC/PKCS7)")
    else:
        print("VIN 加密  : 不一致，请检查密钥或 VIN")

    if args.dry_run:
        print("\n[dry-run] 未联网")
        return 0

    print(f"\n请求: GET {STATUS_URL}")
    try:
        r = request(headers)
    except Exception as e:
        print(f"请求失败: {type(e).__name__}: {e}")
        return 1
    print(f"HTTP {r['status']}  code={r['json'].get('code')}  msg={r['json'].get('message')}")
    data = r["json"].get("data")
    if not isinstance(data, dict):
        print("响应无 data:", json.dumps(r["json"], ensure_ascii=False)[:400])
        return 1
    print(f"data 顶层字段: {list(data.keys())}")
    summarize(data)
    if args.raw:
        with open(args.raw, "w", encoding="utf-8") as f:
            json.dump(r["json"], f, ensure_ascii=False, indent=2)
        print(f"完整响应已保存: {args.raw}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
