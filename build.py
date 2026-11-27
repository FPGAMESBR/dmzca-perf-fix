import glob
import hashlib
import json
import os
import shutil
import struct
import subprocess
import zipfile

PROJ = os.path.dirname(os.path.abspath(__file__))
CNW = 0x08000000 if os.name == "nt" else 0


def resolve_jdk_tool(name: str) -> str:
    ext = ".exe" if os.name == "nt" else ""
    jdk_bin = os.environ.get("JDK17_BIN")
    if jdk_bin:
        cand = os.path.join(jdk_bin, name + ext)
        if os.path.exists(cand):
            return cand
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        cand = os.path.join(java_home, "bin", name + ext)
        if os.path.exists(cand):
            return cand
    if os.name == "nt":
        cand = os.path.join(r"C:\Program Files\Java\jdk-17\bin", name + ext)
        if os.path.exists(cand):
            return cand
    found = shutil.which(name)
    if found:
        return found
    raise FileNotFoundError(f"Could not locate JDK 17 tool '{name}'. Set JDK17_BIN or JAVA_HOME.")


def find_mod_jar(mods_dir: str, pattern: str, env_var: str) -> str:
    override = os.environ.get(env_var)
    if override and os.path.exists(override):
        return override
    matches = sorted(glob.glob(os.path.join(mods_dir, pattern)))
    if not matches:
        raise FileNotFoundError(f"Missing {pattern} in {mods_dir}. Set {env_var} or MODS_DIR.")
    return matches[-1]


JAVAC = resolve_jdk_tool("javac")
JAVA = resolve_jdk_tool("java")

HOME = os.path.expanduser("~")
CF_LIB = os.environ.get(
    "CF_LIBRARIES",
    os.path.join(HOME, "curseforge", "minecraft", "Install", "libraries"),
)
MODS_DIR = os.environ.get(
    "MODS_DIR",
    os.path.join(HOME, "curseforge", "minecraft", "Instances", "Dragon Mine Z - Lite Definitive Edition", "mods"),
)
DMZCA_JAR = find_mod_jar(MODS_DIR, "DMZCA-*.jar", "DMZCA_JAR")
DMZ_JAR = find_mod_jar(MODS_DIR, "dragonminez-*.jar", "DRAGONMINEZ_JAR")
DMZULTRA_JAR = find_mod_jar(MODS_DIR, "dmzultra-*.jar", "DMZULTRA_JAR")

REFLECTION_TOKENS = (
    b"getMethod",
    b"getDeclaredMethod",
    b"getMethods",
    b"getDeclaredMethods",
    b"getField",
    b"getDeclaredField",
    b"forName",
    b"com/hax/dmzmca/perf/CachedReflection",
)

CLIENT_HINTS = (
    b"net/minecraft/client/",
    b"net/minecraftforge/client/",
    b"com/mojang/blaze3d/",
    b"net/minecraft/client/gui/",
    b"ClientLevel",
    b"LocalPlayer",
)

EXTERNAL_CLIENT_TARGETS = [
    "com.dragonminez.client.render.DMZPlayerRenderer",
    "com.dragonminez.client.render.DMZRenderHand",
    "com.dragonminez.client.render.layer.DMZCustomArmorLayer",
    "com.dragonminez.client.render.layer.DMZHairLayer",
    "com.dragonminez.client.render.layer.DMZRacePartsLayer",
    "com.dragonminez.client.render.layer.DMZSkinLayer",
    "com.dragonminez.client.render.layer.DMZThirdPartyLayerForwarder",
    "com.dmzultra.client.forms.FormPartsLayer",
]


def parse_class_access_flags(data: bytes) -> int:
    """Minimal JVM classfile constant-pool parser returning ACC_* flags."""
    if len(data) < 10 or data[:4] != b"\xCA\xFE\xBA\xBE":
        return 0
    cp_count = struct.unpack_from(">H", data, 8)[0]
    pos = 10
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            length = struct.unpack_from(">H", data, pos)[0]
            pos += 2 + length
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            pos += 2
        elif tag == 15:
            pos += 3
        else:
            raise ValueError(f"Unknown constant pool tag {tag}")
        i += 1
    return struct.unpack_from(">H", data, pos)[0]


