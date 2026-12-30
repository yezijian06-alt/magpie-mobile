#!/usr/bin/env python3
"""
运行「导入到手机 Agent」纯函数 JVM 自动化测试（无需 Gradle / Android 设备）。

依赖：
  - JDK 17+（javac / java，读 JAVA_HOME 或 PATH）
  - org.json:json:20240303 jar（测试专用，绝不打入 APK）
    优先级：环境变量 JSON_JAR > 用户缓存目录 > Maven Central 自动下载（带 SHA-256 强校验）

用法：
  python scripts/run-tests.py
"""

import hashlib
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JSON_JAR_URL = "https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar"
JSON_JAR_SHA256 = "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"


def log(msg):
    sys.stdout.buffer.write((str(msg) + "\n").encode("utf-8", errors="replace"))
    sys.stdout.flush()


def sha256_file(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def find_tool(name):
    exe = name + (".exe" if os.name == "nt" else "")
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        cand = Path(java_home) / "bin" / exe
        if cand.is_file():
            return str(cand)
    found = shutil.which(exe)
    if found:
        return found
    raise SystemExit(f"找不到 {name}，请设置 JAVA_HOME 指向 JDK 17+")


def ensure_json_jar():
    env_jar = os.environ.get("JSON_JAR")
    candidates = []
    if env_jar:
        candidates.append(Path(env_jar))
    cache_dir = Path.home() / ".cache" / "magpie-pure-tests"
    candidates.append(cache_dir / "json-20240303.jar")
    candidates.append(Path(r"C:\Users\yzj\dev-tools\test-libs\json-20240303.jar"))
    for c in candidates:
        if c.is_file() and sha256_file(c) == JSON_JAR_SHA256:
            return c

    target = cache_dir / "json-20240303.jar"
    target.parent.mkdir(parents=True, exist_ok=True)
    log(f"→ 下载测试依赖 org.json 20240303（仅测试用，不进 APK）: {JSON_JAR_URL}")
    proxy = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy")
    opener = urllib.request.build_opener(
        urllib.request.ProxyHandler({"http": proxy, "https": proxy} if proxy else {})
    )
    with opener.open(JSON_JAR_URL, timeout=60) as resp:
        data = resp.read()
    tmp = target.with_suffix(".jar.tmp")
    tmp.write_bytes(data)
    got = sha256_file(tmp)
    if got != JSON_JAR_SHA256:
        tmp.unlink(missing_ok=True)
        raise SystemExit(f"✗ org.json jar SHA-256 校验失败：{got}")
    tmp.replace(target)
    return target


def main():
    javac = find_tool("javac")
    java = find_tool("java")
    json_jar = ensure_json_jar()
    log(f"✓ org.json jar: {json_jar} (SHA-256 已校验)")

    sources = [
        ROOT / "app/src/main/java/com/magpie/android/AgentModels.java",
        ROOT / "app/src/main/java/com/magpie/android/AgentFormats.java",
        ROOT / "app/src/main/java/com/magpie/android/AgentSpec.java",
        ROOT / "app/src/main/java/com/magpie/android/AgentRegistry.java",
        ROOT / "app/src/main/java/com/magpie/android/GatewayRecoveryPolicy.java",
        ROOT / "tests/java/com/magpie/android/AgentFormatsTest.java",
    ]
    for s in sources:
        if not s.is_file():
            raise SystemExit(f"缺少源码文件：{s}")

    out_dir = ROOT / "build-local-test" / "classes"
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    cmd_compile = [javac, "-J-Duser.language=en", "-encoding", "UTF-8", "-source", "17", "-target", "17",
                   "-cp", str(json_jar), "-d", str(out_dir)] + [str(s) for s in sources]
    log("→ 编译测试源码（UTF-8）")
    cproc = subprocess.run(cmd_compile, capture_output=True)
    if cproc.returncode != 0:
        sys.stderr.buffer.write(cproc.stderr.decode("utf-8", errors="replace").encode("utf-8"))
        raise SystemExit(cproc.returncode)

    log("→ 运行 AgentFormatsTest")
    proc = subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", f"{out_dir}{os.pathsep}{json_jar}",
                           "com.magpie.android.AgentFormatsTest"], capture_output=True)
    text = proc.stdout.decode("utf-8", errors="replace")
    err = proc.stderr.decode("utf-8", errors="replace")
    sys.stdout.buffer.write(text.encode("utf-8"))
    if err.strip():
        sys.stderr.buffer.write(err.encode("utf-8"))

    docs_dir = ROOT / "docs" / "verification"
    docs_dir.mkdir(parents=True, exist_ok=True)
    record = docs_dir / "unit-test-results.txt"
    record.write_text(
        "Command: python scripts/run-tests.py\n"
        f"Exit code: {proc.returncode}\n"
        f"json-20240303.jar SHA-256: {JSON_JAR_SHA256}\n\n"
        + text + ("\n[stderr]\n" + err if err.strip() else ""),
        encoding="utf-8",
    )
    log(f"→ 测试记录已写入 {record.relative_to(ROOT)}")
    sys.exit(proc.returncode)


if __name__ == "__main__":
    main()
