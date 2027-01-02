# Changelog

A version is published as a GitHub release as soon as it is on `main` and all
checks have passed. To publish one, raise `mod_version` in `gradle.properties`
and add a section here.

## 0.7.0

- 1.21.11: Particles take much less processor time. Their corners are computed on the graphics card, and
  particles in the air no longer look for blocks to collide with.
- 1.21.11: Terrain takes half the graphics memory, so the graphics card has to read less for each frame.
  `packTerrain=false` in `config/pyroclast.properties` switches this off.
- 1.21.11: Leaves deep inside of trees are no longer drawn when they are more than about 50 blocks away. In forests,
  almost half of everything with holes in it was such leaves. `skipInnerLeaves=false` switches this off.
- 1.21.11: Textures of blocks are read in a faster way when texture filtering is off. The picture stays the same
  except for rounding.
- 1.21.11: Animals and monsters take less processor time: corners that sides share are computed once, and angles are
  brought into their range without a division.
- 1.21.11: New landscape in singleplayer is generated faster. Several chunks get their surface at the same time,
  strongholds are searched for when one can be near, and the noise behind the landscape takes less time. Worlds stay
  the same. `fastWorlds=false` switches this off, and it stays off with C2ME.
- Finished frames are handed to the window on a thread of their own, so the game can already prepare the next one, and
  the graphics card no longer waits for the window before it starts a frame. `presentThread=false` switches the
  thread off.
- Shader packs: Photon, Solas, Super Duper Vanilla and Rethinking Voxels work. Structures between the stages, image
  qualifiers in old versions of GLSL, the fog of old OpenGL (`gl_Fog`) and textures that a pack sets in place of a
  buffer were not or wrongly supported.
- 1.21.11: With Fabric API, shader packs recognise blocks again, so ores and lamps glow and leaves move.
- 1.21.11: Mods that draw the game's own buffers with OpenGL calls see their contents. Before, the maps of Xaero's
  Minimap and World Map stayed empty.
- Thousands of dropped items, for example below a farm, no longer slow the game down. Each item compared itself with
  all others nearby 20 times per second. Where many of the same kind lie in one spot, only the first four stacks are
  drawn. *Item Piles* in the settings (`itemPiles=false`) switches this off.
- 1.21.11: Flat items are brought in order faster.
- For finding mistakes: `-Dpyroclast.showPasses=true` shows what every pass of a shader pack has drawn, and
  `-Dpyroclast.traceGl=5` logs the first five calls of each OpenGL function.
- 1.21.11: Quads without holes, such as the top of grass blocks, are drawn like solid blocks, which are cheaper for the
  graphics card. `solidQuads=false` switches this off.

**Good to know:** A mod that changes how particles collide through `Entity.collideBoundingBox` is not asked for
particles that have only air around them. *Fast Particles* in the settings switches that off.

## 0.6.8

- 1.20.1: Fixed that conveyor belts, shafts, cogwheels and other moving parts of Create were
  invisible with a shader pack. They now throw shadows, too.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not. Nothing changed for 1.21.11.

**Good to know:** With a shader pack, Create now draws its moving parts with the normal renderers
of the game, as it does with Iris. That takes more processor time than its own fast way, which
stays in use without a shader pack. In a scene with rows of belts, the processor time per frame
rose from about 38 to 42 ms in the cloud, in one short run each. Frame rates on a real graphics
card were not measured.

**Tested** in the cloud: Both mods build and pass their unit tests. In 1.20.1, belts,
shafts, cogwheels, flywheels, fans, saws, drills, deployers, water wheels and bearings of Create
6.0.8.1 look right with BSL 10.1.10, most of them were also checked with Complementary Reimagined
r5.9.3, and some of Create 0.5.1-j with BSL. Turning the pack on and off works, and so does the game without Create.
All of this ran on a software driver, in singleplayer. Solas 3.10 showed only fog in the test
scene, and did so in 0.6.7 as well. Not tested: moving contraptions such as trains, and the
finished files on a real graphics card.

**Known limits:** See 0.6.4, 0.5.0 and 0.3.0.

## 0.6.7

- 1.20.1: Fixed a crash with every shader pack as soon as a block was being broken nearby.
- 1.20.1: Fixed that a chosen shader pack could turn itself off when entering a world or joining a
  server, with a message about `vmaCreateImage`, and had to be turned on again by hand.
