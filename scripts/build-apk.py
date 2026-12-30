#!/usr/bin/env python3
"""
Magpie 纯净版跨平台构建脚本（无 Gradle / Perl 依赖）。

流程：aapt2 compile → aapt2 link → javac (UTF-8) → d8 (@argfile) → 打包内核与资源
      → zipalign → apksigner（v1+v2）→ 变体自检 + 内核固定哈希 + 签名证书指纹校验。

必需环境：
  - JDK 17（JAVA_HOME 指向 JDK 根目录，或将 javac/java/keytool 放入 PATH）
  - Android SDK：build-tools 34.0.0（BUILD_TOOLS_VERSION 可覆盖）、platforms android-34 或 android-30
    ANDROID_SDK 或 ANDROID_HOME 指定 SDK 根目录

可选环境变量：
  VERSION_NAME       默认 1.0.0
  VERSION_CODE       默认 10000
  APP_ID             默认 com.magpie.pure（与原版 com.magpie.android 并存）
  LABEL              签名证书 CN，默认 MagpiePure
  TARGET_SDK         默认 28（保留私有目录 exec 能力；与上游完整版一致）
  KEYSTORE           独立签名密钥库路径（默认 build-local/pure.keystore，首次自动生成，绝不提交仓库）
  KS_PASS            密钥库密码（未设置时生成随机密码并写入 build-local/keystore.properties，不入库）
  KEY_ALIAS          密钥别名（默认 purekey）
  EXPECTED_CERT_SHA256 期望的签名证书 SHA-256（若指定则强校验）
  SKIP_KERNEL=1      打轻量包（不含内核，仅用于已有内核的场景调试）
  BUNDLE_BUN=1       打内置 bun 变体（放 lib/arm64-v8a/libmagpie.so 与 libmagpiebun.so，targetSdk 34）

输出：dist/Magpie-Mobile-v<VERSION_NAME>[-shell|-bun].apk
"""

import glob
import hashlib
import os
import re
import secrets
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
BUILD_DIR = os.path.join(ROOT, "build-local")


def log(msg):
    sys.stdout.buffer.write((str(msg) + "\n").encode("utf-8", errors="replace"))
    sys.stdout.flush()


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            b = f.read(1 << 20)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def find_java_tool(name):
    exe = name + (".exe" if os.name == "nt" else "")
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        cand = os.path.join(java_home, "bin", exe)
        if os.path.isfile(cand):
            return cand
    found = shutil.which(exe)
    if found:
        return found
    raise SystemExit(f"找不到 {exe}，请设置 JAVA_HOME 指向 JDK 17")


JAVA = find_java_tool("java")
JAVAC = find_java_tool("javac")
KEYTOOL = find_java_tool("keytool")

JAVA_ENV = dict(os.environ)
JAVA_ENV["JAVA_TOOL_OPTIONS"] = "-Duser.language=en -Duser.country=US -Dfile.encoding=UTF-8"


def run(cmd, env=None):
    p = subprocess.run(cmd, capture_output=True, env=env or JAVA_ENV)
    out = (p.stdout or b"").decode("utf-8", errors="replace")
    err = (p.stderr or b"").decode("utf-8", errors="replace")
    if p.returncode != 0:
        sys.stdout.buffer.write((out + "\n" + err).encode("utf-8", errors="replace"))
        raise SystemExit(f"命令执行失败（退出码 {p.returncode}）：{cmd[0]}")
    return out, err