def discover_dmzca_targets():
    common_targets = []
    client_targets = []
    skipped_interfaces = 0
    skipped_mixins = 0

    with zipfile.ZipFile(DMZCA_JAR) as zf:
        for name in sorted(zf.namelist()):
            if not name.endswith(".class") or not name.startswith("com/hax/dmzmca/"):
                continue
            if name.startswith("com/hax/dmzmca/mixin/"):
                skipped_mixins += 1
                continue
            data = zf.read(name)
            flags = parse_class_access_flags(data)
            if flags & 0x0200:
                skipped_interfaces += 1
                continue
            cls_name = name[:-6].replace("/", ".")
            if cls_name.startswith("com.hax.dmzmca.perf.CachedReflection$"):
                continue
            is_target = (
                any(tok in data for tok in REFLECTION_TOKENS)
                or cls_name == "com.hax.dmzmca.perf.CachedReflection"
                or cls_name == "com.hax.dmzmca.genetics.GenomeBridge"
            )
            if not is_target:
                continue
            is_client = (".client." in cls_name) or any(hint in data for hint in CLIENT_HINTS)
            if is_client:
                client_targets.append(cls_name)
            else:
                common_targets.append(cls_name)

    for ext in EXTERNAL_CLIENT_TARGETS:
        if ext not in client_targets:
            client_targets.append(ext)

    print(
        f"[0/4] Discovered targets: common={len(common_targets)}, client={len(client_targets)} "
        f"(total={len(common_targets) + len(client_targets)}, skipped_mixins={skipped_mixins}, skipped_interfaces={skipped_interfaces})"
    )
    return common_targets, client_targets


