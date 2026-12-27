"""Plays through the mod tour of the test mod together with published mods.

Every group runs twice, with Pyroclast and with the original renderer, so that a
problem of a mod itself can be told apart from one of ours. Mods come from
Modrinth and are only used for the test. Meant for CI: the game opens a window.

First, for 1.21.11: ./gradlew :fabric-1.21.11:build :fabric-1.21.11:harnessJar :fabric-1.21.11:writeLaunchArgs
       for 1.20.1: ./gradlew :fabric-1.20.1:build :fabric-1.20.1:remapTestmodJar :fabric-1.20.1:writeTestClientArgs
Usage: python tools/test_mods.py VERSION GROUP [slug...]   (slugs replace the list in mods-VERSION.txt)
       --quick leaves out the original renderer if Pyroclast gets through without a stack trace of its own.
       GAME_JAVA is the Java that runs the game, if it is not the one on the path.
Output: fabric-VERSION/run-mods/GROUP/, exit code 1 if only Pyroclast has a problem
"""
import hashlib
import json
import os
import pathlib
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
GAME = sys.argv[1]
if GAME == "1.21.11":
    import run_release_1211 as release
    TEST_MOD = "build/harness/*harness.jar"
    TOUR = ["-Dharness.mode=mods", "-Dharness.output=out"]
    VALIDATION = "-Dpyroclast.validation=true"
else:
    sys.path.insert(0, str(ROOT / "fabric-1.20.1" / "tools"))
    import run_release as release
    TEST_MOD = "build/testmod/*-testmod.jar"
    TOUR = ["-Dtestmod.tour=true", "-Dtestmod.seconds=0", "-Dtestmod.out=out"]
    VALIDATION = "-Dpyroclast.debug=true"
API = "https://api.modrinth.com/v2/"
REFUSED = {"sodium", "iris", "embeddium", "canvas", "nvidium", "vulkanmod"}


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "pyroclast-mod-test"}), timeout=60) as answer:
        return answer.read()


def newest(project):
    query = urllib.parse.urlencode({"loaders": '["fabric"]', "game_versions": f'["{GAME}"]'})
    versions = json.loads(get(f"{API}project/{project}/version?{query}"))
    return next((v for v in versions if v["version_type"] == "release"), versions[0] if versions else None)


def resolve(slugs):
    """Returns the files of the mods and of everything they need, and the mods left out with the reason."""
    files, skipped, known = {}, {}, {}

    def add(project, chain=()):
        if project in known:
            return known[project]
        info = json.loads(get(f"{API}project/{project}"))
        if info["slug"] in REFUSED:
            return f"needs {info['slug']}"
        if info["id"] in known:
            return known[info["id"]]
        known[project] = known[info["id"]] = None
        version = newest(info["id"])
        reason = None if version else f"{info['slug']} has no version for {GAME}"
        for need in version["dependencies"] if version else []:
            if need["dependency_type"] == "required" and need["project_id"]:
                reason = reason or add(need["project_id"])
        known[project] = known[info["id"]] = reason
        if not reason:
            files[info["slug"]] = next((f for f in version["files"] if f["primary"]), version["files"][0])
        return reason

    for slug in ["fabric-api", "modmenu", *slugs]:
        try:
            reason = add(slug)
        except urllib.error.HTTPError as e:
            reason = f"HTTP {e.code}"
        if reason:
            skipped[slug] = reason
    return files, skipped


def play(run, jars, java_options):
    # Without a screen, Fabric Loader ends with an error about mods instead of waiting in a window.
    release.prepare(run, jars, ["-Xmx4G", "-Djava.awt.headless=true", *TOUR, *java_options])
    options = (run / "options.txt").read_text()
    (run / "options.txt").write_text(re.sub(r"(?m)^renderDistance:.*", "renderDistance:5", options))
    game = [os.environ.get("GAME_JAVA") or "java", "@java.args"]
    if os.name == "nt":
        # On a desktop of its own, so that no window comes up in front of someone.
        code = subprocess.run([sys.executable, str(ROOT / "tools" / "hidden_run.py"), "--timeout", "840", "--log", str(run / "game.log"),
                               "--cwd", str(run), "--", *game]).returncode
    else:
        with open(run / "game.log", "wb") as log:
            try:
                code = subprocess.run(game, cwd=run, stdout=log, stderr=subprocess.STDOUT, timeout=840).returncode
            except subprocess.TimeoutExpired:
                code = "timeout"
    log = (run / "game.log").read_text(encoding="utf-8", errors="replace").splitlines()
    tour = [line for line in log if "Tour: " in line]
    return {
        "finished": any("Tour: finished" in line for line in tour), "exit": code,
        "last": tour[-1].split("Tour: ")[1] if tour else "start",
        "errors": sorted({re.sub(r"^\[[^]]*\] ", "", line)[:260] for line in log
                          if re.search(r"/(ERROR|FATAL)\]|^Caused by|^\S+(Exception|Error)\b|VUID-|SYNC-HAZARD|A mod |not supported", line)}),
        "ours": [line.strip() for line in log if re.search(r"at .*fernsehheft\.pyroclast\.(?!harness|testmod)", line)][:20],
    }


def main():
    quick = "--quick" in sys.argv
    group, *slugs = [a for a in sys.argv[2:] if a != "--quick"]
    if not slugs:
        lines = (ROOT / "tools" / f"mods-{GAME}.txt").read_text().splitlines()
        slugs = next(line.split(":")[1].split() for line in lines if line.startswith(group + ":"))
    base = release.MODULE / "run-mods" / group
    downloads = base / "downloads"
    downloads.mkdir(parents=True, exist_ok=True)
    files, skipped = resolve(slugs)
    jars = []
    for file in files.values():
        data = get(file["url"])
        if hashlib.sha512(data).hexdigest() != file["hashes"]["sha512"]:
            raise SystemExit("wrong checksum: " + file["filename"])
        jars.append(downloads / pathlib.PurePath(file["filename"]).name)
        jars[-1].write_bytes(data)
    print("Mods:", ", ".join(sorted(f["filename"] for f in files.values())))
    print("Left out:", skipped)
    harness = max(release.MODULE.glob(TEST_MOD), key=lambda jar: jar.stat().st_mtime)
    ours = play(base / "vulkan", [harness, release.release_jar(), *jars], [VALIDATION])
    if quick and ours["finished"] and not ours["ours"]:
        original = {"finished": False, "exit": "not run", "last": "nothing, because Pyroclast had no problem", "errors": []}
    else:
        original = play(base / "opengl", [harness, *jars], [])
    for name, result in (("OpenGL", original), ("Pyroclast", ours)):
        print(f"{name}: {'finished' if result['finished'] else 'STOPPED at ' + result['last']}, exit code {result['exit']}")
    new = [e for e in ours["errors"] if e not in original["errors"]]
    print("Only with Pyroclast:", *new[:60], sep="\n  ")
    print("Our code in stack traces:", *ours["ours"], sep="\n  ")
    (base / "result.json").write_text(json.dumps({"mods": sorted(files), "skipped": skipped, "opengl": original, "vulkan": ours}, indent=1))
    broken = any("VUID-" in e or "SYNC-HAZARD" in e for e in new) or ours["ours"]
    sys.exit(1 if original["finished"] and not ours["finished"] or broken else 0)


if __name__ == "__main__":
    main()