def load_or_create_keystore(ks_path, alias, label, ks_pass_env):
    props_path = os.path.join(BUILD_DIR, "keystore.properties")
    saved = {}
    if os.path.isfile(props_path):
        for ln in open(props_path, encoding="utf-8"):
            if "=" in ln and not ln.startswith("#"):
                k, v = ln.rstrip("\n").split("=", 1)
                saved[k] = v
    ks_pass = ks_pass_env or saved.get("storePassword")
    key_pass = saved.get("keyPassword") or ks_pass
    alias = os.environ.get("KEY_ALIAS") or saved.get("keyAlias") or alias
    default_ks = os.path.join(BUILD_DIR, "pure.keystore")
    if not os.path.isfile(ks_path):
        if not ks_pass:
            ks_pass = secrets.token_hex(12)
            key_pass = ks_pass
        os.makedirs(os.path.dirname(os.path.abspath(ks_path)), exist_ok=True)
        run([
            KEYTOOL, "-genkeypair", "-keystore", ks_path, "-storetype", "PKCS12",
            "-storepass", ks_pass, "-keypass", key_pass, "-alias", alias,
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
            "-dname", f"CN={label},O=MagpiePure Independent Build,C=CN",
        ], env=dict(JAVA_ENV, JAVA_TOOL_OPTIONS=""))
        if os.path.abspath(ks_path) == os.path.abspath(default_ks):
            open(props_path, "w", encoding="utf-8").write(
                f"storePassword={ks_pass}\nkeyPassword={key_pass}\nkeyAlias={alias}\n")
            log(f"→ 已生成独立本地签名密钥库：{ks_path}（build-local 已 gitignore，不入库）")
    if not ks_pass:
        raise SystemExit("使用自定义 KEYSTORE 时必须通过环境变量 KS_PASS 提供密码")
    return ks_pass, key_pass, alias


def cert_sha256_from_apk(apk):
    out, err = run([JAVA, "-jar", os.path.join(BT, "lib", "apksigner.jar"),
                    "verify", "--print-certs", apk],
                   env=dict(JAVA_ENV, JAVA_TOOL_OPTIONS=""))
    m = re.search(r"Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", out + err)
    if not m:
        raise SystemExit("无法从 APK 读取签名证书 SHA-256：" + out + err)
    return m.group(1).lower()


SDK = (os.environ.get("ANDROID_SDK") or os.environ.get("ANDROID_HOME") or "").rstrip("/\\")
if not SDK:
    raise SystemExit("请设置 ANDROID_SDK（或 ANDROID_HOME）指向 Android SDK 目录")
BT_VER = os.environ.get("BUILD_TOOLS_VERSION", "34.0.0")
BT = os.path.join(SDK, "build-tools", BT_VER)
if not os.path.isfile(os.path.join(BT, "lib", "d8.jar")):
    raise SystemExit(f"找不到 build-tools {BT_VER}（缺 lib/d8.jar）：{BT}")

VERSION_NAME = os.environ.get("VERSION_NAME", "1.0.0")
VERSION_CODE = int(os.environ.get("VERSION_CODE", "10000"))
APP_ID = os.environ.get("APP_ID", "com.magpie.pure")
LABEL = os.environ.get("LABEL", "MagpiePure")
BUNDLE_BUN = os.environ.get("BUNDLE_BUN", "0") == "1"
SKIP_KERNEL = os.environ.get("SKIP_KERNEL", "0") == "1"
if BUNDLE_BUN and SKIP_KERNEL:
    raise SystemExit("BUNDLE_BUN=1 与 SKIP_KERNEL=1 互斥")
TARGET_SDK = int(os.environ.get("TARGET_SDK", "34" if BUNDLE_BUN else "28"))

android_jar = os.path.join(SDK, "platforms", f"android-{max(TARGET_SDK, 34)}", "android.jar")
if not os.path.isfile(android_jar):
    android_jar = os.path.join(SDK, "platforms", "android-30", "android.jar")
if not os.path.isfile(android_jar):
    raise SystemExit("找不到 platforms/android-34 或 android-30 的 android.jar")

KS_PASS = os.environ.get("KS_PASS")
KEYSTORE = os.environ.get("KEYSTORE") or os.path.join(BUILD_DIR, "pure.keystore")
KEY_ALIAS = os.environ.get("KEY_ALIAS", "purekey")

if os.path.exists(BUILD_DIR):
    for item in os.listdir(BUILD_DIR):
        if item in ("pure.keystore", "keystore.properties"):
            continue
        p = os.path.join(BUILD_DIR, item)
        if os.path.isdir(p):
            shutil.rmtree(p)
        else:
            os.remove(p)
os.makedirs(BUILD_DIR, exist_ok=True)

for sub in ("gen", "classes", "dex"):
    os.makedirs(os.path.join(BUILD_DIR, sub), exist_ok=True)

