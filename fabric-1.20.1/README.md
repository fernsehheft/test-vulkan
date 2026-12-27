# Pyroclast for Minecraft 1.20.1

Replaces OpenGL completely. The OpenGL library is never loaded.

## Installing

Needs Fabric Loader 0.16 or newer, Java 17, and a graphics card with Vulkan 1.3.
Put `pyroclast-mc1.20.1-*.jar` into the `mods` folder. Fabric API is not needed.
It does not work together with other renderer mods such as Sodium or Iris.

## How it works

- `GlCallRedirector` rewrites every OpenGL call in the game's own rendering
  classes into a call to the method of the same name in `VkGl`, which
  implements it on Vulkan. `VkGl` and the rest of `core.gl` are in the core.
- OpenGL calls of other mods reach the same code through `GlFunctionTable` and
  `GlApi`. Mods see OpenGL 3.3 without extensions. A call that is not supported
  is logged once and has no effect, and a shader that cannot be translated draws
  nothing.
- `GlslTranslator` turns the shaders of the game, resource packs and other mods
  into Vulkan GLSL.
- `TerrainRenderer` and `IndirectBatch` replace the game's loop over chunk
  sections. All visible sections of a layer are drawn with a few indirect draws.
- `-Dpyroclast.timing=true` logs once per second where the frame time goes.

## Measurements

One run each, directly after one another, on an RTX 3060 and a Ryzen 5 5600G.
1920x1080 window, render distance 12, VSync off, five seconds per scene. The PC
was in normal use at the time, so expect other numbers elsewhere.

| Scene | OpenGL | Pyroclast |
| --- | --- | --- |
| Terrain, still camera | 265 fps, 99th percentile 8.9 ms | 1496 fps, 2.3 ms |
| Terrain, turning camera | 206 fps, 15.0 ms | 1007 fps, 5.3 ms |
| Mobs, block entities, particles | 194 fps, 10.7 ms | 632 fps, 4.6 ms |

## Not tested yet

- Other graphics cards than the RTX 3060. The scenes also run on Linux with a
  software renderer, where the Vulkan validation layer reports no errors.
- Fullscreen on Windows. It works in the Linux test.
- Most other mods. One pack of about 60 mods, among them Create, JEI, Xaero's
  maps and AsyncParticles, starts and shows its menu, a world and its overlays.

## Not supported for other mods

Geometry, tessellation and compute shaders, textures other than plain 2D ones,
multisampling, sampler objects, occlusion results (everything counts as visible),
and the old functions without shaders such as `glBegin`.

## Tests

Both scripts run the game on a hidden desktop (Windows only), so no window appears.

- `tools/run_test.py {vulkan,opengl}` visits a fixed list of scenes, saves
  screenshots of each, and measures frame times.
- `tools/run_release.py` starts the finished jar without any development tools.