- Both: If neither a shader pack nor Pyroclast's own replacement can draw something, it stays
  invisible and the reason is in the log. The game no longer ends because of it.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Tested** in the cloud: Both mods build and pass their unit tests. In 1.20.1 with Complementary
Reimagined r5.9.3, 0.6.6 shows both faults and this version does not: cracks on stone and on a
chest look right with and without upscaling, and the pack is active in every world, also when
another framebuffer is bound in the first frames. This was done without other mods and with
Create, Xaero's maps and ImmediatelyFast. All of this ran on a software driver, in
singleplayer. 1.21.11 was not played for this version; it never had the two faults. Not
tested: the finished files on a real graphics card.

**Known limits:** See 0.6.4, 0.5.0 and 0.3.0.

## 0.6.6

- 1.20.1: Less processor time for everything that mods draw point by point, such as light beams,
  screens, chains, belts and many machines. Models of blocks and items that are drawn that way
  are faster, too. The pictures stay the same. *Fast Models* on the page *Engine* switches it off.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not. Nothing changed for 1.21.11.

**Measured** in the cloud, without a graphics card: processor time per vertex fell from 55
to 112 ns to 24 to 41 ns for values written one by one, and from 72 to 11 ns for block
models. These values vary between runs. Frame rates on a real graphics card were not
measured.

**Tested** in the cloud: Both mods build and pass their unit tests. In 1.20.1, all vertex
formats of the game give the same bytes with and without the change, apart from an unused
padding byte. Particles with AsyncParticles, ImmediatelyFast and Create look as before.
Before the last small change, Create machines, three groups of mods, BSL and Complementary
were also checked. All of this ran on a software driver. Not tested: the finished files on a
real graphics card.

**Known limits:** See 0.6.4, 0.5.0 and 0.3.0.

## 0.6.5

- 1.20.1: Fixed that *Reuse HUD* from 0.6.4 could cost frame rate instead of bringing some.
  It read vertices back from memory that is made for writing only, which is very slow on real
  graphics cards.
- 1.20.1: *Reuse HUD* is now off by default, until a gain is measured on a real graphics card.
  Whoever has started 0.6.4 keeps the setting from then, which is on. It can be changed on the
  page *Engine* of the video settings.
- 1.20.1: No more black areas behind the video settings.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not. Nothing changed for 1.21.11.

**Measured:** In a large modpack on an RTX 3060, copying these vertices took about 18 % of each
frame in a place without machines, 2.5 of 13.6 ms. How much of it the fix brings back was not
measured on a graphics card yet.

**Tested** in the cloud: Both mods build and pass their unit tests. With *Reuse HUD* on and
off, 342 pairs of pictures with HUD, map and ImmediatelyFast mods match at normal speed and
below 15 FPS, except for changing F3 values and a few minimap pixels. Nothing is read back
from upload memory while the HUD is recorded. These tests ran on a software driver, so they
say nothing about the speed on a real graphics card. Not tested: the finished files on a
real graphics card.

**Known limits:** See 0.6.4, 0.5.0 and 0.3.0.

## 0.6.4

- 1.20.1: The HUD, minimaps and overlays of mods take less processor time. Their code runs
  after each tick and each key press instead of in every frame, and in between the same
  draws are made again. Can be switched off with *Reuse HUD* on the page *Engine*.
- 1.20.1: With ImmediatelyFast, the game no longer waits for the graphics card in every
  frame while it draws the HUD. Other mods that change parts of OpenGL buffers wait less, too,
  in both versions.
- Both versions: Fixed a crash when the game was closed while the video settings were open.
- Both versions: The video settings no longer read the folder of the shader packs in every
  frame.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** without a graphics card, with Xaero's maps, Jade and other overlays: the HUD took
1.35 to 1.85 ms of processor time per frame while standing and takes 0.6 to 0.7 ms now. While
walking or turning, it was 1.15 to 1.45 ms and is 0.8 to 1.0 ms. How many FPS this version
brings on a real graphics card was not measured.

**Tested** in the cloud, without a graphics card. 1.20.1: five groups of mods, two of them with
ImmediatelyFast, without errors. The HUD looks the same with and without *Reuse HUD* in 19
views each with three sets of HUD and map mods, apart from the numbers in F3 and a few
pixels of the minimap that always change. 1.21.11: closing the game in the video settings and
the name of the shader pack there were tested in the game, the finished state was only built.
Not tested: the finished files on a real graphics card, multiplayer.

