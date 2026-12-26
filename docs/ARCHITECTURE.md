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
it and creates the window without an OpenGL context.

## Minecraft 1.20.1

This version calls OpenGL through `GlStateManager` and `RenderSystem` and has no
GPU abstraction, so the mod replaces those entry points instead.
