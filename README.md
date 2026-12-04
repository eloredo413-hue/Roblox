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
frame rate, sounds), Avatar (head/arms, torso and leg colours), Help and About. Hold a file in Places or Open File
to delete it. A game runs in its own process, which ends when you leave, so all of its memory is given back.

Character: physics after the 2013 humanoid (turning, landing sink and bounce, a short pause before the next jump,
climbing any ledge-like steps and trusses), the 2007-style limb animation, bevelled body parts, and sound effects.
Sounds play like the classic avatar's: a click on jumping, a whoosh while falling, looping footsteps while running,
a sound on dying. **Classic sound files:** the app doesn't include any, but it uses yours if you copy them to
`BrickPlay/sounds/` on the phone with their usual names: `button.wav` (jump), `swoosh.wav` (falling),
`bfsl-minifigfoots1.mp3` (running), `uuhhh.mp3` or `oof.ogg` (dying). On a PC with the old client installed they
are in its `content/sounds` folder. Any sound not found there uses the app's own stand-in, made by
`tools/make_sounds.py`.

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
* Old voxel terrain (2012-2014 `ClusterGridV3`): 4-stud blocks, wedges and corner wedges, the 16 terrain
  materials and water (see-through, walk-through). Wedge directions are a best guess.
* Spawn: the first SpawnLocation. Lighting: clock time (day/night) and fog.
* Kill bricks: parts named like `Kill…` / `Lava`, or with a script that sets Health to 0 or calls `BreakJoints`.

Not supported (they need the internet): custom meshes and unions (drawn as their bounding boxes), decals and
images, smooth terrain (from 2015 on), sounds from places, tools.

## BrickPlay Lite (Android 1.5 and up)

`dist/BrickPlayLite.apk` (about 345 KB) is a separate app for very old phones such as the Samsung Galaxy Spica
(Android 1.5, ARM11 at 800 MHz, 320x480). It shares the place loader, physics and Lua engine with the main app,
but draws with fixed-function OpenGL ES 1.0 (VBOs when the GPU has ES 1.1), lighting is baked into the vertex
colours, and shadows are a soft blob under the character. The controls work with one finger, since Android 1.5
has no multitouch: thumbstick bottom-left, jump bottom-right (slide onto it from the stick), drag elsewhere to
turn the camera, hold the + / - magnifier buttons (left of jump) to zoom in and out. Hardware keys also work: d-pad/trackball walks; centre, search, camera or volume-up jumps;
volume-down zooms out; Menu opens chat (`/reset` respawns); Back leaves.

Lite looks and plays like 2006-2007: a start screen styled like a games website of that time, a flat grey menu
(Chat, Help..., Exit), a player list, a vertical health bar and a chat bar in game, no bevels; 2006-style
physics (a jump keeps its direction until you land, a tilt and bounce on landing, grabbing small steps to climb),
the 2007 animation and the same sound effects. Bricks have a glossy plastic look like the 2006-2007 client's:
a highlight on faces turned to the sun and a sheen that brightens towards the top of each brick, baked into the
vertex colours so it costs nothing to draw. Dragging turns the camera like the main app (right turns right, down
looks down); the camera only moves when you drag it. Hold a file to delete it.

Places are loaded with a small heap in mind (about 16 MB on these phones), and 2006-2007 XML places of a few
thousand bricks load: the XML is read straight from the file's bytes (no copy of the whole file as text), old
physics properties nothing uses are not kept, and the 3D meshes are written into buffers of exactly the right
size. Very large places can still run out of memory, and the app says so instead of crashing. Lua scripts and
studs can be turned off on the start screen. Opening a `.rbxl` from a file manager also works.

The Places list searches the whole SD card (in the background, refreshed when you come back to the app), and
also finds places whose name a download changed, such as `game.rbxl.txt`, or saved as `.bin` / `.txt` / `.xml`
(recognised by what the file starts with).

    ANDROID_HOME=/path/to/sdk ANDROID15_JAR=/path/to/android-1.5/android.jar ./build_lite.sh
                                                 # -> build-lite/BrickPlayLite.apk

`ANDROID15_JAR` is the `android.jar` from the Android 1.5 SDK platform (`android-1.5_r04`). The code is compiled
against it so that any API newer than Android 1.5 is a compile error.

## BrickPlay GB (original Game Boy)

`dist/BrickPlay.gb` is a 32 KB demake for the original Game Boy (DMG; also runs on Game Boy Color and Advance, and
in Game Boy emulators), dressed as a 1988 home computer game. It "loads from a floppy disk", then shows the title
and a map select: a big blocky avatar on the left and a grid of four numbered map pictures on the right (Brick
Plaza, Sky Obby, Truss Towers, Brick Castle). Maps you finish get a tick. Each map is a side-scroller with studded
bricks, lava kill bricks, trusses to climb, springs and spawn-pad checkpoints. The figure swings its arms and legs
like the 2007 animation, throws its arms up in the air and brings them down slowly after landing, keeps most of its
speed through a jump like the 2006 physics, and falls apart when it dies. Sounds use the Game Boy's own sound chip.

Controls: on the map select, the D-pad moves between maps, A plays, B goes back to the title. In a map, the D-pad
walks (up/down on a truss climbs), A jumps (let go early for a lower jump), Start + Select goes back to the map
select. The bottom bar shows the map, deaths and time.

To play it on a real Game Boy, copy the `.gb` file to a flash cartridge (any that takes plain 32 KB ROMs). The
graphics, stages and figure frames are generated by `gb/gen_assets.py`; build with GBDK-2020 4.x:

    GBDK_HOME=/path/to/gbdk ./gb/build_gb.sh     # -> build-gb/BrickPlay.gb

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
    gb/                           BrickPlay GB: Game Boy demake (C for GBDK-2020, asset generator)
    app/libs                      LuaJ 3.0.1 (trimmed), MIT licence in LUAJ-LICENSE.txt

## Credits

Lua VM: [LuaJ](https://github.com/luaj/luaj) 3.0.1, Copyright (c) 2007-2014 LuaJ.org, MIT licence
(`app/libs/LUAJ-LICENSE.txt`). The app icon was supplied by the project owner.
