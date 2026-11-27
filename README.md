# DMZCA Perf Fix

[![CurseForge](https://img.shields.io/badge/CurseForge-Download-F16436?style=for-the-badge&logo=curseforge&logoColor=white)](https://www.curseforge.com/minecraft/mc-mods/dmzca-perf-fix)
[![Minecraft 1.20.1](https://img.shields.io/badge/Minecraft-1.20.1-62B47A?style=for-the-badge)](https://www.curseforge.com/minecraft/mc-mods/dmzca-perf-fix)
[![Forge 47+](https://img.shields.io/badge/Loader-Forge%2047%2B-1E3A5F?style=for-the-badge)](https://files.minecraftforge.net/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue?style=for-the-badge)](LICENSE)

> **Official Download (CurseForge):** https://www.curseforge.com/minecraft/mc-mods/dmzca-perf-fix

A lightweight **client + server** Mixin/ASM performance companion mod (`modId: dmzcapf`) for **DMZCA (Dragon Mine Z + MCA Unified `0.5.x`)**, **DragonMineZ (`2.x`)**, and **DMZ Ultra (`0.5+` / `0.6+` / `0.7.0+`)** on **Minecraft Forge 1.20.1**.

Eliminates severe village **TPS and FPS lag**, camera-pan stutters, and GC spikes without altering gameplay mechanics.

---

## Real-World Benchmark Progression (Spark Profiler)

Tested on **Minecraft 1.20.1 Forge** inside populated **MCA + DMZCA villages** (`DMZCA 0.5.2` + `DragonMineZ 2.2.1` + `DMZ Ultra 0.6.1`):

### Overall Village FPS Summary

| Stage | Village FPS | Main Bottleneck Status |
|---|---:|---|
| **No Fix** *(Vanilla DMZCA `0.5.2`)* | **`~23 FPS`** | Severe server & client reflection storms (`MethodList.filter`, `NoSuchMethodException`), plus 100% CPU-choked Render thread |
| **With `v1.0.0`** *(Reflection Cache)* | **`~50 FPS`** *(volatile, spikes up to `178.87 ms`)* | Server reflection fixed (**-72% to -85%** DMZCA server tick), but client Render thread still saturated by eager `StatsData`/`CustomHair` allocations per villager bone |
| **With `v1.1.0`** *(Reflection + Render Fix)* | **`80–110 FPS`** *(rare dips to `~56 FPS` with F3 open)* | Render thread CPU unblocked (`16.04%` OpenGL/SwapBuffers headroom), `StatsData.<init>()` reduced to **`0.00%`** |

### Server Thread Benchmarks — No Fix vs. `v1.0.0` (+ `v1.1.0`)

| Server Thread Metric (Village) | No Fix ([`6sTXHhQhBg`](https://spark.lucko.me/6sTXHhQhBg)) | With `v1.0.0` ([`vHf6pgYi4t`](https://spark.lucko.me/vHf6pgYi4t)) | Reduction |
|---|---:|---:|---:|
| **DMZCA (`dmzmcaunified`) total tick** | `44.06%` | **`12.52%`** *(avg `6.76%`)* | **-72% to -85%** |
| **`PotaraBreedingRuntime.onNpcTick`** | `17.65%` | **`0.96%`** | **-95%** |
| **`NpcCombatStats.onLivingTick`** | `18.61%` | **`1.31%`** | **-93%** |
| **`McaGeneticsRuntime.invoke`** | `15.41%` | **`1.19%`** | **-92%** |
| **`NpcTrainingSystem.onTick`** | `14.09%` | **`3.50%`** *(avg `2.10%`)* | **-75%+** *(further throttled in `v1.1.0`)* |
| **`VillagerEntityMCA.tick`** | `48.15%` | **`21.17%`** *(avg `11.13%`)* | **-56% to -77%** |
| **Reflection garbage (`MethodList.filter` / `fillInStackTrace`)** | `17.08%+` | **`~0%`** | **Eliminated** |

### Client `Render thread` Benchmarks — `v1.0.0` vs. `v1.1.0`

| Render Thread Metric (Village) | `v1.0.0` ([`JFS2dBc7Pz`](https://spark.lucko.me/JFS2dBc7Pz)) | `v1.1.0` ([`DaFbeTwDYz`](https://spark.lucko.me/DaFbeTwDYz)) | Reduction |
|---|---:|---:|---:|
| **`StatsData.<init>()`** *(eager `.orElse` bug)* | `20.53%` | **`0.00%`** (`0 ms`) | **-100%** |
| **`CustomHair.<init>()`** | `20.00%` | **`0.00%`** (`4 ms`) | **-99.98%** |
| **`DMZRacePartsLayer` (total)** | `17.93%` | **`1.08%`** | **-94.0%** (`16.6×` faster) |
| **`NativeMcaRenderEvents` (DMZCA Villagers)** | `37.70%` | **`15.84%`** | **-58.0%** (`2.4×` faster) |
| **`DMZPlayerRenderer.render` (total)** | `44.94%` | **`19.76%`** | **-56.0%** |
| **`DMZHairLayer` (3D voxel hair)** | `5.34%` | **`2.82%`** *(drops to `2.2%`)* | **-47.2%** |
| **`FormPartsLayer` (DMZ Ultra)** | `3.18%` | **`1.29%`** *(drops to `0.9%`)* | **-59.4%** |
| **`NativeHybridTailRig` (DMZCA tails)** | `2.42%` | **`0.68%`** | **-71.9%** |
| **Total Entity Rendering (`EntityRenderDispatcher`)** | `41.29%` | **`21.74%`** | **-47.3%** |
| **CPU Headroom (`GLFW / OpenGL / SwapBuffers`)** | `~0%` *(CPU-choked)* | **`16.04%`** | **Unblocked** |

---

## What This Mod Fixes

1. **Eliminates Eager `StatsData` / `CustomHair` Allocations (`v1.1.0`):** Rewrites all 13 eager `.orElse(new StatsData(player))` sites across 6 DragonMineZ client render classes (`DMZRacePartsLayer` ×6, `DMZRenderHand` ×3, `DMZPlayerRenderer`, `DMZSkinLayer`, `DMZThirdPartyLayerForwarder`, `DMZCustomArmorLayer`) to zero-allocation lazy lookups.
2. **Lock-Free Reflection Caching (`v1.0.0` + `v1.1.0`):** Rewrites 1,174+ uncached reflection calls and replaces 57 hot reflection helpers across 144 DMZCA classes with a lock-free `ClassValue`-backed cache (`73.3×` faster in microbenchmarks) and stackless negative results.
3. **Automatic Mojmap → Forge 1.20.1 SRG Fallback (`v1.1.0`):** Automatically resolves Mojang-mapped reflection lookups (e.g., `CompoundTag.getCompound` → `m_128469_`, `putInt` → `m_128405_`, `put` → `m_128365_`, `width`/`height` → `f_96543_`/`f_96544_`), eliminating `KiControlBridge` `NoSuchMethodException` log spam.
4. **Smart Villager 3D Hair Distance LOD (`v1.1.0`):** Applies distance LOD **exclusively to DMZCA villager puppets (`NativeMcaPuppet`)**, keeping real players and UI portraits 100% untouched:
   - `0–8` blocks: full sub-pixel voxel hair detail (`pixelFace` → `emitCell`) + `1` physics substep up to `12` blocks.
   - `8–28` blocks: full 3D hair blocks without heavy per-cell sub-pixel CPU subdivision.
   - `> 28` blocks (world render only): skips 3D voxel hair mesh emission on distant villagers.
5. **Per-Entity Lock-Free Cache for DMZ Ultra `FormPartsLayer` (`v1.1.0`):** Replaces the 1-slot static `lookOf` cache thrashing with an immutable `AtomicReferenceArray` per-entity cache.
6. **Server-Side `GenomeBridge.onTick` Archive Throttle (`v1.1.0`):** Redirects per-tick `GeneticLineageArchive.captureNow` to DMZCA's staggered 128-tick `capture`.

---

## Optional JVM Tuning Flags

| JVM Flag | Default | Description |
|---|---:|---|
| `-Ddmzca.hairLodDistanceBlocks` | `28` | Max distance (blocks) to render 3D voxel hair on `NativeMcaPuppet` villagers |
| `-Ddmzca.hairPixelDetailBlocks` | `8` | Max distance (blocks) for sub-pixel voxel hair subdivision on villagers |
| `-Ddmzca.hairPhysicsBlocks` | `12` | Max distance (blocks) for villager hair physics updates (`1` substep) |

See [CHANGELOG_v1.1.0.md](CHANGELOG_v1.1.0.md) for the complete version release notes.

---

## Requirements & Compatibility

- **Minecraft:** `1.20.1` — **Forge `47+`**
- **Supported Companion Mods** *(all optional — patches apply automatically only for mods present)*:
  - **DMZCA (`dmzmcaunified`)** `0.5.x`
  - **DragonMineZ (`dragonminez`)** `2.x`
  - **DMZ Ultra (`dmzultra`)** `0.5+` / `0.6+` / `0.7.0+`
- **Side:** Client + Server (required on Client for FPS/render optimizations and on Server/Singleplayer for TPS/reflection optimizations). Safe to add or remove at any time; adds no blocks, items, entities, or world data.
- **Note:** This is an unofficial community performance patch. If the upstream mod authors integrate these optimizations natively, this mod can be safely removed.

---

## Building from Source

Requires **JDK 17** and **Python 3.10+**, plus a local Forge 1.20.1 libraries folder and the companion mod JARs (`DMZCA`, `dragonminez`, `dmzultra`):

```bash
# Optional overrides (defaults to ~/curseforge/minecraft/Install/libraries and JDK 17 on PATH/JAVA_HOME)
set CF_LIBRARIES=path/to/forge/libraries
set MODS_DIR=path/to/mods_folder
python build.py
```

Outputs `build/libs/dmzca_perf_fix-1.1.0.jar`, runs full ASM `CheckClassAdapter` bytecode verification across all transformed DMZCA/DMZ/DMZ Ultra classes, executes 100 unit assertions, and runs the reflection microbenchmark (`DmzcaPerfFixTests`).

---

## Related Dragon Mine Z Companion Mods

| Mod | CurseForge | GitHub |
|---|---|---|
| **DMZCA Perf Fix** | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/dmzca-perf-fix) | [GitHub](https://github.com/FPGAMESBR/dmzca-perf-fix) |
| **DMZ Ultra WorldGen Fix** | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/dmz-ultra-worldgen-fix) | [GitHub](https://github.com/FPGAMESBR/dmz-ultra-worldgen-fix) |
| **DMZ Spellbooks Regen Fix** | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/dmz-spellbooks-regen-fix) | [GitHub](https://github.com/FPGAMESBR/dmz-spellbooks-regen-fix) |
| **DMZ Apothic & Vanilla Scaling** | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/dmz-apothic-vanilla-scaling) | [GitHub](https://github.com/FPGAMESBR/dmz-apothic-vanilla-scaling) |

## License

Licensed under the [MIT License](LICENSE).
