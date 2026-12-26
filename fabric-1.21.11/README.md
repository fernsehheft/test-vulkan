# Pyroclast for Minecraft 1.21.11

Replaces the OpenGL renderer completely; the window has no OpenGL context.

## Installing

Needs Fabric Loader 0.16 or newer, Java 21, and a graphics card with Vulkan 1.3.
Put `pyroclast-mc1.21.11-*.jar` into the `mods` folder. Fabric API is not needed.
It does not work together with other renderer mods such as Sodium or Iris.

## Measurements

Three runs each, alternating between the renderers, on an RTX 3060. 1280x720
window, render distance 16, VSync off, 15 seconds while the camera turns once
around. The window was on a hidden desktop and the PC was in normal use (22 to
39 % CPU load from other programs), so expect other numbers elsewhere.

| | OpenGL | Pyroclast |
| --- | --- | --- |
| Average | 324, 259, 302 fps | 1560, 1527, 1519 fps |
| Slowest 1 % of frames | 106, 70, 96 fps | 335, 277, 303 fps |

An earlier Pyroclast run with 65 % load from other programs reached 875 fps.

## Tested

- Screenshots of 22 scenes, among them the Nether, the End, post effects and a
  resource reload, on a software GPU with the Vulkan validation layer: no errors.
- Most of these scenes compared with OpenGL on the RTX 3060. What differs is
  random or moves with time: clouds, rain, particles, item glint, End flashes.
- A flight of two and a half minutes through new terrain.
- The release jar without development tools.

## Not tested yet

- AMD and Intel graphics cards, and playing for hours.
- Fullscreen on a real screen (only on the software GPU).
- Other mods, and resource packs with their own shaders.

## Tests

`tools/run_harness.sh` runs the scenes on a hidden desktop (Windows only), so no
window appears. `tools/compare_shots.py` compares the screenshots of two runs,
and `tools/run_release_1211.py` starts the finished jar without development tools.
