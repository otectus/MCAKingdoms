# Configuration presets

Two example configurations for modpacks. They are files to copy by hand: MCA: Kingdoms never applies them, never changes a value you set, and never opts a world into anything. Every key not listed in [Configuration](../CONFIGURATION.md) as changed here keeps its shipped default. Also see [Pack Authors](../PACK_AUTHORS.md#configuration-presets).

> [!NOTE]
> The `[warfare_presets]`, `[native_warfare]`, `[warfare_companies]`, `[warfare_timing]`, `[warfare_outcomes]`, `[warfare_policy]`, and `[warfare_limits]` sections in `mcakingdoms-warfare-common.toml` apply to **`0.7.0`** on both **Forge `1.20.1`** and **NeoForge `1.21.1`**.

To use one: stop the server (or edit while it runs; Forge reloads a saved file), back up `config/`, then copy the preset's files over the matching files in `config/`. Check the result in **Server health** (Kingdom Hub, operators) or `/kingdoms health`.

## Peaceful pack — `peaceful/`

For builder/peaceful packs without conquest or autonomous NPC wars (whether Recruits is installed or not).

| File | Change from the defaults |
| --- | --- |
| `mcakingdoms-warfare-common.toml` | Sets `militaryActions = false`, `warfare_presets.preset = "PEACEFUL"`, and `native_warfare.autonomousNpcWars = false`: no hostile campaigns, control accords, or recruit deployments. `civilianContracts`, `worldContext`, `targetProtection`, and `protectCapitals` stay on so civilian recovery, routes, and protection still run cleanly. |
| `mcakingdoms-realms-common.toml` | *(Full edition)* Sets `warfare.armies = false` and `missions.enabled = false` (and explicitly keeps `warfare.civilianCapture = false` and `warfare.propertyDamage = false`) so Living Realms warfare and covert raids stay off while towns, trade, and governance run peacefully. |
| `mcakingdoms-factions-common.toml` | None: synchronization stays `SHADOW` (observe only). |

Existing campaigns, accords, and deployments stay readable. Turning `enabled = false` instead would also stop civilian contracts and world context.

## Warfare pack — `warfare/`

For servers using **Standalone Native Warfare (`0.7.0`, Forge `1.20.1` and NeoForge `1.21.1`)** out of the box—no Recruits dependency is required. On Forge `1.20.1` with optional **Recruits `1.15.2`**, legacy campaign claims and temporary deployments work alongside native warfare too.

| File | Change from the defaults |
| --- | --- |
| `mcakingdoms-warfare-common.toml` | Shipped defaults with `warfare_presets.preset = "LIVING_WORLD"`, full `[native_warfare]` (`realmArmies = "AUTO"`), `[warfare_companies]`, `[warfare_timing]`, `[warfare_outcomes]`, `[warfare_policy]` safety gates (`allowPvpWarfare = false`, `casualtyMode = "REVERSIBLE_WOUNDS_FIRST"`), and all 7 `[warfare_limits]` caps (`maxConcurrentNpcWars = 3`) exposed for tuning. |
| `mcakingdoms-factions-common.toml` | None: synchronization stays `SHADOW`. |

## In both presets

- Every preset keeps Connected Homelands (`[territory].mode = "HOMELANDS"`) from `mcakingdoms-common.toml`; opt into per-biome rules anytime by setting `mode = "BIOME"` and restarting.
- Kingdom standing synchronization starts in `SHADOW`: MCA Reputation changes are read and what they would do is recorded, but standing does not change. Review `/kingdoms faction diagnostics` before choosing `MCA_TO_FACTION` or `BIDIRECTIONAL_SEMANTIC` (MCA Reputation 0.6.1 or later).
- World evolution and world events stay off. No configuration file turns them on: an operator opts each world in with **Configure world evolution** in Kingdom Hub, and world events are a second, separate choice on that form.
- Resident founding (`politics.openFounding`) and player residence registration (`civicIdentity.playerRegistration`) stay on. A player records their civic residence with Register my residence (their bed-set respawn point inside the settlement, while standing there); an operator or an addon can also record one.
