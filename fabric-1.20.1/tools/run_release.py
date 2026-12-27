"""Start the finished mod jar like a normal launcher does, on a hidden desktop.

The game runs with its original, obfuscated jar and Fabric Loader, without any
of the development tools. A world made by run_test.py is opened directly.

First: gradlew :fabric-1.20.1:build :fabric-1.20.1:writeTestClientArgs, then run_test.py vulkan
Usage: python run_release.py --java PATH [--timeout SECONDS]
Output: fabric-1.20.1/run-test/release/game.log
"""
import argparse
import os
import pathlib
import re
import shlex
import shutil
import subprocess
import sys
import zipfile

from run_test import MODULE, OPTIONS, free_commit_gb

DEV_ONLY = ("dev-launch-injector", "fabric-log4j-util", "lwjgl-vulkan", "lwjgl-vma", "lwjgl-shaderc", "minecraft-merged", "mappings.jar")


def prepare(run, mods, options=(), arguments=()):
    """Fills the folder with mods and settings, and writes java.args with everything needed to start the game."""
    shutil.rmtree(run, ignore_errors=True)
    (run / "mods").mkdir(parents=True)
    (run / "options.txt").write_text("".join(f"{k}:{v}\n" for k, v in OPTIONS.items()))
    for mod in mods:
        shutil.copy(mod, run / "mods")

    loom = pathlib.Path.home() / ".gradle" / "caches" / "fabric-loom"
    mappings = run / "intermediary.jar"
    with zipfile.ZipFile(mappings, "w") as z:
        z.write(loom / "1.20.1" / "intermediary-v2.tiny", "mappings/mappings.tiny")

    dev = shlex.split((MODULE / "build" / "test-client.args").read_text(encoding="utf-8").replace("\\\\", "/"))
    libraries = [x for x in dev[dev.index("-cp") + 1].split(os.pathsep)
                 if "/modules-2/" in x and not any(name in x for name in DEV_ONLY)]
    classpath = libraries + [str(mappings), str(loom / "1.20.1" / "minecraft-client.jar")]
    config = (MODULE.parent / ".gradle" / "loom-cache" / "projects" / "fabric-1.20.1" / "launch.cfg").read_text(encoding="utf-8")
    index = re.search(r"--assetIndex\s+(\S+)", config).group(1)
    assets = re.search(r"--assetsDir\s+(.+)", config).group(1).strip()
    args = [*options, "-cp", os.pathsep.join(classpath), "net.fabricmc.loader.impl.launch.knot.KnotClient",
            "--version", "1.20.1", "--accessToken", "0", "--username", "Tester", "--gameDir", str(run.resolve()), "--assetIndex", index,
            "--assetsDir", assets, "--width", "1280", "--height", "720", *arguments]
    (run / "java.args").write_text("\n".join('"' + x.replace("\\", "/") + '"' for x in args))


def release_jar():
    return max((MODULE / "build" / "libs").glob("pyroclast-mc1.20.1-*[0-9].jar"), key=lambda f: f.stat().st_mtime)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--java", default="java")
    p.add_argument("--timeout", type=float, default=60, help="the game is stopped after this time")
    a = p.parse_args()
    if free_commit_gb() < 5:
        print("Not enough memory left, not starting a game")
        return 2

    run = MODULE / "run-test" / "release"
    prepare(run, [release_jar()], ["-Xmx2G", "-Dpyroclast.timing=true"], ["--quickPlaySingleplayer", "world"])
    world = max((MODULE / "run-test" / "vulkan" / "saves").iterdir(), key=lambda d: d.stat().st_mtime)
    shutil.copytree(world, run / "saves" / "world", ignore=shutil.ignore_patterns("session.lock"))
    subprocess.call([sys.executable, str(MODULE.parent / "tools" / "hidden_run.py"), "--timeout", str(a.timeout),
                     "--log", str(run / "game.log"), "--cwd", str(run), "--", a.java, "@" + str(run / "java.args")])
    log = (run / "game.log").read_text(encoding="utf-8", errors="replace").splitlines()
    print("\n".join(line for line in log if re.search(r"Vulkan .* on|frame ms|ERROR|WARN|Exception|joined the game", line)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