**Known limits:** A mod that counts frames in its HUD code shows too few FPS while *Reuse HUD*
is on; the number in F3 is right. To solve it, close the game and add the id of the mod to
the line `hudEveryFrame=` in `config/pyroclast.properties`, several with commas between them.
If the line or the file is missing, add it. Everything else: see 0.5.0 and 0.3.0.

## 0.6.3

- 1.20.1: Higher frame rate where blocks of mods have everything drawn as soon as they are
  done, such as display boards and nixie tubes of Create. They no longer keep other blocks
  and creatures from being drawn together. This works for all mods that only fill buffers.
- 1.20.1: Beacon beams outside of the picture are skipped. The game draws all of them, also
  those behind you.
- 1.20.1: Glass, water and other translucent things are sorted faster. The order is the same.
- Both versions: Memory that was only needed while loading is given back.
- Both versions: Once a minute, the log says what takes how much memory ("Memory in MB").
  Please add such a line when you report that the game needs too much.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** without a graphics card, so draws and processor time, but no frame rates. 100
display boards and 100 nixie tubes among chests, signs and creatures took 1130 draws per
frame with 0.6.2 and take 19 now. With 144 beacons behind you, drawing blocks such as
beacons and chests took 2.5 to 5 ms per frame and takes 0.2 ms now. How many FPS that
brings was not measured.

**Tested** in the cloud, without a graphics card. 1.20.1: five groups of mods and two shader
packs, BSL and Complementary Reimagined, without errors. Beams of 144 beacons look the same
in 2700 pairs of pictures from all directions. The new sorting gave the order of the game
for all 613,000 quads that were compared. 1.21.11: the memory line was tested in the game,
the finished state was only built. Not tested: the finished files on a real graphics card,
multiplayer.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.6.2

- 1.20.1: Fixed that the game took more and more memory outside of Java's limit where
  many different translucent things are in view, such as beacons under stained glass,
  slimes and allays. Versions 0.6.0 and 0.6.1 have this fault.
- 1.20.1: Higher frame rate where there are many shadows, texts, beacon beams and other
  translucent parts. Those that look alike are drawn together, for the game and for all
  mods that draw in the usual way.
- 1.21.11: No changes.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** in a copy of a large modpack, 1920x1061, render distance 8, Ryzen 5 5600G
and RTX 3060, on a platform full of machines and belts of Create. Four rounds of 5
seconds each: 120, 128, 124 and 100 FPS when drawing as in 0.6.0, 179, 196, 199 and
153 FPS as in this version. The same place with OpenGL and without Sodium: 74, 72, 76
and 76 FPS. Not measured: OpenGL with Sodium, places without Create, and how much
0.6.2 gains over 0.6.1.

**Memory:** tested for 10 minutes without a graphics card, in a scene with 287 beacons
and 300 slimes and allays. 0.6.1 kept 1,223 MB for drawing and was still growing, this
version stayed at 50 MB. Elsewhere there is nothing to gain: 46 and 50 MB with few
translucent parts, 9 and 4 MB among machines of Create, where the whole game did not
get smaller either. One player's game with 0.6.1 took 17.7 GB with a limit of 8 GB for
Java. The cause of that is still open, and this version may not solve it.

**Tested:** five groups of mods with their own blocks and creatures played through
without a crash, among them Create, Supplementaries, Naturalist, Cobblemon and Entity
Model Features, without a graphics card. For two of them, some pictures were compared
with OpenGL.
Not tested: the finished file on a real graphics card, the video settings screen in this
version, other graphics cards than the one above, multiplayer, shader packs with this
version, and 1.21.11, which was only built.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.6.1

- 1.20.1: Higher frame rate near machines of mods such as Create. Items on belts,
  their shadows and blocks with the drawing code of a mod are now drawn together
  too, as soon as it is clear that this code allows it.
- 1.20.1: Machines cost the processor less, also when they are out of view. Video
  Settings, Engine, Fast Machines switches this off.
- 1.21.11: No changes.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** in a copy of a large modpack with Create, 1920x1061, render distance 8,
Ryzen 5 5600G and RTX 3060, while other programs were running: a platform with 13
belts full of items, 216 chutes, depots, cogwheels and beacons. Three rounds of 8
seconds each: 119, 126 and 133 FPS as in 0.6.0, 170, 184 and 181 FPS with both
changes, of which most comes from drawing together. Real bases with far more machines
were not measured yet; there the machines themselves need much of the time.

