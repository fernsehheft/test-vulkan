# Pyroclast

Fabric mods that replace Minecraft's OpenGL renderer with a Vulkan engine.

| Minecraft | Module | Java | Status |
| --- | --- | --- | --- |
| 1.21.11 | [`fabric-1.21.11`](fabric-1.21.11) | 21 | Playable in tests (RTX 3060, Windows), experimental |
| 1.20.1 | [`fabric-1.20.1`](fabric-1.20.1) | 17 | Playable in tests (RTX 3060, Windows), experimental |

This project is a public experiment: all of the code is written by an AI
(Claude), to see whether it can build a working replacement renderer. The
engine is written from scratch and contains no code from other Vulkan mods.

## Download

The mods are on the [releases page](https://github.com/fernsehheft/test-vulkan/releases/latest).
[CHANGELOG.md](CHANGELOG.md) lists what changed.

## Video settings

Options, Video Settings opens Pyroclast's own screen with all of the game's video
settings. Changes are used after pressing Apply or when leaving the screen, and
Undo takes them back. A right click goes to the previous value, and the arrow at
the end of a line goes back to the default. Typing searches the settings of all
pages, and Hide UI shows the world behind the screen.

## Shader packs

Packs in the OptiFine/Iris format can be used without Sodium or Iris:

1. Open Options, Video Settings, Shader Packs.
2. Drop the pack's zip file onto the window, or press Open Folder and put it there.
3. Click the pack. Pack Options changes its settings.

If the graphics card is too slow for a pack, set Shader Pack Upscaling in the video
settings (page Quality) or on the screen with the packs. The pack then draws fewer
pixels, and the picture is enlarged with AMD FSR 1. Menus stay sharp.

Not every pack works yet. See the limits in the [changelog](CHANGELOG.md).

## Layout

```
core/             Vulkan engine shared by both mods, no Minecraft code
fabric-1.21.11/   Mod for Minecraft 1.21.11
fabric-1.20.1/    Mod for Minecraft 1.20.1
tools/            Scripts for running the game in the background for tests
docs/             Architecture notes
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for how the parts fit together.

## Building

A JDK 21 or newer is required (JDK 25 works).

```
./gradlew build
```

The mod jars are written to `fabric-*/build/libs/`.

## License

[MIT](LICENSE)

AMD FidelityFX Super Resolution 1.0 is included unmodified, also under the MIT
license: [license](core/src/main/resources/io/github/fernsehheft/pyroclast/core/shaderpack/fsr/LICENSE.txt).
