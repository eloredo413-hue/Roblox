# BrickPlay

An original, offline 3D player for `.rbxl` / `.rbxlx` place files, for **Android 4.0.3 (version 15) and newer**.
No internet, account or server is needed, and none of Roblox's code or assets are included: the loader, renderer,
physics, character, textures, Lua API and interface were all written for this project (Lua itself is LuaJ, see below).

`dist/BrickPlay.apk` is a ready-to-install build (about 400 KB).

## Playing

1. Install `dist/BrickPlay.apk` (allow "Unknown sources").
2. Put place files in `BrickPlay/` on the phone's storage (or `Download/`) and open **Places**, or use **Open File**:
   a built-in file browser that lists folders and `.rbxl` / `.rbxlx` / `.rbxm` / `.rbxmx` files on every storage
   (it works on phones whose own picker only offers Gallery and Music). Opening a `.rbxl` from a file manager also works.
3. Two demo places are built in: **Starter Plaza** (XML format) and **Sky Obby** (binary format).

Controls: thumbstick bottom-left, jump button bottom-right, drag the right side to turn the camera, pinch to zoom,
tap a part to click its ClickDetector. **Leave** asks before leaving; **Chat** shows a speech bubble over your
character (type `/reset` to respawn, `/output` to show script output and errors).

The home screen has Places (with search), Open File, Settings (run Lua scripts, stencil shadows, classic studs,
frame rate), Avatar (head/arms, torso and leg colours), Help and About.

## Lua scripts

`Script`s in the Workspace and ServerScriptService run in an embedded Lua 5.1 VM (LuaJ), as the local server and
client at once, with a single player called Player1. Supported: `game`/`workspace`/services, `Instance.new`,
properties of parts, models, humanoids and lighting, `Touched`/`TouchEnded`, `ClickDetector`, `Changed`,
`ChildAdded`, `Died`, `HealthChanged`, `PlayerAdded`, `CharacterAdded`, `Chatted`, RunService events,
`wait`/`spawn`/`delay`/`task.*`, Vector3, CFrame, Color3, BrickColor, UDim2, Ray, Enum, leaderstats (shown on the
leaderboard), Message and Hint, TweenService, Debris, Bindable/Remote events and functions, raycasts.
Parts moved by scripts are redrawn, collided with and cast shadows; unanchored ones made by scripts fall.

Limits: no full rigid-body physics (welds, constraints, bodies), no GUI objects, sounds or assets from the
internet, no data stores. A loop without `wait()` blocks the game. Scripts can't reach files, the network or Java.
Turn scripts off in Settings to fall back to name-based kill bricks.

## What loads

* Binary places (`<roblox!`, LZ4- and zstd-compressed chunks) and XML places, including old XML `.rbxl` files.
* Parts, wedges, corner wedges, trusses, spawn locations, seats, cylinders and balls; `SpecialMesh` / `BlockMesh` /
  `CylinderMesh` brick, wedge, sphere and cylinder shapes with their scale; colours (Color3 or old BrickColor numbers),
  transparency, materials (each drawn with an original texture), top/bottom stud and inlet surfaces, CanCollide.
* Spawn: the first SpawnLocation. Lighting: clock time (day/night) and fog.
* Kill bricks: parts named like `Kill…` / `Lava`, or with a script that sets Health to 0 or calls `BreakJoints`.

Not supported (they need the internet): custom meshes and unions (drawn as their bounding boxes), decals and
images, smooth terrain, sounds, tools.

## BrickPlay Lite (Android 1.5 and up)

`dist/BrickPlayLite.apk` (about 240 KB) is a separate app for very old phones such as the Samsung Galaxy Spica
(Android 1.5, ARM11 at 800 MHz, 320x480). It shares the place loader, physics and Lua engine with the main app,
but draws with fixed-function OpenGL ES 1.0 (VBOs when the GPU has ES 1.1), lighting is baked into the vertex
colours, and shadows are a soft blob under the character. The controls work with one finger, since Android 1.5
has no multitouch: thumbstick bottom-left, jump bottom-right (slide onto it from the stick), drag elsewhere to
turn the camera. Hardware keys also work: d-pad/trackball walks; centre, search, camera or volume-up jumps;
volume-down zooms out; Menu opens chat (`/reset` respawns); Back leaves.

Places are loaded with a small heap in mind (about 16 MB on these phones). Very large places can still run out
of memory, and the app says so instead of crashing. Lua scripts and studs can be turned off on the start screen.

    ANDROID_HOME=/path/to/sdk ANDROID15_JAR=/path/to/android-1.5/android.jar ./build_lite.sh
                                                 # -> build-lite/BrickPlayLite.apk

`ANDROID15_JAR` is the `android.jar` from the Android 1.5 SDK platform (`android-1.5_r04`). The code is compiled
against it so that any API newer than Android 1.5 is a compile error.

## Building

Needs a JDK (17+) and the Android SDK command-line tools (`platforms;android-34` or newer, `build-tools;35.0.0`).

    ANDROID_HOME=/path/to/sdk ./build.sh        # -> build/BrickPlay.apk

No Gradle is used; `build.sh` runs aapt2, javac, d8, zipalign and apksigner directly. The first build creates a
local `debug.keystore`.

`tools/make_demo_maps.py` regenerates the demo places. `tools/preview/Preview.java` renders a place to a PNG on a
desktop using the same mesh data, textures, lighting and stencil shadows as the game.
`tools/make_home_city.py` builds the city place and renders the home-screen backdrop
(`app/res/drawable-nodpi/home_city.jpg`) with it.

## Layout

    app/src/com/brickplay/io      place file readers (binary, XML, LZ4, zstd)
    app/src/com/brickplay/world   parts, shapes, materials, collision
    app/src/com/brickplay/render  meshes, textures, stencil shadow volumes, GL helpers
    app/src/com/brickplay/game    character physics, renderer, input
    app/src/com/brickplay/script  Lua engine bridge: instance API, signals, data types
    app/src/com/brickplay/ui      home screen, file browser, game screen, HUD
    lite/src/com/brickplay/lite   BrickPlay Lite: ES 1.x renderer, one-finger controls, screens
    app/libs                      LuaJ 3.0.1 (trimmed), MIT licence in LUAJ-LICENSE.txt

## Credits

Lua VM: [LuaJ](https://github.com/luaj/luaj) 3.0.1, Copyright (c) 2007-2014 LuaJ.org, MIT licence
(`app/libs/LUAJ-LICENSE.txt`). The app icon was supplied by the project owner.
