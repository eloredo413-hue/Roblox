# BrickPlay

An original, offline 3D player for `.rbxl` / `.rbxlx` place files, for **Android 4.0.3 (version 15) and newer**.
No internet, account or server is needed, and none of Roblox's code or assets are included: the loader, renderer,
physics, character, textures and interface were all written for this project.

`dist/BrickPlay.apk` is a ready-to-install build (about 100 KB).

## Playing

1. Install `dist/BrickPlay.apk` (allow "Unknown sources").
2. Put place files in `BrickPlay/` on the phone's storage (or `Download/`), or use **Open file…**.
   Opening a `.rbxl` from a file manager also works.
3. Two demo places are built in: **Starter Plaza** (XML format) and **Sky Obby** (binary format).

Controls: thumbstick bottom-left, jump button bottom-right, drag the right side to turn the camera, pinch to zoom.
**Leave** asks before leaving; **Chat** shows a speech bubble over your character (type `/reset` to respawn).

Settings on the start screen: classic studs on plain plastic parts, stencil shadows, frame-rate display.

## What loads

* Binary places (`<roblox!`, LZ4- and zstd-compressed chunks) and XML places, including old XML `.rbxl` files.
* Parts, wedges, corner wedges, trusses, spawn locations, seats, cylinders and balls; `SpecialMesh` / `BlockMesh` /
  `CylinderMesh` brick, wedge, sphere and cylinder shapes with their scale; colours (Color3 or old BrickColor numbers),
  transparency, materials (each drawn with an original texture), top/bottom stud and inlet surfaces, CanCollide.
* Spawn: the first SpawnLocation. Lighting: clock time (day/night) and fog.
* Kill bricks: parts named like `Kill…` / `Lava`, or with a script that sets Health to 0 or calls `BreakJoints`.

Not supported (they need the internet or a full scripting engine): Lua scripts in general, custom meshes and
unions (drawn as their bounding boxes), decals and images, smooth terrain, sounds, tools.

## Building

Needs a JDK (17+) and the Android SDK command-line tools (`platforms;android-34` or newer, `build-tools;35.0.0`).

    ANDROID_HOME=/path/to/sdk ./build.sh        # -> build/BrickPlay.apk

No Gradle is used; `build.sh` runs aapt2, javac, d8, zipalign and apksigner directly. The first build creates a
local `debug.keystore`.

`tools/make_demo_maps.py` regenerates the demo places. `tools/preview/Preview.java` renders a place to a PNG on a
desktop using the same mesh data, textures, lighting and stencil shadows as the game.

## Layout

    app/src/com/brickplay/io      place file readers (binary, XML, LZ4, zstd)
    app/src/com/brickplay/world   parts, shapes, materials, collision
    app/src/com/brickplay/render  meshes, textures, stencil shadow volumes, GL helpers
    app/src/com/brickplay/game    character physics, renderer, input
    app/src/com/brickplay/ui      start screen, game screen, HUD
