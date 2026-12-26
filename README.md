<h1 align="center">WarpThread</h1>

<p align="center">
  A Minecraft mod that shortens the time from clicking Play to the main menu.<br>
  For Fabric, Forge and NeoForge. No setup, no JVM flags.
</p>

## Supported versions

| Minecraft | Fabric | Forge | NeoForge |
|---|:---:|:---:|:---:|
| 26.1 – 26.4.1 | ✓ | ✓ | ✓ |
| 1.21 – 1.21.11 | ✓ | ✓ <sup>1</sup> | ✓ |

<sub><sup>1</sup> Except 1.21.2, which has no Forge.</sub>

Each Minecraft version and loader has its own file. Versions 1.18 to 1.20.6 are in progress and do not work yet.

## Timings

Seconds from starting Java to the main menu.

- **Cold start:** the first one after installing WarpThread.
- **Warm start:** every one after that.

**With 442 mods**

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/startup-steps-dark.svg">
  <img alt="Startup steps with 442 mods, in seconds. Total: 23.3 on a warm start, 30.0 on a cold start, 100 without WarpThread." src="docs/startup-steps-light.svg" width="820">
</picture>

**Without other mods**, average of all supported versions

| Loader | Without WarpThread | Cold start | Warm start |
|---|---:|---:|---:|
| Fabric | 10.1 | 9.3 | 6.3 |
| Forge | 9.9 | 9.2 | 8.0 |
| NeoForge | 9.5 | 8.4 | 7.2 |

<sub>Ryzen 9 3900X, RTX 5060 Ti, Linux, game files kept in memory. Your times will differ. The 442 mods ran on NeoForge 26.1.2 with an earlier build, one to three starts each. The original step times come from slightly faster starts (97 s) and are scaled up 3% to match the 100 s average. Without other mods: one start each per version.</sub>

## How it works

- **Saves results.** What one start works out, such as file lists and fonts, is used again by the next.
- **Loads ahead.** Classes the game will need are loaded in the background.
- **Uses more cores.** Steps that can safely run side by side do.
- **Skips repeated work.** Results that are needed many times are worked out once.
- **Notices changes.** After adding, removing or updating mods, saved data that no longer fits is made again.
- **Leaves other mods alone.** If another mod changes the same game code, WarpThread steps back there.

Which speed-ups are used depends on the Minecraft version and the loader.

## Install

There are no downloads yet, so you have to build the file yourself. This needs Java 25, and also Java 21 for NeoForge 1.21 to 1.21.11.

Name your Minecraft version and loader in the last line:

```bash
git clone https://github.com/Shroototem/WarpThread.git
cd WarpThread
./gradlew build -Ponly=1.21.1-neoforge
```

Then put `build/libs/warpthread-<loader>-<minecraft>-1.0.0.jar` into your `mods` folder. No other mods are needed.

Without `-Ponly`, the files for all supported versions are built.

## Problems

Delete `.cache/warpthread` in your game folder and start again. If that does not help, [open an issue](https://github.com/Shroototem/WarpThread/issues) with your log.

## Project layout

| Folder | Content |
|---|---|
| `src` | Code for all versions and loaders |
| `fabric`, `forge`, `neoforge` | Code for one loader |
| `modlauncher` | Class loading for Forge, and for NeoForge before 1.21.9 |
| `early` | Speeds up a step before the mods load, for Forge 1.21 and NeoForge before 1.21.9 |
| `versions` | Settings for each Minecraft version and loader |
| `gradle` | Shared build scripts |

Lines that differ between versions are marked with [Stonecutter](https://stonecutter.kikugie.dev) comments, such as `//? if >=26.2`.

## License

[CC0 1.0](LICENSE)
