"""Assemble the Paper plugin and agent artifacts."""
import io
import sys
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED, ZipInfo

out, work, asm, asm_tree, *deps = map(Path, sys.argv[1:])
bridge = "ru/pyxiion/ignis/paperhook/HookBridge.class"
premain = b"Manifest-Version: 1.0\r\nPremain-Class: ru.pyxiion.ignis.paperhook.HookAgent\r\n\r\n"
version_packages = (
    "net/fabricmc/loader/api/Version",
    "net/fabricmc/loader/api/SemanticVersion",
    "net/fabricmc/loader/api/metadata/version/",
    "net/fabricmc/loader/impl/util/version/",
    "net/fabricmc/loader/impl/metadata/ParseMetadataException",
)

def add(archive, name, data):
    if name not in archive.NameToInfo:
        archive.writestr(ZipInfo(name), data, compress_type=ZIP_DEFLATED)

def copy_tree(archive, base, skip=()):
    for path in sorted(base.rglob("*")):
        name = path.relative_to(base).as_posix()
        if path.is_file() and name not in skip:
            add(archive, name, path.read_bytes())

with ZipFile(out / "PxIgnis-paper-dev.jar", "w") as jar:
    for tree in (work / "classes", Path("src/paper/resources"), Path("src/main/resources")):
        copy_tree(jar, tree, ("fabric.mod.json", "pxignis.mixins.json"))
    add(jar, "LICENSE.txt", Path("LICENSE.txt").read_bytes())
    types = sorted(Path("lua-types").glob("*.lua"))
    add(jar, "paper-lua-types.list", ("\n".join(p.name for p in types) + "\n").encode())
    for p in types:
        add(jar, p.as_posix(), p.read_bytes())
    for dependency in deps:
        with ZipFile(dependency) as incoming:
            for name in sorted(incoming.namelist()):
                if name.endswith("/") or name in ("module-info.class", "fabric.mod.json"):
                    continue
                if Path(name).name.upper().startswith(("LICENSE", "NOTICE", "COPYING")):
                    add(jar, f"META-INF/licenses/{dependency.name}/{Path(name).name}", incoming.read(name))
                    continue
                if name.startswith("META-INF/") and not name.startswith(("META-INF/services/", "META-INF/kotlin")):
                    continue
                if dependency == deps[-1] and not name.startswith(version_packages):
                    continue
                add(jar, name, incoming.read(name))


nested = io.BytesIO()
with ZipFile(nested, "w") as jar:
    add(jar, bridge, (work / "agent" / bridge).read_bytes())
with ZipFile(out / "ignis-paper-hook.jar", "w") as jar:
    add(jar, "META-INF/MANIFEST.MF", premain)
    add(jar, "hook-bridge.jar", nested.getvalue())
    copy_tree(jar, work / "agent", (bridge,))
    for dependency in (asm, asm_tree):
        with ZipFile(dependency) as incoming:
            for name in sorted(incoming.namelist()):
                if name.startswith("org/objectweb/asm/") and name.endswith(".class"):
                    add(jar, name, incoming.read(name))
