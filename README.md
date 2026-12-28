# MCA: Kingdoms (`0.7.0`)

**MCA: Kingdoms** is a server-authoritative settlement identity and civic life mod for **Minecraft `1.20.1` (Forge `47.x`)** and **Minecraft `1.21.1` (NeoForge `21.1.x`)**. It recognizes generated villages and player-built settlements, gives each one a persistent identity and one of six cultural kingdoms (`Serenum`, `Lunari`, `Madera`, `Anemosia`, `Yew`, `Shimaguni`) via **Connected Homelands** (`HOMELANDS` default; opt-in `BIOME` rules preserved), and builds optional guilds, governance, **conversational governance** (`MCA: Conversations 2.1.0+`), heraldry, **Living Realms**, and **Standalone Native Warfare** on top.

## Showcase

![Bellmeadow Town Square & Heraldry](docs/screenshots/01-town-square-and-arrival.png)

| Connected Homelands Map (`K`) | Native Warfare Camp & Soldiers |
| :---: | :---: |
| ![Connected Homelands Map](docs/screenshots/03-homelands-map.png) | ![Native Warfare Camp](docs/screenshots/09-native-warfare-camp.png) |

Browse all **12 full-resolution in-game screenshots** (captured in `0.5.2`; Kingdom Hub, Homelands Map, Village Ledger, Book of Kingdoms, Governance, Market Stall, Lamplighters Guild, War Room, Campaign Map, and Field Command Wheel) in the **[Showcase Gallery](docs/SHOWCASE.md)**.

