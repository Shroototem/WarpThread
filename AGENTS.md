# WarpThread – notes for agents

A mod that shortens the time from clicking Play to the main menu. It has to work with any mod pack, on Fabric, Forge and NeoForge, for as many game versions as possible.

## Rules

- **General only.** No mod names, no special cases for a mod, in code, charts or text.
- **Never change what mods do or show.** If another mod changed the same game code, step back. The loading screen's fade stays.
- **Safe or not at all.** Keep every safe speed-up, even a small one or one that shows no gain in the plain game, because it may help with mods. Leave one out only where it is unsafe or cannot work.
- **A standalone mod.** No JVM flags, neither needed nor recommended.
- **No switch-off after a failed start.** It either works or it doesn't.
- **One file for as much as possible.** If versions or loaders come out the same, ship one file for all of them.
- Commit, push or publish only when asked. One branch on GitHub (`main`), no GitHub Actions, commits use the repository's no-reply address.
- Work on copies of the user's game instances, never on the real ones.
- Few tests: one start without the mod, one cold, one warm for each version. No screenshots.
- README and charts: short, precise, no flavor text.

## Layout

| Path | What is in it |
| --- | --- |
| `src/` | Code and tests for all loaders and versions |
| `fabric/`, `forge/`, `neoforge/` | What only that loader needs: `LoaderHooks`, `WarpThread`, the mixin plugin, its build script |
| `modlauncher/` | Class loading speed-ups for Forge and for NeoForge before 1.21.9, which share the same launcher |
| `early/` | A small file inside the NeoForge file (before 1.21.9) and the Forge file (before 1.21.1). It runs before the mods are put together and speeds that step up |
| `neoforge/processors/` | The same for NeoForge since 1.21.9 |
| `versions/<game>-<loader>/gradle.properties` | The settings of one target: Java, loader version, version range |
| `gradle/shared.gradle` | What every target has in common. Also writes the mixin lists |
| `gradle/left-out.gradle` | Which source files a game version goes without |
| `stonecutter.gradle` | The active version, and names that only changed between versions |
| `docs/` | Pictures for the README |
| `work/` | Not in the repository: test tools, results, test copies of the game. See `work/README.md` |

- The code is written for `26.2-fabric`. Differences are marked in comments: `//? if >=26.3 {`, `//? if neoforge`. Mark a difference by its real cause, the game version or the loader.
- A new mixin is found by itself. Do not write mixin lists by hand.
- Game code changed too much for a speed-up? Add its files to `left-out.gradle` for those versions.
- `CacheBytes` is the only place that needs newer Java than 17. Do not use newer syntax elsewhere.

## Build

```bash
JAVA_HOME=<a Java 25> ./gradlew build
```

Builds and tests every finished target. Versions before 1.21 are not finished and only build when they are named, such as `-Ponly=1.20.1-fabric`. The files end up in `build/libs`. After editing marked code, `./gradlew "Refresh active project"` tidies the markers.

## Testing starts

- The number that counts is the time from starting Java until the main menu is shown and nothing covers it.
- Do not measure with `-javaagent`: the class loading speed-up on Fabric switches itself off when it sees one. Attach the timer after the start.
- Nothing heavy runs while a start is timed: no builds, no decompiling, no large searches. Builds wait for the same lock as the starts (`work/bld.sh`).
- Fix a crashed start before going on to the next version. `work/mc/round.py` stops at the first one.
- An old time stays in the table until the new one is there.
- `startup-times.html` is the table of all versions. It is made by the test tools and is not part of the repository.

## Lessons

