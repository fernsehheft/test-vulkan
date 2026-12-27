# Architecture

## Core

`core` owns everything that is plain Vulkan: instance and device selection,
memory allocation (VMA), frame pacing, deferred destruction, the swapchain and
shader compilation (shaderc). Rules for this module:

- No Minecraft or Fabric classes.
- Java 17, and only LWJGL APIs that exist in both 3.3.1 (Minecraft 1.20.1) and
  3.3.3 (Minecraft 1.21.11).

The compiled core is merged into each mod jar.

### OpenGL calls

`core/gl` implements OpenGL functions on Vulkan (`GlApi`). `GlFunctionTable`
puts them where LWJGL normally keeps the addresses of the driver's functions, so
every OpenGL call of any mod arrives there, no matter how it is made. Functions
without an implementation, and ones that fail, return 0 and are logged once.

## Shader packs

`core/shaderpack` loads packs in the OptiFine/Iris format. It was written from
the format's documentation and contains no code from those mods.

- `ShaderPack` reads the files, options and `shaders.properties`.
- `GlslTransformer` turns the programs into Vulkan GLSL. What differs between
  kinds of draws, such as where positions and matrices come from, is supplied as
  a `Glue`.
- `PackRenderer` owns the color buffers, depth textures and shadow map, and runs
  the passes. A frame is: shadow map, opaque geometry, hand, `deferred`,
  translucent geometry, `composite`, `final`.
- With `Upscaling`, `PackRenderer` works at a smaller size than the window. Its
  last picture goes through `Upscaler`, which runs the two passes of AMD FSR 1
  (enlarge, sharpen) and writes to the game's target. The game draws menus
  afterwards at full size. Block textures get a mip bias to stay detailed.
- `ShadowReach` chooses the sections for the shadow map. The choice is kept until a
  mesh changes, or the sun or the player has moved enough.
- Values that the game's vertices lack (`mc_midTexCoord`, `at_tangent`,
  `at_midBlock`) are computed in the vertex shader, which reads the other corners
  of the quad from the vertex buffer. Block numbers (`mc_Entity`) are stored in
  unused bits of the light values.

Each mod decides which program draws what (`PackSession` in 1.21.11,
`PackPrograms` in 1.20.1). If a pack fails, the world is drawn without it and
the reason appears in the chat and the log.

## Video settings

`core/settings` has the layout, drawing and input of the settings screen, without
Minecraft classes. In each mod `VideoScreen` lists the pages and `GameSetting`
connects a line to an option of the game. `Minecraft.setScreen` swaps the game's
`VideoSettingsScreen` for it, so subclasses made by other mods stay as they are,
but options that mods add to the original screen do not appear.

## Entities, items and particles

The game computes every corner of every mob, chest, item and particle on the
processor, each frame. `FastModels` and `QuadWriter` (core) write those corners
straight to memory with the same values the game would write, so shader packs and
other mods see no difference. They only step in where the vertex format is
known; anything else goes through the game's own code.

In 1.20.1 the game also starts a new draw whenever the texture changes, so a herd
of mixed animals costs hundreds of draws. `EntityGroups` collects the layers of
entities and block entities by texture and draws each group once. Translucent and
unusual layers keep their order. Renderers that `KnownRenderers` does not list,
such as those of other mods, are drawn the game's way. 1.21.11 groups by itself.
Shader packs get no id per entity yet (`entityId` is always -1). Whoever adds it has
to pass it per vertex, or switch the grouping off for packs that read it.

Each part is a `Shortcut` that can be switched off in the settings (page Engine)
or with `-Dpyroclast.fastModels=false`, `groupEntities` and `fastParticles`.

## HUD (1.20.1)

The HUD and the overlays of mods mostly show the same for several frames, but the game
runs all their code in every frame. `HudWeaver` splits the HUD into parts: the methods
that `Gui.render` calls, the code that mods inject there, and each listener for Fabric's
HUD event. `HudParts` decides for each part whether its code runs or whether the
`DrawList` (core) of an earlier frame is drawn again. The draws are made again on top of the
current world, so blending and the inverted crosshair stay right.

