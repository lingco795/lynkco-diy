#!/usr/bin/env python3
"""统一读取签名密钥：优先环境变量，其次仓库根目录的 secrets.properties。

secrets.properties 已被 .gitignore 忽略，不会上传；clone 者请参考
secrets.properties.example 自行创建。这样源码/脚本中不再硬编码任何密钥。
"""
import os

HERE = os.path.dirname(os.path.abspath(__file__))
SECRETS_FILE = os.path.join(HERE, "..", "secrets.properties")

# 占位符值视为「未配置」
_PLACEHOLDERS = {"", "<你的 GRIC APP_SECRET>", "<你的 GRIC AES_KEY>",
                 "<你的 GRIC AES_IV>", "<你的 UAA H5 SECRET>",
                 "<你的 UAA NATIVE SECRET>", "<你的 App 签名 hash>"}


def _load_file() -> dict:
    d = {}
    if os.path.exists(SECRETS_FILE):
        with open(SECRETS_FILE, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                d[k.strip()] = v.strip()
    return d


def get(name: str, required: bool = False) -> str:
    """按 环境变量 > secrets.properties 的顺序取值；required=True 时缺失则抛错。"""
    val = os.environ.get(name) or _load_file().get(name, "")
    if val.strip() in _PLACEHOLDERS:
        val = ""
    if required and not val:
        raise RuntimeError(
            f"缺少密钥 {name}。请设置同名环境变量，或在仓库根目录创建 secrets.properties"
            "（参考 secrets.properties.example）。"
        )
    return val


# 便捷常量（模块加载时读取一次）
GRIC_APP_SECRET = get("GRIC_APP_SECRET")
GRIC_AES_KEY = get("GRIC_AES_KEY")
GRIC_AES_IV = get("GRIC_AES_IV")
UAA_H5_SECRET = get("UAA_H5_SECRET")
UAA_NATIVE_SECRET = get("UAA_NATIVE_SECRET")
UAA_APP_SIGNATURE = get("UAA_APP_SIGNATURE")
