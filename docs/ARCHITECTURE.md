# Architecture

## Core

`core` owns everything that is plain Vulkan: instance and device selection,
memory allocation (VMA), frame pacing, deferred destruction, the swapchain and
shader compilation (shaderc). Rules for this module:

- No Minecraft or Fabric classes.
- Java 17, and only LWJGL APIs that exist in both 3.3.1 (Minecraft 1.20.1) and
  3.3.3 (Minecraft 1.21.11).

The compiled core is merged into each mod jar.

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
- Images keep OpenGL's bottom-up row order; only presenting flips them.

`src/harness` is a second mod, only for development, that visits fixed scenes,
takes screenshots and measures frame times. `validate.yml` runs it on a software
GPU with the Vulkan validation layer for every push.

## Minecraft 1.20.1

This version calls OpenGL through `GlStateManager` and `RenderSystem` and has no
GPU abstraction, so the mod replaces those entry points instead.
