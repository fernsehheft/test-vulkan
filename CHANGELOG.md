# Changelog

A version is published as a GitHub release as soon as it is on `main` and all
checks have passed. To publish one, raise `mod_version` in `gradle.properties`
and add a section here.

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