**Tested** on the same computer only: pictures of that platform compared, and five
groups of mods with their own blocks and creatures played through without a crash,
among them Create, Supplementaries, Naturalist, Cobblemon and Entity Model Features.
Not tested: other graphics cards, multiplayer, shader packs with this version, and
1.21.11, which was only built.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.6.0

- Mobs, chests and other special blocks, items and particles are prepared for the
  graphics card with less processor work. The picture stays the same.
- 1.20.1: Creatures and chests that look alike are drawn together. Creatures and
  blocks of mods with their own drawing code are drawn as before.
- Video Settings, Engine has a switch for each part: Fast Models, Fast Particles,
  and in 1.20.1 Group Entities.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** without other mods, 1920x1061, render distance 16, Ryzen 5 5600G and
RTX 3060, runs of 12 seconds with the switches off and on. 1.20.1, one run each on
0.4.1: many creatures 305 and 631 FPS, many particles 222 and 461. 1.21.11, one run
each on 0.4.1 and on 0.5.2: creatures 711 and 746, then 523 and 800; particles 299
and 327, then 262 and 351. So 1.21.11 gains less, and how much varies a lot. Scenes
with few creatures were not measured.

**Tested** on the same computer only: about 50 creatures and 20 blocks in both
versions, pictures with the switches on and off compared, also with the shader pack
Complementary Reimagined (on 0.4.1). 1.21.11 also with a copy of a modpack of 29
mods, among them Lux Client, without the game HUD in view. The 1.20.1 pictures were
taken on 0.5.2, its jar of this version was only built.
Not tested: other graphics cards, multiplayer, and long play sessions.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.5.3

- 1.20.1: Higher frame rate. Sides of blocks that point away from the camera are
  left out. Video Settings, Engine, Skip Hidden Sides switches it off.
- 1.20.1: Many more mods were tested, see its README. Physics Mod shows its broken
  blocks, falling creatures and cloth since 0.5.2.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** on 1.20.1 without other mods, 1920x1061, Ryzen 5 5600G and RTX 3060,
average of two runs of 10 seconds with the switch off and on: turning at render
distance 32 went from 553 to 726 FPS, turning at 16 from 1486 to 1735, flying at 16
from 1307 to 1474. With many creatures in view nothing changed (313), and short
drops while flying are as frequent as before.

**Tested** on the same computer only, with 1.20.1: test scenes, the shader pack BSL,
Create, Cobblemon, Farmer's Delight and Immersive Aircraft. The other mods in the
README ran with versions 0.4.0 to 0.5.2. 1.21.11 was only built for this version.
Not tested: other graphics cards, multiplayer, and long play sessions.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.5.2

- 1.21.11: Xaero's Minimap shows the map again instead of wrong pictures. Other
  mods that choose the texture of a single draw with OpenGL benefit too.
- 1.21.11: Less processor work while looking around, because the visible terrain is
  looked at once instead of up to four times when the view changes.
- Mods can use 3D textures and attributes without an array.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** on 1.21.11 at render distance 32 with a modpack of about 30 mods,
1920x1080, Ryzen 5 5600G and RTX 3060, 10 seconds each: 423 and 430 FPS, 427 before
this change, so no gain could be measured there. Two runs that started sooner after
joining the world gave 369 and 377.

**Tested** on the same computer only: that modpack, test scenes compared with
OpenGL, and a small shader pack on 1.21.11. Not tested: other graphics cards,
multiplayer, and long play sessions. 1.20.1 was only built for this version.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.5.1

- The video settings have a new look: pages on the left, thin sliders, and a search
  for settings of all pages. An arrow at the end of a line goes back to the
  default, Hide UI shows the world behind the screen, and Shader Packs is a tab at
  the top.
- Resolutions are now chosen from a list, and only while Fullscreen is on.
- 1.20.1: The world behind the video settings is blurred.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Tested** in both versions on one computer (RTX 3060, Windows), without other
mods: all pages, search, changing and applying the render distance, the list of
resolutions, Hide UI, and the way to the shader packs. Not tested in the game:
every single setting, fullscreen, and the screen together with other mods.

**Known limits:** see 0.5.0 and 0.3.0.

## 0.5.0

- Upscaling for shader packs: the pack draws fewer pixels, and AMD FSR 1 enlarges
  the picture. Menus, hotbar and texts stay sharp. There are four levels, and it
  is off at first. Choose it in Video Settings, Quality, or on the screen with the
  shader packs.