def write_marker_mixin(class_simple_name: str, targets: list[str]):
    out_dir = os.path.join(PROJ, "src", "main", "java", "com", "dmzcapf", "mixin")
    os.makedirs(out_dir, exist_ok=True)
    target_lines = ",\n".join(f'    "{t}"' for t in targets)
    content = f"""package com.dmzcapf.mixin;

import org.spongepowered.asm.mixin.Mixin;

/**
 * Generated marker mixin targeting DMZCA, DragonMineZ, and DMZ Ultra classes for ASM optimizations in
 * {{@link com.dmzcapf.DmzcaPerfMixinPlugin}}.
 */
@Mixin(value = {{}}, targets = {{
{target_lines}
}}, remap = false)
public abstract class {class_simple_name} {{
}}
"""
    with open(os.path.join(out_dir, f"{class_simple_name}.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write(content)


def collect_classpath():
    jars = [
        os.path.join(CF_LIB, "net", "minecraftforge", "forge", "1.20.1-47.4.28", "forge-1.20.1-47.4.28-universal.jar"),
        os.path.join(CF_LIB, "org", "spongepowered", "mixin", "0.8.5", "mixin-0.8.5.jar"),
    ]
    for pat in [
        os.path.join("net", "minecraftforge", "fmlcore", "1.20.1-47.4.28", "*.jar"),
        os.path.join("net", "minecraftforge", "javafmllanguage", "1.20.1-47.4.28", "*.jar"),
        os.path.join("net", "minecraftforge", "fmlloader", "1.20.1-47.4.28", "*.jar"),
        os.path.join("net", "minecraftforge", "forgespi", "*", "*.jar"),
        os.path.join("org", "slf4j", "slf4j-api", "*", "*.jar"),
        os.path.join("org", "ow2", "asm", "asm", "9.7.1", "*.jar"),
        os.path.join("org", "ow2", "asm", "asm-tree", "9.7.1", "*.jar"),
        os.path.join("org", "ow2", "asm", "asm-commons", "9.7.1", "*.jar"),
        os.path.join("org", "ow2", "asm", "asm-analysis", "9.7.1", "*.jar"),
        os.path.join("org", "ow2", "asm", "asm-util", "9.7.1", "*.jar"),
        os.path.join("cpw", "mods", "modlauncher", "*", "*.jar"),
        os.path.join("org", "apache", "commons", "commons-lang3", "*", "*.jar"),
        os.path.join("org", "apache", "logging", "log4j", "log4j-api", "*", "*.jar"),
    ]:
        for p in sorted(glob.glob(os.path.join(CF_LIB, pat))):
            if p not in jars:
                jars.append(p)
    return [p for p in jars if os.path.exists(p)]


def compile_main(cp):
    out_dir = os.path.join(PROJ, "build", "classes", "main")
    shutil.rmtree(out_dir, ignore_errors=True)
    os.makedirs(out_dir, exist_ok=True)
    srcs = []
    for root, _, files in os.walk(os.path.join(PROJ, "src", "main", "java")):
        for f in sorted(files):
            if f.endswith(".java"):
                srcs.append(os.path.join(root, f))
    cmd = [JAVAC, "--release", "17", "-Xlint:deprecation", "-proc:none", "-cp", os.pathsep.join(cp), "-d", out_dir] + srcs
    print(f"[1/4] Compiling {len(srcs)} main Java sources...")
    r = subprocess.run(cmd, capture_output=True, text=True, creationflags=CNW)
    if r.stdout:
        print(r.stdout)
    if r.stderr:
        print(r.stderr)
    if r.returncode != 0:
        raise RuntimeError(f"Main compilation failed (rc={r.returncode})")
    print("      Main compilation OK!")
    return out_dir


def package_jar(classes_dir):
    libs_dir = os.path.join(PROJ, "build", "libs")
    os.makedirs(libs_dir, exist_ok=True)
    jar_path = os.path.join(libs_dir, "dmzca_perf_fix-1.1.0.jar")
    manifest = (
        "Manifest-Version: 1.0\r\n"
        "Specification-Title: dmzcapf\r\n"
        "Specification-Vendor: FPGAMESBR\r\n"
        "Specification-Version: 1\r\n"
        "Implementation-Title: DMZCA Reflection & Render Performance Fix\r\n"
        "Implementation-Version: 1.1.0\r\n"
        "Implementation-Vendor: FPGAMESBR\r\n"
        "MixinConfigs: dmzcapf.mixins.json\r\n"
        "Created-By: 17 (Oracle Corporation)\r\n"
        "\r\n"
    )
    print(f"[2/4] Packaging {jar_path}...")
    with zipfile.ZipFile(jar_path, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", manifest.encode("utf-8"))
        res_root = os.path.join(PROJ, "src", "main", "resources")
        for root, _, files in os.walk(res_root):
            for f in sorted(files):
                full = os.path.join(root, f)
                arc = os.path.relpath(full, res_root).replace("\\", "/")
                zf.write(full, arc)
        for root, _, files in os.walk(classes_dir):
            for f in sorted(files):
                full = os.path.join(root, f)
                arc = os.path.relpath(full, classes_dir).replace("\\", "/")
                zf.write(full, arc)

    sha256 = hashlib.sha256(open(jar_path, "rb").read()).hexdigest()
    print(f"      Packaged OK ({os.path.getsize(jar_path):,} bytes, SHA-256: {sha256})")
    return jar_path


def verify_jar_structure(jar_path):
    print("[3/4] Verifying JAR metadata and Mixin config...")
    with zipfile.ZipFile(jar_path) as zf:
        names = set(zf.namelist())
        assert "META-INF/MANIFEST.MF" in names
        assert "META-INF/mods.toml" in names
        assert "pack.mcmeta" in names
        assert "dmzcapf.mixins.json" in names
        mf = zf.read("META-INF/MANIFEST.MF").decode("utf-8")
        assert "MixinConfigs: dmzcapf.mixins.json" in mf
        assert "Implementation-Version: 1.1.0" in mf
        mx = json.loads(zf.read("dmzcapf.mixins.json").decode("utf-8"))
        for cls in mx["mixins"] + mx["client"]:
            entry = mx["package"].replace(".", "/") + "/" + cls + ".class"
            assert entry in names, f"Missing mixin class {entry}"
        plugin_entry = mx["plugin"].replace(".", "/") + ".class"
        assert plugin_entry in names, f"Missing plugin class {plugin_entry}"
    print("      JAR metadata & Mixin config verified!")


def run_tests(cp, jar_path):
    test_out = os.path.join(PROJ, "build", "classes", "test")
    shutil.rmtree(test_out, ignore_errors=True)
    os.makedirs(test_out, exist_ok=True)
    test_cp = [jar_path] + cp
    test_src = os.path.join(PROJ, "src", "test", "java", "com", "dmzcapf", "DmzcaPerfFixTests.java")
    print("[4/4] Compiling & running unit tests + DMZCA/DMZ/DMZUltra ASM verification + benchmark...")
    r1 = subprocess.run(
        [JAVAC, "--release", "17", "-proc:none", "-cp", os.pathsep.join(test_cp), "-d", test_out, test_src],
        capture_output=True, text=True, creationflags=CNW,
    )
    if r1.returncode != 0:
        print(r1.stdout, r1.stderr)
        raise RuntimeError("Test compilation failed!")
    r2 = subprocess.run(
        [JAVA, "-cp", os.pathsep.join([test_out] + test_cp), "com.dmzcapf.DmzcaPerfFixTests", DMZCA_JAR, DMZ_JAR, DMZULTRA_JAR],
        capture_output=True, text=True, creationflags=CNW,
    )
    if r2.stdout:
        print(r2.stdout.strip())
    if r2.stderr:
        print(r2.stderr.strip())
    if r2.returncode != 0:
        raise RuntimeError(f"Tests failed (rc={r2.returncode})")


if __name__ == "__main__":
    common_targets, client_targets = discover_dmzca_targets()
    write_marker_mixin("DmzcaCommonReflectionMixin", common_targets)
    write_marker_mixin("DmzcaClientReflectionMixin", client_targets)
    cp = collect_classpath()
    classes_dir = compile_main(cp)
    jar_path = package_jar(classes_dir)
    verify_jar_structure(jar_path)
    run_tests(cp, jar_path)
    print("\nDMZCA PERF FIX v1.1.0 BUILD + ASM CHECK + BENCHMARK: 100% GREEN!")
