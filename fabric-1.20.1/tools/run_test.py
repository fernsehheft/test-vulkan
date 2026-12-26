"""Run the 1.20.1 test client on a hidden desktop and collect its screenshots.

First: gradlew :fabric-1.20.1:testmodClasses :fabric-1.20.1:writeTestClientArgs
Usage: python run_test.py {vulkan,opengl} [--seconds N] [--debug] [--java PATH]
Output: fabric-1.20.1/run-test/<renderer>/
"""
import argparse
import ctypes
import pathlib
import shlex
import subprocess
import sys

MODULE = pathlib.Path(__file__).resolve().parent.parent
OPTIONS = {
    "soundCategory_master": "0.0", "pauseOnLostFocus": "false", "enableVsync": "false", "maxFps": "260",
    "renderDistance": "12", "simulationDistance": "5", "tutorialStep": "none", "onboardAccessibility": "false",
    "narrator": "0", "skipMultiplayerWarning": "true", "joinedFirstServer": "true", "guiScale": "2", "lang": "en_us",
}



def free_commit_gb():
    """Memory Windows can still hand out. When it runs out, any program on the PC may crash."""
    class Status(ctypes.Structure):
        _fields_ = [("length", ctypes.c_ulong), ("load", ctypes.c_ulong)] + [
            (n, ctypes.c_ulonglong) for n in ("total", "free", "total_commit", "free_commit", "total_virtual", "free_virtual", "extended")]
    status = Status(length=ctypes.sizeof(Status))
    ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status))
    return min(status.free_commit, status.free + (6 << 30)) / (1 << 30)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("renderer", choices=["vulkan", "opengl"])
    p.add_argument("--seconds", type=float, default=5, help="length of each FPS measurement, 0 to skip")
    p.add_argument("--timeout", type=float, default=240)
    p.add_argument("--wait", type=float, default=300, help="seconds to wait for another run to finish")
    p.add_argument("--debug", action="store_true", help="enable the Vulkan validation layer if installed")
    p.add_argument("--java", default="java", help="Java 17 or newer")
    p.add_argument("--jvm", action="append", default=[], help="extra JVM argument")
    p.add_argument("--shaderpack", help="name of a pack in run-test/<renderer>/shaderpacks")
    a = p.parse_args()

    if free_commit_gb() < 5:
        print(f"Only {free_commit_gb():.1f} GB of memory left, not starting a game")
        return 2

    run = MODULE / "run-test" / a.renderer
    out = run / "out"
    out.mkdir(parents=True, exist_ok=True)
    for old in out.iterdir():
        old.unlink()
    (run / "options.txt").write_text("".join(f"{k}:{v}\n" for k, v in OPTIONS.items()))

    config = run / "config" / "pyroclast-shaders.properties"
    config.parent.mkdir(exist_ok=True)
    config.write_text(f"shaderPack={a.shaderpack or ''}\nenabled={str(bool(a.shaderpack)).lower()}\n")

    generated = shlex.split((MODULE / "build" / "test-client.args").read_text(encoding="utf-8").replace("\\\\", "/"))
    args = [x for x in generated if not x.startswith("@")]
    extra = ["-Xmx2G", f"-Dtestmod.out={out}", f"-Dtestmod.seconds={a.seconds}"] + a.jvm
    if a.renderer == "opengl":
        extra.append("-Dfabric.debug.disableModIds=pyroclast")
    if a.debug:
        extra.append("-Dpyroclast.debug=true")
    argfile = run / "java.args"
    argfile.write_text("\n".join('"' + x.replace("\\", "/") + '"' for x in extra + args + ["--width", "1920", "--height", "1080"]))
    log = run / "game.log"
    code = subprocess.call([sys.executable, str(MODULE.parent / "tools" / "hidden_run.py"), "--timeout", str(a.timeout), "--wait", str(a.wait),
                            "--log", str(log), "--cwd", str(run), "--", a.java, "@" + str(argfile)])
    results = out / "results.txt"
    if results.exists():
        print(results.read_text())
    else:
        print("The game did not finish the test. End of the log:")
        print("\n".join(log.read_text(encoding="utf-8", errors="replace").splitlines()[-60:]))
        return code or 1
    return code


if __name__ == "__main__":
    sys.exit(main())