- 1.20.1: Shader packs need less processor time, because the terrain for the shadow
  map is chosen again only when something changes. 1.21.11 got the same change.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** with Complementary Unbound on a Ryzen 5 5600G and an RTX 3060, with
other programs running, 4 to 8 seconds per value:

| FPS | Off | Ultra Quality | Quality | Balanced | Performance |
| --- | --- | --- | --- | --- | --- |
| 1.21.11, 1280x720, distance 16 | 202 | 238 | 260 | 277 | 296 |
| 1.20.1, 1920x1061, distance 12, landscape | 120 | 145 | 165 | 177 | 193 |
| 1.20.1, the same, near animals | 153 | 180 | 198 | 202 | 196 |

The values for 1.20.1 are from just before the changes of 0.4.1 were merged. A run
with this version gave the same for the landscape with Quality to Performance, but
was slowed down for a while in between, and showed no gain near the animals.

**Tested** on the same computer only: pictures of all levels in both versions with
that pack. Not tested with upscaling: other packs, and other graphics cards.

**Known limits:** Upscaling helps only if the graphics card is what limits the FPS.
Fine details such as leaves get softer, most of all with Performance. For the rest,
see 0.3.0.

## 0.4.1

- 1.20.1: Higher frame rate, above all when flying or looking around with many
  visible chunks, and fewer short drops.
- 1.20.1: Create's moving parts are now drawn by the graphics card.
- 1.20.1: Modern UI now starts. For other mods, texture arrays, sampler objects
  and changing buffers without binding them now work, and mods see OpenGL 3.3
  instead of 3.2.
- 1.21.11: Higher frame rate at large render distances. Sides of blocks that point
  away from the camera are left out. Video Settings, Engine, Skip Hidden Sides
  switches it off.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** on 1.20.1, one run each, on a Ryzen 5 5600G and an RTX 3060 with
other programs running. In a modpack of about 60 mods at 1920x1080 and render
distance 13: 203 to 257 FPS in seven scenes (OpenGL: 69 to 132 in the same
scenes, two of which stood at another place). Without other mods: 1190 FPS when
flying at distance 16 (0.2.1: 641), 529 FPS when turning at distance 32 (0.2.1:
200).

**Tested** on the same computer only, not on AMD or Intel graphics cards: that
modpack, the shader pack BSL, Modern UI, and Distant Horizons in a flat world on
1.20.1, and pictures compared with OpenGL and a small shader pack on 1.21.11. Not
tested: moving fluids of Create, large shader packs on 1.21.11 with this version,
the Vulkan validation layer on 1.21.11, multiplayer, and long play sessions.

**Known limits:** see 0.3.0.

## 0.4.0

- Options, Video Settings now opens Pyroclast's own screen, with all of the
  game's video settings, an explanation for each, and Shader Packs. Changes are
  used after pressing Apply or when leaving the screen, and Undo takes them back.
  Options that other mods add to the original screen do not appear in it.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Tested** in both versions on one computer (RTX 3060, Windows), without other
mods: all pages of the new screen, changing and applying the render distance, and
the way to the shader packs. Not tested in the game: every single setting,
fullscreen, and the screen together with other mods.

**Known limits:** see 0.3.0.

## 0.3.1

- 1.21.11: Higher frame rate, above all with many visible chunks. The terrain is
  only prepared again when something changes, instead of in every frame.
- 1.20.1: No changes.

**Which file?** `pyroclast-mc1.21.11-…jar` for Minecraft 1.21.11 (Java 21),
`pyroclast-mc1.20.1-…jar` for Minecraft 1.20.1 (Java 17). Put it into the
`mods` folder and remove the older version. Fabric Loader 0.16 or newer and a
graphics card with Vulkan 1.3 are required, Fabric API is not.

**Measured** once each for 10 seconds in a world with a modpack of about 30 mods,
1920x1080, on a Ryzen 5 5600G and an RTX 3060, with other programs running:
864 FPS at render distance 15 (0.2.1: 579, OpenGL: 228), and 295 FPS at render
distance 32 (OpenGL: 77). A later run at distance 32 with more load from other
programs reached 215 FPS.

**Tested** on the same computer only, not on AMD or Intel graphics cards:
pictures compared with OpenGL in all three dimensions, flying through new
terrain, and a small shader pack. Not tested: the Vulkan validation layer, and
large shader packs with this version.

**Known limits:** see 0.3.0.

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