log(f"→ 变体配置：APP_ID={APP_ID} version={VERSION_NAME}({VERSION_CODE}) targetSdk={TARGET_SDK} BUNDLE_BUN={int(BUNDLE_BUN)} SKIP_KERNEL={int(SKIP_KERNEL)}")
log("→ 内核固定哈希校验（scripts/pinned-hashes.txt）")
pinned_path = os.path.join(ROOT, "scripts/pinned-hashes.txt")
if os.path.isfile(pinned_path):
    for ln in open(pinned_path, encoding="utf-8"):
        ln = ln.strip()
        if not ln or ln.startswith("#"):
            continue
        want, rel = ln.split(None, 1)
        rel = rel.strip()
        if rel == "bun":
            real = os.environ.get("BUN_BIN", "")
        else:
            real = os.path.join(ROOT, rel)
        if real and os.path.isfile(real):
            got = sha256_file(real)
            if got != want:
                raise SystemExit(f"✗ 二进制哈希不符：{rel}\n  期望 {want}\n  实际 {got}")
            log(f"  ✓ 哈希一致：{rel}")

manifest_src = os.path.join(ROOT, "app/src/main/AndroidManifest.xml")
manifest_build = os.path.join(BUILD_DIR, "AndroidManifest.xml")
mtxt = open(manifest_src, encoding="utf-8").read()
mtxt = mtxt.replace("<manifest ", f'<manifest package="{APP_ID}" ', 1)
# 原工程靠 Gradle Manifest 合并替换 ${applicationId}；本脚本不走 Gradle，必须在此显式展开，
# 否则 FileProvider / ShizukuProvider / ExportFileProvider 的 authorities 会变成字面量 "${applicationId}.xxx" 而失效！
mtxt = mtxt.replace("${applicationId}", APP_ID)
if "${" in mtxt:
    raise SystemExit("✗ AndroidManifest.xml 仍含有未展开的 ${...} 占位符")
# Java 源码与资源 R 包名为 com.magpie.android；applicationId 独立为 com.magpie.pure 时，
# Manifest 中 ".Foo" 相对类名必须展开为 com.magpie.android.Foo，否则会解析到 com.magpie.pure.Foo。
mtxt = re.sub(r'android:name="\.([A-Za-z0-9_$.]+)"',
              r'android:name="com.magpie.android.\1"', mtxt)
if TARGET_SDK < 34:
    mtxt = mtxt.replace('android:foregroundServiceType="specialUse"', "")
    mtxt = re.sub(r'<property\s+android:name="android\.app\.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"\s+android:value="[^"]*"\s*/>', "", mtxt)
open(manifest_build, "w", encoding="utf-8", newline="\n").write(mtxt)

aapt2 = os.path.join(BT, "aapt2.exe" if os.name == "nt" else "aapt2")
log("→ aapt2 compile")
run([aapt2, "compile", "--dir", os.path.join(ROOT, "app/src/main/res"), "-o", os.path.join(BUILD_DIR, "res.zip")])
log("→ aapt2 link")
run([aapt2, "link", "-I", android_jar, "--manifest", manifest_build,
     "-o", os.path.join(BUILD_DIR, "base.apk"), "--java", os.path.join(BUILD_DIR, "gen"),
     "--custom-package", "com.magpie.android",
     "-R", os.path.join(BUILD_DIR, "res.zip"), "--min-sdk-version", "24",
     "--target-sdk-version", str(TARGET_SDK), "--version-code", str(VERSION_CODE),
     "--version-name", VERSION_NAME, "--auto-add-overlay"])

log("→ javac -encoding UTF-8")
bootcp = os.path.join(BT, "core-lambda-stubs.jar")
boot_entries = [android_jar] + ([bootcp] if os.path.isfile(bootcp) else [])
libs_cp = os.pathsep.join(glob.glob(os.path.join(ROOT, "app/libs/*.jar")))
sources = glob.glob(os.path.join(BUILD_DIR, "gen", "**", "*.java"), recursive=True)
sources += glob.glob(os.path.join(ROOT, "app/src/main/java/**/*.java"), recursive=True)
run([JAVAC, "-encoding", "UTF-8", "-nowarn", "-Xlint:-options", "-source", "8", "-target", "8",
     "-bootclasspath", os.pathsep.join(boot_entries), "-classpath", libs_cp,
     "-d", os.path.join(BUILD_DIR, "classes")] + sources)

