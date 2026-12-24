<h1 align="center">WarpThread</h1>

<p align="center">
  Big modpack, short wait.<br>
  A Minecraft mod that gets you to the main menu faster. No setup, no JVM flags.
</p>

<p align="center">
  <img alt="NeoForge 26.1.2" src="https://img.shields.io/badge/NeoForge-26.1.2-257de0?style=flat-square">
  <img alt="Fabric 26.2" src="https://img.shields.io/badge/Fabric-26.2-257de0?style=flat-square">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-666666?style=flat-square">
</p>

## Timings

Seconds from Java starting to the main menu, on NeoForge with a 442-mod pack (FTB Evolution 2).

- **Cold start:** the first one after installing WarpThread.
- **Warm start:** every one after that. The first one after changing mods comes close to it.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/startup-steps-dark.svg">
  <img alt="Startup steps with 442 mods, in seconds. Total: 23.3 on a warm start, 30.0 on a cold start, 100 without WarpThread." src="docs/startup-steps-light.svg" width="820">
</picture>

<sub>Each time comes from one to three starts. The original step times were measured in slightly faster starts (97 s) and scaled up 3% to match the 100 s average. Ryzen 9 3900X, RTX 5060 Ti, Linux, game files kept in memory. Your times will differ.</sub>

## How it works

- **Remembers what it can.** File lists, textures and fonts are saved after one start and reused on the next.
- **Loads ahead.** The classes your last start needed are loaded in the background while the game is still busy.
- **Skips repeated work.** Checks that normally run for every class only run where they matter. *(NeoForge)*
- **Notices changes.** Add, remove or update a mod and only the saved data that no longer fits is rebuilt.

## Install

There are no downloads yet, so build it yourself with Java 25:

```bash
git clone https://github.com/Shroototem/WarpThread.git
cd WarpThread
./gradlew build
```

The mod files are then in `build/libs`. Put the one for your game in your `mods` folder:

| Game | Loader | File |
|---|---|---|
| 26.2 | Fabric | `warpthread-fabric-26.2-1.0.0.jar` |
| 26.1.2 | NeoForge | `warpthread-neoforge-26.1.2-1.0.0.jar` |

Something odd after an update? Delete `.cache/warpthread` in your game folder and start again.

## Status

- **NeoForge** is tested with the pack above. Fonts, resource files and registries match the game without WarpThread. Other packs still need testing.
- **Fabric** starts fine with a 34-mod pack. The timings above don't apply to it.

## Project layout

| Folder | What's in it |
|---|---|
| `src` | The code all versions share |
| `fabric`, `neoforge` | Code for one mod loader only |
| `versions` | Settings for each game version and loader |

Lines that differ between versions are marked with [Stonecutter](https://stonecutter.kikugie.dev) comments, such as `//? if >=26.2`.

## License

[CC0 1.0](LICENSE). Do what you like with it.
