# Pyroclast for Minecraft 1.21.11

Replaces the OpenGL renderer completely; the window has no OpenGL context.

## Installing

Needs Fabric Loader 0.16 or newer, Java 21, and a graphics card with Vulkan 1.3.
Put `pyroclast-mc1.21.11-*.jar` into the `mods` folder. Fabric API is not needed.
It does not work together with other renderer mods such as Sodium or Iris.

## Mods that call OpenGL

Their calls run on Vulkan. Mods see OpenGL 3.3 without extensions, and find the
game's textures and framebuffers in the usual way (`GlTexture.glId()`, `getFbo`).
A call that is not supported does nothing and is named once in the log. So the
game goes on, but what the mod wanted to draw may be missing.

- Not supported: compute shaders, the old fixed-function calls such as `glBegin`,
  and everything newer than OpenGL 3.3.
- Buffers of the game have no OpenGL name.
- Mods that change the inside of the game's OpenGL renderer have no effect or
  fail, because that code no longer runs.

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
These numbers are from an early version.

With a modpack of about 30 mods at 1920x1080 on the same computer (Ryzen 5 5600G),
10 seconds each, camera turning once around:

| Render distance | OpenGL | Pyroclast |
| --- | --- | --- |
| 15 | 228 fps | 864 fps (0.3.1) |
| 32 | 77 fps | 369 to 430 fps (0.4.1 and later) |

Leaving out sides of blocks that point away from the camera gave 646 fps at
distance 32, and 480 to 488 fps with that option switched off, measured in one run
that had been going for longer.

## Tested

- Screenshots of 24 scenes, among them the Nether, the End, post effects and a
  resource reload, on a software GPU with the Vulkan validation layer: no errors.
- Most of these scenes compared with OpenGL on the RTX 3060. What differs is
  random or moves with time: clouds, rain, particles, item glint, End flashes.
- A small test mod that draws with its own OpenGL shaders, buffers and textures,
  also in the middle of the game's drawing: same picture as with OpenGL.
- A flight of two and a half minutes through new terrain.
- The release jar without development tools.

## Mods

These ran together in one pack for about a minute in a world, with their overlays
on screen: AppleSkin, Architectury, Cloth Config, CreativeCore, Cubes Without
Borders, EntityCulling, Fabric API, Lithium, Marlow's Crystal Optimizer, Mod Menu,
Mouse Tweaks, Placeholder API, Simple Voice Chat, TierTagger, ViaFabric, WorldEdit,
Xaero's Minimap and YetAnotherConfigLib. Only what is visible in such a minute was
looked at, not every feature or menu. The minimap needs version 0.5.2; before, it
showed wrong pictures.

| Does not work | Why |
| --- | --- |
| Sodium, Iris, VulkanMod and other renderer mods | They replace the same part of the game |

## Not tested yet

- AMD and Intel graphics cards, and playing for hours.
- Fullscreen on a real screen (only on the software GPU).
- Most other mods, and resource packs with their own shaders.

## Tests

`tools/run_harness.sh` runs the scenes on a hidden desktop (Windows only), so no
window appears. `tools/compare_shots.py` compares the screenshots of two runs,
and `tools/run_release_1211.py` starts the finished jar without development tools.