- Two threads that prepare game classes which need each other wait for each other forever. Only prepare classes that need no other part of the game.
- Drawing animated textures early broke a mod pack. Leave the order of texture uploads alone.
- On Forge, mixins cannot reach the loader's own library classes (`ModLoader`). Use classes from Forge's main file.
- A mixin hidden by `require = 0` fails without a word. Check that its effect is there.
- A `@Redirect` always gets `require = 0`, and its mixin `priority = 500`. If another mod changes the same call, that mod wins and nothing crashes. If the rest of the speed-up depends on it, switch that off too (see `LazyBlockStateStats.isOurs`). `work/req.py` lists hooks that would still crash.
- A hook inside of a method always uses `@At(value = UnlessReplaced.INVOKE)`, never `"INVOKE"`. If another mod has replaced the whole method, Mixin stops the game for the plain one, even with `require = 0`. `HEAD`, `RETURN` and `@WrapMethod` do not have this problem.
- A lock around a method that the class calls while it is set up has to be the class itself. A static field added by a mixin is still empty then.
- Try a new file in the plain game before it goes into one of the user's packs.
- Mods inside other mods hold almost none of the game files (0.2 % in a pack of 495 mods), so the file index leaves them out.
- Every loader gets every speed-up it can take. If one is left out, write down why.
- Work with game classes on Java's shared threads needs the game's class loader, see `GameLoader`. Without it Mixin fails on the first class that a mod changes.
- Forge brings MixinExtras along only since 1.21.10. Before that it is bundled (`bundle_mixinextras`).
- Forge up to 1.21.8 shows an error screen if `pack.mcmeta` has no `pack_format`.
- The original time of the big test pack is 100 s and stays that way.
- Java 17 to 24 compares every mod file with every pair of others when the loader puts the mods together: 10 s and more with 500 mods. `ModuleGraph` gets the same result in about 30 ms. Java 25 no longer has the problem.
- That step is left out on Forge since 1.21.1, because its launcher class is final, and on NeoForge since 1.21.9, because it happens inside a private method of the loader.
- "Worked out which of the N mod files see each other" in the log does not prove that the result was used. "Could not speed up how the mod files are put together" means that the launcher started over in its own way.
- The practice crash report stays where the game makes it. Moved to later, it cost 0.7 s for a forced memory clean-up and wrote a false error into the log.

## Where things stand (24 December 2026)

- The work up to here is merged into `main`.
- 26.1 to 26.4.1 and 1.21 to 1.21.11 are built, checked and timed on Fabric, Forge and NeoForge.
- 1.20.x is begun. Fabric 1.19.3 to 1.20.6 compiles and passes the tests, but has not been started yet. Fabric 1.19.3 and 1.19.4 still have hooks that do not fit (`work/chk/run.sh`).
- The settings of all targets down to 1.18 are in `versions/`. Forge and NeoForge there have not been compiled. Below 1.19.3 the game reads its files in another way, so many speed-ups have to be left out or written anew.
- Forge up to 1.20.4 runs under other names than the ones Mojang gave everything, so its build needs a step that renames.
- All 56 files were built and tested with `early/`, the new `VoxelJoin` and the practice crash report change, and 48 of them hook-checked. The other 8 have no class path list in `work/cp` yet. Of these files, only NeoForge 1.21.1 was started with their last form.
- `UnlessReplaced` came after that (25 December 2026). Fabric 26.4.1 and 1.21.1, Forge 1.21.1 and NeoForge 1.21.1 were built and started with it. All other files have to be built again.
- Pack of 495 mods on NeoForge 1.21.1, hidden screen: cold 55.9 s, warm 45.9 s (one start each). The file before took 64.0 s. The user's own runs before: 88 s without the mod, 76 s cold, 58 s warm.
- Next step, looked into but not begun: block shapes, about 4 s in that pack while blocks are registered.
  - Mods and the game's walls (before 1.21.5) seem to join the same shapes again for every block. Remember the results of `Shapes.joinUnoptimized` and `VoxelShape.optimize` by the content of the shapes until the menu is there, and hand out a fresh copy each time. `Shapes.block()` and `Shapes.empty()` have to stay the same objects. Leave it off if another mod changes these classes (`MixinNeighbours`).
  - `VoxelJoin.Columns.find` looks at every cell by itself. Whole runs of full cells would be faster.
- Left out on Forge on purpose: sending one event to several mods at once, delaying the block states' own preparation, and copying registries in the background. Other mods build on their order there.
- After the versions: look for the slowest parts of the game's own start, combine files that come out the same, update the README.