log("→ d8")
class_files = glob.glob(os.path.join(BUILD_DIR, "classes", "**", "*.class"), recursive=True)
jar_files = glob.glob(os.path.join(ROOT, "app/libs/*.jar"))
argfile = os.path.join(BUILD_DIR, "d8-inputs.txt")
with open(argfile, "w", encoding="utf-8") as f:
    for p in class_files + jar_files:
        f.write(p + "\n")
run([JAVA, "-cp", os.path.join(BT, "lib", "d8.jar"), "com.android.tools.r8.D8",
     "--release", "--min-api", "24", "--lib", android_jar,
     "--output", os.path.join(BUILD_DIR, "dex"), "@" + argfile])

log("→ 组装 APK（assets、JNI、内核）")
base_apk = os.path.join(BUILD_DIR, "base.apk")
unsigned = os.path.join(BUILD_DIR, "unsigned.apk")
dt = (2026, 1, 1, 0, 0, 0)
assets_dir = os.path.join(ROOT, "app/src/main/assets")
with zipfile.ZipFile(base_apk) as zin, zipfile.ZipFile(unsigned, "w") as zout:
    for info in zin.infolist():
        zi = zipfile.ZipInfo(info.filename, date_time=dt)
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        zout.writestr(zi, zin.read(info.filename))
    dex_path = os.path.join(BUILD_DIR, "dex", "classes.dex")
    zout.write(dex_path, "classes.dex", compress_type=zipfile.ZIP_DEFLATED)
    for r, _, files in os.walk(assets_dir):
        for fn in sorted(files):
            full = os.path.join(r, fn)
            rel = "assets/" + os.path.relpath(full, assets_dir).replace("\\", "/")
            if rel.startswith("assets/bin/"):
                continue
            zi = zipfile.ZipInfo(rel, date_time=dt)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            with open(full, "rb") as fh, zout.open(zi, "w") as dst:
                shutil.copyfileobj(fh, dst, 1 << 20)
    jni_root = os.path.join(ROOT, "app/libs/spake2-jni")
    if os.path.isdir(jni_root):
        for abi in sorted(os.listdir(jni_root)):
            so = os.path.join(jni_root, abi, "libspake2.so")
            if os.path.isfile(so):
                zi = zipfile.ZipInfo(f"lib/{abi}/libspake2.so", date_time=dt)
                zi.compress_type = zipfile.ZIP_DEFLATED
                zi.external_attr = 0o644 << 16
                with open(so, "rb") as fh, zout.open(zi, "w") as dst:
                    shutil.copyfileobj(fh, dst, 1 << 20)
    if BUNDLE_BUN:
        kbin = os.path.join(ROOT, "app/src/main/assets/bin/magpie-bun.bin")
        if not os.path.isfile(kbin):
            raise SystemExit("缺内置 bun 版内核 app/src/main/assets/bin/magpie-bun.bin")
        zi = zipfile.ZipInfo("lib/arm64-v8a/libmagpie.so", date_time=dt)
        zi.compress_type = zipfile.ZIP_STORED
        zi.external_attr = 0o644 << 16
        with open(kbin, "rb") as fh, zout.open(zi, "w") as dst:
            shutil.copyfileobj(fh, dst, 1 << 20)
        bun_bin = os.environ.get("BUN_BIN", "/tmp/bun-1.5.0")
        if not os.path.isfile(bun_bin):
            raise SystemExit("BUNDLE_BUN=1 但找不到 bun 二进制（用 BUN_BIN 指定）")
        zi2 = zipfile.ZipInfo("lib/arm64-v8a/libmagpiebun.so", date_time=dt)
        zi2.compress_type = zipfile.ZIP_STORED
        zi2.external_attr = 0o644 << 16
        with open(bun_bin, "rb") as fh, zout.open(zi2, "w") as dst:
            shutil.copyfileobj(fh, dst, 1 << 20)
    elif not SKIP_KERNEL:
        kbin = os.path.join(ROOT, "app/src/main/assets/bin/magpie.bin")
        if not os.path.isfile(kbin):
            raise SystemExit("缺内核文件 app/src/main/assets/bin/magpie.bin（完整版必需；或设 SKIP_KERNEL=1 打轻量包）")
        zi = zipfile.ZipInfo("assets/bin/magpie.bin", date_time=dt)
        zi.compress_type = zipfile.ZIP_STORED
        zi.external_attr = 0o644 << 16
        with open(kbin, "rb") as fh, zout.open(zi, "w") as dst:
            shutil.copyfileobj(fh, dst, 1 << 20)

