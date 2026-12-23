<h1 align="center">WarpThread</h1>

<p align="center">
  Big modpack, short wait.<br>
  A Minecraft mod that gets you to the main menu faster. No setup, no JVM flags.
</p>

<p align="center">
  <img alt="NeoForge 26.1.2" src="https://img.shields.io/badge/NeoForge-26.1.2-257de0?style=flat-square">
  <img alt="Fabric 26.2" src="https://img.shields.io/badge/Fabric-26.2-257de0?style=flat-square">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-666666?style=flat-square">
  <a href="https://github.com/Shroototem/WarpThread/actions/workflows/build.yml"><img alt="Build status" src="https://img.shields.io/github/actions/workflow/status/Shroototem/WarpThread/build.yml?style=flat-square"></a>
</p>

## Timings

Seconds from Java starting to the main menu, on NeoForge with a 442-mod pack (FTB Evolution 2).

- **Cold start:** the first one after installing WarpThread or changing mods.
- **Warm start:** every one after that.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/startup-steps-dark.svg">
  <img alt="Startup steps with 442 mods, in seconds. Total: 23.0 on a warm start, 30.5 on a cold start, 100 without WarpThread." src="docs/startup-steps-light.svg" width="820">
</picture>

<sub>Indented steps run at the same time. Each time comes from one to three starts. Ryzen 9 3900X, RTX 5060 Ti, Linux, game files kept in memory. Your times will differ.</sub>

## How it works

- **Remembers what it can.** File lists, textures and fonts are saved after one start and reused on the next.
- **Loads ahead.** The classes your last start needed are loaded in the background while the game is still busy. *(NeoForge)*
- **Skips repeated work.** Checks that normally run for every class only run where they matter. *(NeoForge)*
- **Notices changes.** Add, remove or update a mod and the saved data is rebuilt by itself.
- **Plays it safe.** If a start doesn't finish, the next one turns parts of WarpThread off. After two in a row, it sits the next one out.

## Install

There are no downloads yet, so build it yourself with Java 25:

```bash
git clone https://github.com/Shroototem/WarpThread.git
cd WarpThread
```

| | Build | Put this in your `mods` folder |
|---|---|---|
| **NeoForge** 26.1.2 | `cd neoforge-26.1.2 && ./gradlew build` | `neoforge-26.1.2/build/libs/warpthread-neoforge-1.0.0.jar` |
| **Fabric** 26.2 | `./gradlew build` | `build/libs/warpthread-1.0.0.jar` |

Something odd after an update? Delete `.cache/warpthread` in your game folder and start again.

## Status

- **NeoForge** is tested with the pack above. Fonts, resource files and registries match the game without WarpThread. Other packs still need testing.
- **Fabric** builds and passes its tests, but hasn't been tried in the game yet. The timings above don't apply to it.

## License

[CC0 1.0](LICENSE). Do what you like with it.
