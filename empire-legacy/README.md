# Empire Droid: legacy launcher sources

The Empire Droid launcher (a Mafia II launcher for Android) as it ran on the earlier engine base.
It is kept here as the reference for porting onto this DroidDeck fork.

- `launcher/index.html`: the whole launcher UI (WebView). Screens: setup, game folder, settings
  (resolution, FPS 30/45/60/80/90/∞, CPU mode, render, GPU driver, picture output), controls editor,
  licences and report. The JS bridge calls live in `java/LauncherActivity.java`.
- `java/`: the Android side. It ran on top of a Winlator-family engine, so engine calls
  (`com.winlator.star.*`) must be mapped to DroidDeck's equivalents.
  - `LauncherActivity`: the bridge, engine/contents install, game folder (SAF), PhysX, play, report.
  - `LaunchConfig`: settings plus hardware → container parameters (runtime, DXVK, driver, FPS, env).
  - `HardwareProfile`: GPU/SoC detection and tier.
  - `InGameUi`: in-game overlay (loading screen, side panel, FPS cap, Foot/Car controls swap,
    exit, Vulkan and stall watchdogs).
  - `ControlsExporter`: on-screen control layouts (foot/car) to engine profiles.
  - `PhysxSetup`: runs the player's own NVIDIA PhysX installer from the game folder. It never
    bundles PhysX.
  - `GameLocator`: finds `pc/mafia2.exe`. `CrashReporter`: crash and report files.
- `icon/`: the app icon. `licenses/`: the licences page content.

Hard rules: no game files or download links in the app, no bundled PhysX, no Wine/emulator/upstream
branding visible to players, a licences page, and GPL-3.0 source published with any APK.
