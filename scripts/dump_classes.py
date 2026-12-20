"""用 androguard 反编译指定类（领克 App 签名相关）。用法: python dump_classes.py <dex> <out_dir> <类名关键字...>"""
import sys, os, time
from androguard.core.dex import DEX
from androguard.core.analysis.analysis import Analysis
from androguard.decompiler.decompiler import DecompilerDAD

dex_path, out_dir = sys.argv[1], sys.argv[2]
keys = sys.argv[3:]
os.makedirs(out_dir, exist_ok=True)

t0 = time.time()
with open(dex_path, "rb") as f:
    raw = f.read()
d = DEX(raw)
print("dex parsed", round(time.time() - t0, 1), "s, classes:", len(d.get_classes()), flush=True)

# 先列出匹配类
matched = [c for c in d.get_classes() if any(k in c.get_name() for k in keys)]
print("matched:", len(matched), flush=True)
for c in matched:
    print("  ", c.get_name(), flush=True)

# 反编译需要 Analysis（调用图/指令），很慢；只对匹配类做
a = Analysis()
a.add(d)
print("analysis done", round(time.time() - t0, 1), "s", flush=True)

for c in matched:
    name = c.get_name().strip("L;").replace("/", ".")
    print("decompiling", name, flush=True)
    try:
        a.get_method_analysis  # noqa
        src = c.get_source_ext(  # type: ignore[attr-defined]
            _decompiler=DecompilerDAD(a, d)
        ) if hasattr(c, "get_source_ext") else None
    except Exception as e:  # noqa
        src = None
        print("  decompile error:", e, flush=True)
    if not src:
        continue
    out = os.path.join(out_dir, name + ".java")
    with open(out, "w", encoding="utf-8", errors="ignore") as f:
        f.write(src)
    print("  ->", out, len(src), flush=True)
print("done", round(time.time() - t0, 1), "s")
