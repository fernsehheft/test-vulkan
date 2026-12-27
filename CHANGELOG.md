# Changelog

A version is published as a GitHub release as soon as it is on `main` and all
checks have passed. To publish one, raise `mod_version` in `gradle.properties`
and add a section here.

## 0.3.0

- Shader packs in the OptiFine/Iris format now work, without Sodium or Iris.
  Open Options, Video Settings, Shader Packs, drop the pack's zip file onto the
  window and click it. Pack Options changes its settings.
- OpenGL calls of other mods: buffer textures now work.
- If a pack cannot be used, the world is drawn without it, and the reason appears
  in the chat and the log.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Known limits:**

- Packs cannot tell kinds of mobs, chests and held items apart yet, so special
  effects for single ones, such as glowing eyes, are missing.
- Fabulous graphics are not used while a pack is active.
- Other renderer mods such as Sodium or Iris do not work together with it.
- OpenGL calls of mods: see 0.2.0.

**Tested** on an NVIDIA RTX 3060 under Windows, not on AMD or Intel graphics
cards: BSL 10.1.10, Complementary Reimagined 5.10.1 and Complementary Unbound
5.10.1 on both versions. Not tested: other packs, packs together
with other mods, and long play sessions.

## 0.2.1

- 1.21.11: Fixed a crash on startup with MaLiLib and other mods that ask for the
  graphics card's name or version early.
- 1.21.11: Fixed the error "Index buffer has been closed!" in menus with many
  elements.
- 1.21.11: Fabric Loader now names Sodium, Iris and other renderer mods as
  incompatible at launch, as it already did on 1.20.1.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

Known limits are the same as in 0.2.0. Do not switch Pyroclast on or off while the
game is running.

## 0.2.0

- Fixed a crash on startup with mods that call OpenGL themselves, for example
  AsyncParticles on 1.20.1.
- OpenGL calls of other mods now run on Vulkan. A call that is not supported is
  ignored and named once in the log, instead of ending the game. What the mod
  wanted to draw may then be missing.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Known limits:**

- Other renderer mods such as Sodium or Iris do not work together with it, and
  shader packs are not supported yet.
- OpenGL calls of mods: no geometry, tessellation or compute shaders, only plain
  2D textures, no multisampling. Sampler objects have no effect, and occlusion
  queries always report that something is visible.

**Tested** on an NVIDIA RTX 3060 under Windows, not on AMD or Intel graphics
cards: a small OpenGL test mod on both versions, and on 1.20.1 a pack of about 60
mods from the start through a world to a normal exit. Not tested: published mods
on 1.21.11, long play sessions and multiplayer.

## 0.1.0

First release, for Minecraft 1.21.11 and 1.20.1 on Fabric. Experimental.

- Minecraft renders completely through Vulkan instead of OpenGL.
- Terrain is drawn in batches with indirect calls.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder. Fabric Loader 0.16 or newer and a graphics card with Vulkan 1.3
are required, Fabric API is not.

**Known limits:** Other renderer mods such as Sodium or Iris do not work together
with it, and mods that call OpenGL themselves may not work either. It has been
tested on an NVIDIA RTX 3060 under Windows, not on AMD or Intel graphics cards.