**Searchable online documentation:** [https://otectus.com/docs?project=mca-kingdoms](https://otectus.com/docs?project=mca-kingdoms) (in-game: `/kingdoms help`).

## Requirements & Release Artifacts

- **Forge `1.20.1`:** Minecraft `1.20.1`, Forge `47.x` (built `47.4.23`), Java `17`
- **NeoForge `1.21.1`:** Minecraft `1.21.1`, NeoForge `21.1.x` (built `21.1.268`), Java `21`
- **Install exactly ONE runtime jar on both client and server:**
  - `mcakingdoms-0.7.0.jar` — **Full Edition (normal download)** (Core + Standalone Native Warfare + **Living Realms**)
  - `mcakingdoms-0.7.0-standalone.jar` — **Standalone Edition** (Core + Standalone Native Warfare, excluding Living Realms)
- **Developer artifacts (NEVER place in `mods/`):** `mcakingdoms-0.7.0-api.jar` (includes `McaKingdomsApi`, `KingdomsRealmsApi`, `NativeWarfareApi` v1, `KingdomsAuthorityApi`, `ExternalPoliticalApi`, and `KingdomAudienceApi` v1/v2), `mcakingdoms-0.7.0-sources.jar`
- Every companion mod (`MCA Reborn`, `MCA Capitals`, `Warring Nations 4.0.0` NeoForge `1.21.1` read-only, `Valarian Conquest 4.2.2` read-only, `MCA: Conversations 2.1.0+`, `Townstead` through `0.8.2`, `Waystones`, `MCA Quests`/`Reputation`/`Crime`, `Recruits`, `Living Villages`, `Villager Workers`, `Millénaire`, `MineColonies`, map mods, `Custom Trade Currency`, `Numismatic Overhaul` Forge `2.0.2` / NeoForge `2.0.0`–`2.0.1` & `4.0.0`) is optional; see [Compatibility](docs/COMPATIBILITY.md).
- **Quick MCA Capitals troubleshooting:** Stand in the village and run `/kingdoms village here`, `/kingdoms realm here`, and (OP) `/kingdoms capitals report` (or `/kingdoms admin authority inspect`).

## First-Session Quickstart

1. Install `mcakingdoms-0.7.0.jar` (or `-standalone.jar`) in `mods/` on client and server.
2. Walk into any village (or build at least `5` POIs including a bed or bell and run **Look for a settlement around me**).
3. Press **`K`** (**Open Kingdom Hub**) to see your homeland & settlement bearings, open the **Homelands** map view, check **Known Settlements**, inspect **Features on this server**, or open **Browse open local jobs** / **Guilds**.
4. Sleep in a bed inside a settlement and choose **Make this my home** (after reviewing any Living Realms tax terms).
5. Craft a **Book of Kingdoms** (`Book + Paper`, shapeless) for the in-game manual & recipes, or a **Village Ledger** (`5 Paper + Book + Compass`) for portable settlement browsing. When enlisted in a military company, press **`V`** (**Open Field Command Wheel**) for tactical orders.

## Configuration (`config/`)

The Full jar writes **9 TOML files** (**8 TOML files** in `-standalone.jar`, omitting `mcakingdoms-realms-common.toml`); see [Configuration Reference](docs/CONFIGURATION.md) and copy-ready [Presets](docs/presets/README.md).

| File | Purpose |
| --- | --- |
| `mcakingdoms-common.toml` | Connected Homelands (`[territory]`), settlement recognition, founding, electorate & interregnum recovery, civic identity, Capitals, heraldry, dynasty (`defaultLaw`), development, Waystones, `[conversation]`, and `[immersion]` villager feelings (`60` keys) |
| `mcakingdoms-client.toml` | 4-tab client Settings (`Arrival`, `News`, `Help`, `Badges`): arrival titles, Kingdom Hub start mode, reduced motion, political notices, notice importance filter, Steward style, Field status HUD, Living Realms ambient notices (`15` keys) |
| `mcakingdoms-civic-common.toml` | Guild chapters, paid workshop services, contact range (`5` keys) |
| `mcakingdoms-factions-common.toml` | Kingdom standing & MCA Reputation sync (`8` keys) |
| `mcakingdoms-warfare-common.toml` | Ruleset presets (`PEACEFUL`..`FRONTIER`), Standalone Native Warfare companies/timing/outcomes/policy/limits (`realmArmies`), legacy Recruits controls (`47` keys) |
| `mcakingdoms-evolution-common.toml` | Opt-in evolving-world budgets (`5` keys) |
| `mcakingdoms-integrations-common.toml` | Quest/conversation gates, Living Villages, Waystones, MCA Blueprint rank sync (`[mcaBlueprint]`), Millénaire, MineColonies, Valarian Conquest & Warring Nations (`62` keys) |
| `mcakingdoms-townstead-common.toml` | Townstead `api.v1` / legacy bridge & Village pages (`21` keys) |
| `mcakingdoms-realms-common.toml` | **Living Realms** (Full edition only): autonomous rulers, player-build/harvest protection (`[production]`), custody, currency, food-purchase consent, taxes, justice, occupation, vassals, realm armies (`64` keys) |

## Documentation Hub

| Audience | Guides |
| --- | --- |
| **Players** | [Getting Started](docs/GETTING_STARTED.md) · [Conversational Governance](docs/CONVERSATIONAL_GOVERNANCE.md) · [Settlements & Kingdoms](docs/SETTLEMENTS_AND_KINGDOMS.md) · [Tasks, Books & Blocks](docs/KINGDOM_TASKS_AND_BOOKS.md) · [Governance & Heraldry](docs/GOVERNANCE_AND_HERALDRY.md) · [Guilds & World Events](docs/GUILDS_AND_EVOLVING_WORLD.md) · [Standalone Native Warfare](docs/NATIVE_WARFARE.md) · [Living Realms](docs/LIVING_REALMS.md) · [FAQ](docs/FAQ.md) |
| **Server Ops & Modpacks** | [Commands](docs/COMMANDS.md) · [Configuration](docs/CONFIGURATION.md) · [Presets](docs/presets/README.md) · [Compatibility](docs/COMPATIBILITY.md) · [Upgrading & Clean Removal](docs/PACK_AUTHORS.md#upgrading-and-clean-removal) |
| **Pack & Addon Authors** | [Pack Author Guide](docs/PACK_AUTHORS.md) · [Example Datapack](examples/datapack/README.md) · [Example Addon](examples/addon/README.md) |
| **Changelog & Visuals** | [Showcase Gallery](docs/SHOWCASE.md) · [Visual Guide](docs/VISUAL_GUIDE.md) · [CHANGELOG.md](CHANGELOG.md) · [Documentation Index](docs/README.md) · [Historical Archive](docs/history/README.md) |

## Development

Build and test **Forge `1.20.1`** (Java `17`, on `main`) or **NeoForge `1.21.1`** (Java `21`, on `neoforge/1.21.1`) from repo root:

```bash
./gradlew check build
python3 tools/test/validate_resources.py
python3 tools/test/verify_artifacts.py
```

- **Forge dev mixins (`main`):** ForgeGradle dev runs pass `-mixin.config=mcakingdoms.mixins.json` cleanly via `build.gradle`.
- **NeoForge artifacts (`neoforge/1.21.1`):** `./gradlew check build` produces the matching `mcakingdoms-0.7.0*.jar` artifacts.

## License

All Rights Reserved.
