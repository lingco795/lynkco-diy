"""mitmdump 抓包插件：只保存领克/吉利系域名的 JSON 流量，顺便记录所有 CONNECT 主机。

用法：
  tools/venv/Scripts/mitmdump.exe -q -s tools/capture_addon.py --listen-port 8080

输出：
  tools/capture/*.json     每个匹配请求一条（含请求头/响应体）
  tools/capture/index.jsonl 索引
  tools/capture/hosts_seen.txt 手机经过代理访问过的所有主机（用于发现新域名）
注意：抓到的文件可能含 token / refreshToken，不要上传或外传，用完删除。
"""
import json
import os
import re
import time

from mitmproxy import ctx, http

BASE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(BASE, "capture")
os.makedirs(OUT, exist_ok=True)

HOST_RE = re.compile(r"(lynkco|lynk|geely|ecarx|galaxy|g-netlink)", re.I)
SKIP_EXT = (
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".ico",
    ".mp4", ".mp3", ".m4a", ".zip", ".apk", ".ttf", ".woff", ".woff2", ".svg",
)


def _safe(s: str) -> str:
    return re.sub(r"[^A-Za-z0-9_.-]", "_", s)[:80]


class Capture:
    def __init__(self):
        self.n = 0
        self.seen_hosts = set()
        self.index = os.path.join(OUT, "index.jsonl")
        self.hosts = os.path.join(OUT, "hosts_seen.txt")

    def _note_host(self, host: str):
        if host and host not in self.seen_hosts:
            self.seen_hosts.add(host)
            with open(self.hosts, "a", encoding="utf-8") as f:
                f.write(host + "\n")

    def http_connect(self, flow: http.HTTPFlow):
        self._note_host(flow.request.host)

    def response(self, flow: http.HTTPFlow):
        req, resp = flow.request, flow.response
        host = req.pretty_host
        self._note_host(host)
        if not HOST_RE.search(host):
            return
        path = req.path.split("?")[0]
        if path.lower().endswith(SKIP_EXT):
            return
        ctype = resp.headers.get("content-type", "")
        if ctype.startswith(("image/", "video/", "audio/", "font/")):
            return
        self.n += 1
        ts = time.strftime("%H%M%S")
        name = f"{ts}_{self.n:03d}_{_safe(host)}_{_safe(path)[:50]}"
        rec = {
            "n": self.n,
            "time": time.strftime("%Y-%m-%d %H:%M:%S"),
            "method": req.method,
            "url": req.pretty_url,
            "status": resp.status_code,
            "req_headers": dict(req.headers),
            "req_body": req.get_text(strict=False),
            "resp_headers": dict(resp.headers),
            "resp_body": resp.get_text(strict=False),
        }
        with open(os.path.join(OUT, name + ".json"), "w", encoding="utf-8") as f:
            json.dump(rec, f, ensure_ascii=False, indent=2)
        with open(self.index, "a", encoding="utf-8") as f:
            f.write(json.dumps({
                "n": self.n, "time": rec["time"], "method": req.method,
                "url": req.pretty_url, "status": resp.status_code,
                "file": name + ".json",
            }, ensure_ascii=False) + "\n")
        ctx.log.info(f"[capture] {req.method} {resp.status_code} {req.pretty_url}")


addons = [Capture()]
