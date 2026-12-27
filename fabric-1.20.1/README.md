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
- `BlockSides` in the core sorts the quads of each section by the side they face, so
  that those that point away from the camera are left out. Video Settings, Engine
  switches it off.
- `SectionSet` replaces the game's test of which sections are in view, and
  `SectionMeshes` keeps what a section draws in one place.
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

The numbers above are from version 0.1.0. Version 0.4.1 in a modpack of about 60
mods, on the same computer at 1920x1080 and render distance 13, one run each:

| Scene | OpenGL | Pyroclast |
| --- | --- | --- |
| Terrain, still camera | 84 fps | 247 fps |
| Terrain, turning camera | 69 fps | 219 fps |
| Mobs, block entities, particles | 84 fps | 257 fps |
| Machines and objects of mods | 91 fps | 252 fps |

## Not tested yet

- Other graphics cards than the RTX 3060. The scenes also run on Linux with a
  software renderer, where the Vulkan validation layer reports no errors.
- Fullscreen on Windows. It works in the Linux test.
- Multiplayer, and long sessions with mods.
- The ocean of Physics Mod.
- Moving fluids of Create.

## Tested with other mods

A pack of about 60 mods, and the mods below in small groups. The test visits menus,
settings and a flat world, presses the keys that the mods add and, for mods with
content, looks at some of their blocks and creatures.

- Look: Physics Mod, ImmediatelyFast, ModernFix, EntityCulling, More Culling,
  LambDynamicLights, Continuity, Entity Texture and Model Features, 3D Skin Layers,
  Not Enough Animations, Fabric Seasons, FabricSkyBoxes, Distant Horizons
- Camera and building: First Person, Freecam, Shoulder Surfing, Replay Mod, Axiom,
  Litematica, MiniHUD, Tweakeroo, Exposure
- Maps, menus, HUD: Xaero's maps, JourneyMap, FancyMenu, Modern UI, Jade, AppleSkin,
  BetterF3, Blur, Legendary Tooltips, Essential, Controlify
- Items: JEI, REI, EMI, Trinkets, Waystones, CIT Resewn
- Effects and sound: Visuality, Particle Rain, Effective, Simple Voice Chat, Sound
  Physics Remastered
- Speed: Lithium, FerriteCore, Krypton, C2ME, Debugify
- Content: Create, Cobblemon, Supplementaries, Biomes O' Plenty, Naturalist,
  Handcrafted, Farmer's Delight, Immersive Aircraft

Mods that replace the terrain renderer or load shader packs, such as Sodium, Iris
and Indium, cannot be used. Pyroclast loads shader packs itself.

## Not supported for other mods

Geometry, tessellation and compute shaders, cube textures, drawing into 3D
textures, multisampling, occlusion results (everything counts as visible), and
the old functions without shaders such as `glBegin`. Such calls have no effect, so an
effect of a mod may be missing, but the game goes on.

## Tests

Both scripts run the game on a hidden desktop (Windows only), so no window appears.

- `tools/run_test.py {vulkan,opengl}` visits a fixed list of scenes, saves
  screenshots of each, and measures frame times.
- `tools/run_release.py` starts the finished jar without any development tools.
