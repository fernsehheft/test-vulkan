"""Starts the finished 1.21.11 jar like a normal launcher does, on a hidden desktop.

The game runs with its original, obfuscated jar and Fabric Loader, without any of
the development tools, and opens the world of an earlier harness run.

First: ./gradlew :fabric-1.21.11:build :fabric-1.21.11:writeLaunchArgs, then run_harness.sh run-vulkan
Usage: python tools/run_release_1211.py [timeout seconds] [folder with more mods to load]
Output: fabric-1.21.11/run-release/game.log
"""
import os
import pathlib
import re
import shlex
import shutil
import subprocess
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
MODULE = ROOT / "fabric-1.21.11"
DEV_ONLY = ("dev-launch-injector", "fabric-log4j-util", "lwjgl-vulkan", "lwjgl-vma", "lwjgl-shaderc", "minecraft-merged", "mappings.jar")



def prepare(run, mods, options=(), arguments=()):
    """Fills the folder with mods and settings, and writes java.args with everything needed to start the game."""
    shutil.rmtree(run, ignore_errors=True)
    (run / "mods").mkdir(parents=True)
    shutil.copy(ROOT / "tools" / "harness-options.txt", run / "options.txt")
    for mod in mods:
        shutil.copy(mod, run / "mods")

    cache = pathlib.Path.home() / ".gradle" / "caches" / "fabric-loom" / "1.21.11"
    mappings = run / "intermediary.jar"
    with zipfile.ZipFile(mappings, "w") as z:
        z.write(cache / "intermediary-v2.tiny", "mappings/mappings.tiny")

    dev = shlex.split((MODULE / "build" / "launch.args").read_text(encoding="utf-8"))
    libraries = [x for x in dev[dev.index("-cp") + 1].split(os.pathsep) if "/modules-2/" in x and not any(name in x for name in DEV_ONLY)]
    config = (ROOT / ".gradle" / "loom-cache" / "projects" / "fabric-1.21.11" / "launch.cfg").read_text(encoding="utf-8")
    index = re.search(r"--assetIndex\s+(\S+)", config).group(1)
    assets = re.search(r"--assetsDir\s+(.+)", config).group(1).strip()
    args = [*options, "-cp", os.pathsep.join(libraries + [str(mappings), str(cache / "minecraft-client.jar")]),
            "net.fabricmc.loader.impl.launch.knot.KnotClient", "--version", "1.21.11", "--accessToken", "0", "--username", "Tester",
            "--gameDir", str(run), "--assetIndex", index, "--assetsDir", assets, "--width", "1280", "--height", "720", *arguments]
    (run / "java.args").write_text("\n".join('"' + x.replace("\\", "/") + '"' for x in args))


def release_jar():
    return next((MODULE / "build" / "libs").glob("pyroclast-mc1.21.11-*[0-9].jar"))


if __name__ == "__main__":
    run = MODULE / "run-release"
    mods = [release_jar(), *(pathlib.Path(sys.argv[2]).glob("*.jar") if len(sys.argv) > 2 else [])]
    prepare(run, mods, ["-Xmx2G"], ["--quickPlaySingleplayer", "world"])
    shutil.copytree(MODULE / "run-vulkan" / "saves" / "harness", run / "saves" / "world", ignore=shutil.ignore_patterns("session.lock"))
    limit = sys.argv[1] if len(sys.argv) > 1 else "60"
    subprocess.call([sys.executable, str(ROOT / "tools" / "hidden_run.py"), "--timeout", limit, "--log", str(run / "game.log"),
                     "--cwd", str(run), "--", "java", "@" + str(run / "java.args")])
    log = (run / "game.log").read_text(encoding="utf-8", errors="replace")
    print("\n".join(line[:250] for line in log.splitlines()
                    if re.search(r"Vulkan|Pyroclast|pyroclast|ERROR|Exception|joined the game|crash", line)))