- The code of a part runs again after each tick, after each key press or click, and after 100 ms
  at the latest. Parts that change in between run up to 60 times a second.
- Parts that move with the world while the camera turns, such as waypoints, run in every frame
  during that time.
- A part that draws nothing always runs, because it may prepare something. A part that moves
  what comes after it, or that a `DrawList` can't repeat, always runs too.
- What a part does besides drawing is not noticed if it also draws something. If a mod shows
  wrong things, *Reuse HUD* (page Engine, or `-Dpyroclast.reuseHud=false`) switches it off.
- Mods that count how often their HUD code runs, for example to show the frame rate, would show
  too little. `HudParts` has a list of known ones, which run in every frame. Players can add
  others to `hudEveryFrame` in `config/pyroclast.properties`, separated by commas, best by the
  id of the mod. The start of a class name works too, but only for listeners of Fabric's event.

The test mod measures this and compares the pictures with `-Dtestmod.hud=true`.

## Debug display (1.20.1)

F3+K (or *Debug Display* on the page Engine) shows on the screen where the time and the memory
go, and writes the same to `logs/pyroclast-debug.txt` every 10 seconds. Versions with `-debug`
in their name show it from the start. While it is hidden, it does nothing.

- `FrameParts` measures the parts of a frame on the render thread. Waiting for the graphics card
  (`GpuWait`, core) counts for itself, wherever it happens. Block entities are measured all at once.
- `ModTimes` looks about 50 times a second from another thread at what the render thread does. The
  time belongs to the innermost mod on the stack, so these values are estimates. Our own code
  counts as Pyroclast, whoever called it.
- `UploadReads` (core) counts what the render thread reads from memory made for writing, which
  can be very slow on real graphics cards. It should be close to zero. Software drivers use normal memory
  there, so in tests only this number shows such a mistake.
- F3+J switches *Helper Cores* and compares the time with and without them while the player
  stands still. F3+U does the same with the blocks that wait (`DistantMachines`).
- The file also describes the slowest stutters: their parts, what the render thread was seen
  doing, how much of the time it had a core at all (`JavaWork`), and memory clean-ups.

## Minecraft 1.21.11

This version renders through an internal GPU abstraction (`GpuDevice`,
`CommandEncoder`, `RenderPass`). The mod supplies a Vulkan implementation of
it in `backend/` and creates the window without an OpenGL context.

- `VulkanCommandEncoder` keeps a rendering scope open while the game draws to
  the same targets. Uploads to resources that this frame has not used yet go to
  a second command buffer that runs first, so they don't interrupt drawing.
- `ShaderTranslator` turns the game's shaders, including those of resource
  packs, into Vulkan GLSL.
- `TerrainRenderer` replaces the game's loop over chunk sections. Section meshes
  share a few large buffers (`BufferArena`), and the sections in one buffer are
  drawn by a single indirect call. The shader reads the position and visibility
  of each section from an array.
  `VisibleSections` notices whether anything changed since the last frame.
- `BlockSides` (core) groups the quads of opaque section meshes by the direction
  they face, on the thread that builds the mesh. Groups that point away from the
  camera are not drawn. `EngineOptions.skipHiddenSides` switches this off.
- `GpuTimes` (core) logs how long the GPU works on each part of a frame, with
  `-Dpyroclast.gpuTimes=true`.
- `OpenGlBridge` lets OpenGL calls of other mods record into the same command
  buffer. The device, texture and buffer classes extend the game's OpenGL ones,
  because mods cast to those.
- Images keep OpenGL's bottom-up row order; only presenting flips them.

`src/harness` is a second mod, only for development, that visits fixed scenes,
takes screenshots and measures frame times. `validate.yml` can run
it on a software GPU with the Vulkan validation layer when started by hand;
pushes start no tests. `release.yml` publishes a version once when `mod_version`
in `gradle.properties` is raised on `main`.

## Minecraft 1.20.1

This version calls OpenGL through `GlStateManager` and `RenderSystem` and has no
GPU abstraction, so the mod replaces those entry points instead.