aligned = os.path.join(BUILD_DIR, "aligned.apk")
zipalign = os.path.join(BT, "zipalign.exe" if os.name == "nt" else "zipalign")
log("→ zipalign")
run([zipalign, "-p", "-f", "4", unsigned, aligned])

ks_pass, key_pass, alias = load_or_create_keystore(
    os.path.abspath(KEYSTORE), KEY_ALIAS, LABEL, KS_PASS)

out_dir = os.path.join(ROOT, "dist")
os.makedirs(out_dir, exist_ok=True)
suffix = "-bun" if BUNDLE_BUN else ("-shell" if SKIP_KERNEL else "")
out_apk = os.path.join(out_dir, f"Magpie-Mobile-v{VERSION_NAME}{suffix}.apk")
log("→ apksigner sign")
run([JAVA, "-jar", os.path.join(BT, "lib", "apksigner.jar"), "sign",
     "--ks", os.path.abspath(KEYSTORE), "--ks-pass", f"pass:{ks_pass}",
     "--key-pass", f"pass:{key_pass}", "--ks-key-alias", alias,
     "--min-sdk-version", "24", "--v1-signing-enabled", "true", "--v2-signing-enabled", "true",
     "--out", out_apk, aligned], env=dict(JAVA_ENV, JAVA_TOOL_OPTIONS=""))

cert_hex = cert_sha256_from_apk(out_apk)
want_cert = os.environ.get("EXPECTED_CERT_SHA256", "").replace(":", "").strip().lower()
if want_cert and cert_hex != want_cert:
    os.remove(out_apk)
    raise SystemExit(f"签名证书指纹不符：期望 {want_cert}，实际 {cert_hex}")
log(f"  ✓ 签名证书 SHA-256：{cert_hex}")

with zipfile.ZipFile(out_apk) as z:
    names = set(z.namelist())
    has_asset = "assets/bin/magpie.bin" in names
    has_lib = "lib/arm64-v8a/libmagpie.so" in names
    has_bun = "lib/arm64-v8a/libmagpiebun.so" in names
    has_donate = any("donate" in n.lower() for n in names)
    has_license = "assets/MAGPIE_LICENSE.txt" in names and "assets/SHELL_LICENSE.txt" in names
    if has_donate:
        raise SystemExit("✗ APK 中仍包含赞赏收款码资源")
    if not has_license:
        raise SystemExit("✗ APK 缺少 MIT 许可证声明文件")
    if SKIP_KERNEL:
        ok = not (has_asset or has_lib or has_bun)
    elif BUNDLE_BUN:
        ok = has_lib and has_bun and not has_asset
    else:
        ok = has_asset and not has_lib and not has_bun
    if not ok:
        raise SystemExit(f"✗ 内核位置变体自检失败：asset={has_asset} lib={has_lib} bun={has_bun}")
    log(f"  ✓ 变体自检通过：assets/bin={has_asset} libmagpie.so={has_lib} bun={has_bun}，无赞赏图片，许可文件齐全")

# 校验打包后 Manifest 中 provider authorities 已正确展开为 <APP_ID>.*
aapt2_bin = os.path.join(BT, "aapt2.exe" if os.name == "nt" else "aapt2")
try:
    tree = subprocess.run([aapt2_bin, "dump", "xmltree", "--file", "AndroidManifest.xml", out_apk],
                          capture_output=True).stdout.decode("utf-8", errors="replace")
    if "${applicationId}" in tree or "${" in tree:
        raise SystemExit("✗ 打包后 AndroidManifest.xml 仍含未展开的 ${applicationId}")
    if f"{APP_ID}.exportprovider" not in tree:
        raise SystemExit(f"✗ 打包后 AndroidManifest.xml 未包含正确的 exportprovider authority：{APP_ID}.exportprovider")
    log(f"  ✓ Manifest Provider authorities 自检通过（{APP_ID}.*）")
except SystemExit:
    raise
except Exception as e:
    log(f"  ! 跳过 aapt2 Manifest 自检（{e}）")

log(f"\nAPK：{out_apk}")
log(f"大小：{os.path.getsize(out_apk):,} bytes")
log(f"SHA-256：{sha256_file(out_apk)}")
