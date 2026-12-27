"""Measures the same scenes with one combination of renderer and mods, on a hidden desktop (Windows only).

First, for 1.21.11: ./gradlew :fabric-1.21.11:build :fabric-1.21.11:harnessJar :fabric-1.21.11:writeLaunchArgs
       for 1.20.1: ./gradlew :fabric-1.20.1:build :fabric-1.20.1:remapTestmodJar :fabric-1.20.1:writeTestClientArgs
Usage: python tools/compare_fps.py VERSION SETUP FOLDER
       SETUP is opengl, opengl+mods, pyroclast, pyroclast+mods, or world, which creates the world and has to run first.
       FOLDER/lwjgl-VERSION can hold another version of LWJGL. FOLDER/mods-VERSION holds the mods. Those that replace the renderer are left out together with Pyroclast.
       GAME_JAVA is the Java that runs the game, if it is not the one on the path.
Output: FOLDER/results.jsonl gets one line for each scene, FOLDER/VERSION-SETUP/ keeps the log and pictures
"""
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "fabric-1.20.1" / "tools"))
from run_test import free_commit_gb  # noqa: E402

RENDERERS = ("sodium", "iris", "embeddium", "nvidium", "vulkanmod", "canvas")
SCENES = ["turn-16", "creatures-16", "fly-16", "turn-32"]


def other_gpu_load(pid):
    """How busy other programs keep the 3D part of the graphics card, in percent."""
    script = r"(Get-Counter '\GPU Engine(*engtype_3D)\Utilization Percentage' -EA SilentlyContinue).CounterSamples | % { $_.InstanceName + ' ' + $_.CookedValue.ToString([cultureinfo]::InvariantCulture) }"
    out = subprocess.run(["powershell", "-NoProfile", "-Command", script], capture_output=True, text=True, creationflags=0x08000000).stdout
    return round(sum(float(line.split()[-1]) for line in out.splitlines() if line.startswith("pid_") and not line.startswith(f"pid_{pid}_")), 1)


def show_step(number, text):
    """Reports to the overview of running tests, if this runs inside one."""
    board = os.environ.get("TESTBOARD")
    if board and os.environ.get("TESTBOARD_ID"):
        subprocess.run([sys.executable, board, "step", str(number), str(len(SCENES)), text], capture_output=True, creationflags=0x08000000)


def main():
    version, setup, folder = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3]).resolve()
    if version == "1.21.11":
        import run_release_1211 as release
        test_mod = "build/harness/*harness.jar"
    else:
        import run_release as release
        test_mod = "build/testmod/*-testmod.jar"
    for _ in range(30):
        if free_commit_gb() >= 7:
            break
        time.sleep(10)
    else:
        print("Not enough memory left, not starting a game")
        return 2

    mods = [next(release.MODULE.glob(test_mod))]
    if setup.startswith("pyroclast"):
        mods.append(release.release_jar())
    if setup.endswith("+mods"):
        mods += [m for m in sorted((folder / f"mods-{version}").glob("*.jar"))
                 if not (setup.startswith("pyroclast") and m.name.lower().startswith(RENDERERS))]
    creating = setup == "world"
    run = folder / f"{version}-{setup}"
    release.prepare(run, mods, ["-Xmx4G", "-Dcompare.out=out", *(["-Dcompare.loading=600", "-Dcompare.seconds=3"] if creating else [])])
    options = (run / "options.txt").read_text()
    (run / "options.txt").write_text(re.sub(r"(?m)^renderDistance:.*", "renderDistance:16", options)
                                     .replace("overrideWidth:1280", "overrideWidth:1920").replace("overrideHeight:720", "overrideHeight:1080"))
    arguments = (run / "java.args").read_text().replace('"1280"', '"1920"').replace('"720"', '"1080"')
    # The version of LWJGL that a launcher uses, if it differs from the one for development. Sodium insists on it.
    libraries = sorted((folder / f"lwjgl-{version}").glob("*.jar"))
    if libraries:
        path = [x for x in re.search(r'"([^"]*;[^"]*)"', arguments).group(1).split(";") if "/org.lwjgl/" not in x]
        arguments = re.sub(r'"[^"]*;[^"]*"', lambda _: '"' + ";".join([x.as_posix() for x in libraries] + path) + '"', arguments, count=1)
    (run / "java.args").write_text(arguments)
    world = folder / f"world-{version}"
    if not creating:
        shutil.copytree(world, run / "saves" / "compare", ignore=shutil.ignore_patterns("session.lock"))

    limit = "1500" if creating else "600"
    if not creating:
        # Reading back pictures for the overview would cost time in the measurements.
        os.environ["TEST_LIVE_PICTURE"] = ""
    game = subprocess.Popen([sys.executable, "-u", str(ROOT / "tools" / "hidden_run.py"), "--timeout", limit, "--log", str(run / "game.log"),
                             "--cwd", str(run), "--", os.environ.get("GAME_JAVA") or "java", "@" + str(run / "java.args")],
                            stdout=subprocess.PIPE, text=True)
    pid = None
    while pid is None:
        line = game.stdout.readline()
        if not line:
            return 1
        found = re.match(r"pid (\d+) ", line)
        pid = found and int(found.group(1))
    show_step(1, "Spiel startet")
    gpu, done, ready = [other_gpu_load(pid)], 0, 0
    while game.poll() is None:
        time.sleep(1)
        log = (run / "game.log").read_text(encoding="utf-8", errors="replace")
        if log.count("Ready ") > ready:
            ready = log.count("Ready ")
            show_step(ready, "misst " + SCENES[ready - 1])
        if log.count("Result {") > done:
            done = log.count("Result {")
            gpu.append(other_gpu_load(pid))
    log = (run / "game.log").read_text(encoding="utf-8", errors="replace")
    if "Compare) finished" not in log and "finished" not in log.split("Result {")[-1]:
        print("The game did not finish. End of the log:\n" + log[-4000:])
        return 1
    if creating:
        shutil.rmtree(world, ignore_errors=True)
        shutil.copytree(run / "saves" / "compare", world, ignore=shutil.ignore_patterns("session.lock"))
        print("\n".join(line for line in log.splitlines() if "Terrain " in line))
        return int("NOT complete" in log)
    with open(folder / "results.jsonl", "a", encoding="utf-8") as results:
        for i, line in enumerate((run / "out" / "results.jsonl").read_text(encoding="utf-8").splitlines()):
            result = {"version": version, "setup": setup, "time": time.strftime("%Y-%m-%d %H:%M"), **json.loads(line),
                      "gpuOther": gpu[i] if i < len(gpu) else None, "mods": [m.name for m in mods[1:]]}
            results.write(json.dumps(result) + "\n")
            print(json.dumps({k: v for k, v in result.items() if k != "mods"}))
    print("\n".join(line[:250] for line in log.splitlines() if re.search(r"NOT complete|/ERROR\]|Exception|Vulkan .* on|OpenGL Renderer|Backend library|Using graphics", line)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
