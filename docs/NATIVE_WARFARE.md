# Standalone Native Warfare

MCA: Kingdoms `0.5.0` introduces **Standalone Native Warfare** on **Forge `1.20.1`**: a complete polity, diplomacy, supply, garrison, 6-stage siege, tactical command, and aftermath loop that runs out of the box with no external army or economy mod required.

> [!NOTE]
> **Version Availability:** Standalone Native Warfare (`mcakingdoms:soldier`, the 5 military site blocks, the 2 field items, the 7-surface War Room V2, and the `V` Field Command wheel) is part of **`0.5.0` on Forge `1.20.1`**. **NeoForge `1.21.1`** currently ships **`0.4.2`**, which includes Settlements, Politics, Dynasty, Development, Guilds, Evolving World, and companion integrations, but does **not** yet include `0.5.0` standalone native warfare.

---

## Standalone vs. Full Editions & Safe Switching

| Release Artifact | Included Systems | Config & Data Notes |
| --- | --- | --- |
| `mcakingdoms-0.5.0.jar` | Settlements, Politics, Guilds, Native Warfare, **Living Realms**, Companion Bridges | Generates all **9** TOML config files (including `mcakingdoms-realms-common.toml`). |
| `mcakingdoms-0.5.0-standalone.jar` | Settlements, Politics, Guilds, **Native Warfare**, Companion Bridges *(excludes Living Realms)* | Generates **8** TOML config files (omits `mcakingdoms-realms-common.toml`). Core still registers the four `CustodyCompatBlocks` (`storehouse`, `strongbox`, `market_stall`, `detention_cell`) so existing blocks never disappear when switching jars. |
| `mcakingdoms-0.5.0-api.jar` | Developer `compileOnly` API (`dev.otectus.mcakingdoms.api.*`, including `NativeWarfareApi` v1) | Zero runtime dependency; **do not** place in `mods/`. |

- **Living Realms Decoupling (`RealmsWarfareBridge`):** Whether you run `mcakingdoms-0.5.0-standalone.jar` or set `[startup].enabled = false` in `config/mcakingdoms-realms-common.toml`, native warfare continues running cleanly from `<world>/data/mcakingdoms_warfare_state.dat` without corrupting dormant `mcakingdoms_realms.dat`. When Living Realms is active, it supplies civic sovereignty, residents, and supplies; reattaching Living Realms later reconciles by deterministic revision so an older civic snapshot never overwrites newer native treaties or war results.
- **No Recruits Requirement:** Native warfare provides its own soldiers, equipment custody, convoys, and command wheel without requiring **Recruits**. If **Recruits `1.15.2`** is also installed, legacy claim mapping, accords, and temporary deployments remain available alongside or under server policy.

---

## Presets & Rule Precedence

Settings live in `config/mcakingdoms-warfare-common.toml` under `[warfare_presets]`, `[native_warfare]`, `[warfare_policy]`, and `[warfare_limits]` (see [Configuration Reference](CONFIGURATION.md)).

### Precedence Order
1. **Server prohibitions & legal vetoes** always win first (`political_warfare.enabled`, `native_warfare.enabled`, server `pvp = false`, `protectCapitals`, and affirmative `warfare_policy.*` gates).
2. **Explicit world choices** made by operators.
3. **Active `WarfarePreset`**.
4. **Datapack tuning** under `data/<namespace>/mcakingdoms_warfare/`.

### Built-in Presets (`[warfare_presets].preset`)

| Preset | Intended Use | Behavior |
| --- | --- | --- |
| **`PEACEFUL`** | Builders, peaceful packs, or post-conflict recovery | Blocks hostile campaign generation and activation; preserves war history, safe return, civilian relief, and non-lethal drills. |
| **`WITNESSED`** *(Upgrade default)* | Existing `0.3.x` / `0.4.2` worlds without stricter choices | Preserves affiliated-player admission requirements (`requireDefenderOnline` / witnessed consequences) during upgrade. |
| **`LIVING_WORLD`** *(Fresh-world default)* | Autonomous living frontier with bounded guardrails | Enables utility-planned NPC wars while protecting founding settlements, neutral players, and capital seats, using reversible temporary fieldworks only. |
| **`FRONTIER`** | High-tempo campaign servers | Raises operational tempo across multiple fronts and expanded war objectives; destructive/PvP gates (`allowPvpWarfare`, `allowCapitalTransfer`, `allowOfflineTerritorialLoss`, `allowPropertyDamage`, `allowCivilianCapture`) still remain `false` unless explicitly enabled. |

---

## Polities, Enlistment, Authority & Diplomacy

### Polity Enrollment & Succession
- **`PolityEnrollmentService`:** Enrolls recognized settlements in bounded passes (`[warfare_limits].enrollmentBatchSize = 8`) as recognized government members, independent town councils, voluntary leagues, or external claims—never loading unloaded chunks or treating unloaded towns as empty.
- **Founding Shield & Census Check:** Newly enrolled towns receive offensive/annexation immunity for `[native_warfare].foundingProtectionDays = 3` simulation days (`72,000` ticks) while remaining able to defend themselves. Raising an offensive army requires a verified census (`adults >= 4` and `reserveCapacity >= 1`).
- **Polity Succession & Councils:** Polities track a `SuccessionRule` (`HEREDITARY`, `COUNCIL_ELECTION`, `SENIOR_CAPTAIN`, or `REGENCY_HOLD`) and support standalone town governance petitions (`CoalitionEngine`) even when Living Realms is disabled.
- **Scoped Authority (`AuthorityRules`):** Ranks from `VISITOR`, `RESIDENT`, `VOLUNTEER`, `REGULAR`, `OFFICER_CANDIDATE`, `CAPTAIN`, `QUARTERMASTER`, `MARSHAL`, `ENVOY`, `REGENT`, `RULER`, and `COUNCIL_MEMBER` gate 28 explicit permissions (`VOLUNTEER_SERVICE`, `MANAGE_ASSIGNED_SQUAD`, `SET_FORMATION`, `PROPOSE_TERMS`, `DECLARE_WAR`, `RATIFY_PEACE`, etc.) under `DIRECT`, `DELEGATED`, or `STANDING_ORDER` command modes with deterministic disconnect fallbacks (`REGROUP_AND_DEFEND`, `HOLD_STATION`, `SAFE_WITHDRAW`).

### Non-Royal Military Career Progression (`CareerModel`)
Players enlist at a settlement (via War Room V2 or Kingdom Tasks) to advance through five service ranks:

| Military Rank | Required Merit | Key Milestones & Custody Rules |
| --- | :---: | --- |
| **`VOLUNTEER`** | `0` | Eligible for basic garrison/delivery service and non-lethal drills |
| **`REGULAR`** | `50` | Recognized standing service through deliveries, defense, or patrols |
| **`OFFICER_CANDIDATE`** | `150` | Eligible for junior squad leadership and field assignments |
| **`COMMISSIONED_CAPTAIN`** | `350` | Commands field companies and coordinates relief/escort tasks |
| **`MARSHAL_RECOMMENDED`** | `700` | Senior theater command eligibility (separate from royal/dynastic succession) |

Anti-farm receipt keys deduplicate deliveries, rescues, defenses, escorts, scouting, mediation, and drill credit. Borrowed service gear is tracked (`borrowedEquipmentOutstanding`) and must be returned upon honorable discharge (`warfare.return_equipment` / `warfare.discharge`).

### Diplomatic Evidence, Goals, Phases & Treaties (`DiplomacyModel`)
- **7 `IncidentSource`s:** `DENIED_ROUTE_RIGHTS`, `BROKEN_GUARANTEE`, `UNPAID_OBLIGATION`, `OCCUPIED_DISTRICT`, `COMPETING_CHARTER`, `ESCORT_ATTACKED`, `BOUNDARY_INCURSION`.
- **8 `WarGoal`s:** `DEFENSE_WITHDRAWAL`, `CROSSING_ACCESS`, `LIMITED_RAID_RESTITUTION`, `LIBERATION`, `AUTONOMY_INDEPENDENCE`, `PROTECTION_VASSALAGE`, `TERRITORIAL_CLAIM`, `SUCCESSION_CONFLICT`. War aims freeze at declaration so clauses remain consistent with the declared goal.
- **6 `WarPhase`s:** `NOTICE` → `ACTIVE` → `CEASEFIRE` → `SETTLEMENT_PENDING` → `RECOVERY_TRUCE` → `CLOSED`.
- **10 `OfferClause`s:** `WHITE_PEACE`, `TIMED_CEASEFIRE`, `REOPEN_CROSSING_TOLL_CAP`, `SAFE_RETURN`, `PRISONER_EXCHANGE`, `REPARATIONS`, `DEMILITARIZED_DISTRICT`, `CHARTER_REVISION`, `RECOGNITION`, `ELIGIBLE_CESSION`. If a signatory leader is lost mid-negotiation, `CoalitionEngine` cleanly transfers signing authority to a surviving regent/council and invalidates the old signature for fresh re-ratification.

---

## 6-Stage Sieges, Reversible Fieldworks & Aftermath

### 6-Stage `SiegeModel`
Active sieges reject flag-only instant capture and advance through six ordered stages (`DEFAULT_SEAT_TICKS = 1200`, i.e., `60` seconds at 20 TPS) across four classified layouts (`OPEN_VILLAGE`, `WALLED_TOWN`, `IRREGULAR_COASTAL`, `FALLBACK_UNMODIFIED`):
1. `SURVEY_ANNOUNCE` — Classifies layout, verifies defending records, and announces the siege boundary.
2. `CAMP` — Establishes the attacker approach camp outside the seat.
3. `CONTEST_ACCESS` — Contests perimeter gates, bridges, or approaches.
4. `OUTER_OBJECTIVE` — Contests outer districts or defensive posts.
5. `CONTEST_SEAT` — Contests the town seat for `requiredSeatTicks` while supply and access remain open.
6. `CONCLUDE_LIFT` — Concludes either by attacker capture, defender relief, or bounded withdrawal when `[native_warfare].offlineGraceTicks` (`24000` default) expires.

### Reversible Fieldworks (`WorldEditJournal`)
- When `[native_warfare].allowTemporaryFieldworks = true`, siege/camp temporary placements only touch already-loaded replaceable/air blocks, respect block interaction and `mobGriefing` rules, and record each prior block in `WorldEditRecord`.
- On siege conclusion or cancellation, cleanup restores up to `[warfare_limits].worldEditBlocksPerTick` (`32`) blocks per tick—wait-listing unloaded chunks instead of force-loading them—and **never overwrites** blocks subsequently modified by a player (`preservedPlayerEdit = true`).

### Conservation & Aftermath (`AftermathModel`)
- **Casualties & Medical Care:** `[warfare_policy].casualtyMode` defaults to `REVERSIBLE_WOUNDS_FIRST` (`LIGHT_WOUND` → `CONVALESCING` → `RECOVERED`, with `DECEASED` as final fallback), alongside `BALANCED` and `LETHAL`.
- **Humane Captives:** If `[warfare_policy].allowCivilianCapture = true`, captives strictly forbid child capture and forbid simultaneous civic/criminal detention (`CaptiveStatus`: `HELD`, `EXCHANGED`, `RANSOMED`, `RESCUED`, `EXPIRED_RELEASED`).
- **Identity-Preserving Occupation & Uprisings:** `OccupationRecord` preserves the settlement's `originalSovereignPolityId`, `originalKingdomId`, and `originalCultureId` while tracking garrison funding. Civic and warfare modules share deterministic `UprisingCase.sharedRebellionId(...)` identifiers so one town never spawns duplicate rebellions, and `ReconstructionTask` tracks post-war repair material deliveries.

---

## Soldiers, Military Sites, Items, Recipes & Sounds

### Native Soldiers (`mcakingdoms:soldier`)
`SoldierEntity` (`9` role families × `3` training/service tiers = `27` profiles; tier `1` = `400` ticks, tier `2` = `1200` ticks, tier `3` = `2400` ticks):

| Role ID | Label | Armor | Ranged / Mounted | Tier 1 Combat Power | Cargo Capacity | Legacy Aliases |
| --- | --- | --- | --- | :---: | :---: | --- |
| `mcakingdoms:local_watch` | Watch | `light` | No / No | `9` | `10` | `militia_spearman` |
| `mcakingdoms:line_guard` | Guard | `medium` | No / No | `12` | `10` | `levy_infantry` |
| `mcakingdoms:ranged_guard` | Marksman | `light` | Yes (`24` ammo base) / No | `11` | `8` | — |
| `mcakingdoms:mounted_patrol` | Outrider | `medium` | No / Yes | `15` | `12` | — |
| `mcakingdoms:scout_courier` | Scout | `light` | No / No | `8` | `16` | — |
| `mcakingdoms:engineer` | Pioneer | `medium` | No / No | `10` | `40` | — |
| `mcakingdoms:medic_bearer` | Medic | `light` | No / No (`12` med stock) | `7` | `12` | — |
| `mcakingdoms:quartermaster_carrier` | Carrier | `light` | No / No | `8` | `120` | — |
| `mcakingdoms:officer_standard` | Standard | `heavy` | No / No | `14` | `12` | — |

### Functional Site Domains (`SiteFunction`) & 5 Craftable Marker Blocks
Native warfare defines **9** logical `SiteFunction` capacities: `command_standard` (`32`), `muster_point` (`16`), `supply_depot` (`64`), `field_camp` (`24`), `watch_post` (`8`), `training_yard` (`12`), `barracks` (`24`), `infirmary` (`10`), and `refuge` (`32`). **5** of those have craftable physical marker blocks in world: breaking any marker block preserves stored assets and triggers safe fallback relocation without halting active campaigns.

| Item / Block ID | Mapped Role / Function | Crafting Recipe |
| --- | --- | --- |
| `mcakingdoms:command_standard` *(Block)* | `COMMAND_STANDARD` (cap `32`) — Command & rallying hub | **Shaped:** Gold Ingot (top center), `#minecraft:banners` (center), Stick (bottom center) |
| `mcakingdoms:muster_post` *(Block)* | `MUSTER_POINT` (cap `16`) — Troop muster & staging anchor | **Shaped:** Iron Ingot (top center), `#minecraft:planks` (center & bottom center) |
| `mcakingdoms:supply_depot` *(Block)* | `SUPPLY_DEPOT` (cap `64`) — Convoys & ration reserves | **Shaped:** `#minecraft:planks` top/bottom rows; `Iron Nugget` + `Chest` + `Iron Nugget` middle row |
| `mcakingdoms:field_camp` *(Block)* | `FIELD_CAMP` (cap `24`) — Expeditionary tent & rest site | **Shaped:** `#minecraft:wool` top row, `#minecraft:wool` left/right middle, Stick left/right bottom |
| `mcakingdoms:field_barricade` *(Block)* | `WATCH_POST` (cap `8`) — Defensive perimeter & picket marker | **Shaped:** Stick left/right top, `#minecraft:planks` middle row, Iron Nugget left/right bottom |
| `mcakingdoms:field_journal` *(Item)* | Opens the **Field Command** screen cleanly on use | **Shapeless:** `Book` + `Compass` + `Feather` |
| `mcakingdoms:war_horn` *(Item)* | Sounds `warfare.horn_rally` (`60`-tick cooldown) and opens **Field Command** | **Shaped:** ` _ G _ ` / ` G _ G ` / ` _ G G ` (`G` = Gold Ingot) |

### Positional Audio (`sounds.json`)
`warfare.horn_rally`, `warfare.horn_retreat`, `warfare.standard_plant`, `warfare.march_cadence`, `warfare.signal_chime`, and `warfare.ceasefire_bell` (all in category `neutral` with `subtitles.mcakingdoms.warfare.*` closed-caption subtitles).

---

## Command Interfaces: War Room V2 & Field Command Wheel

### `WarRoomV2Screen` (7 Surfaces)
Accessible from Kingdom Tasks (`K`) or the **War Room** footer button inside Field Command, the folio screen organizes warfare into 7 surfaces (reachable by clicking tabs or pressing keys `1`–`7`):
1. **`OVERVIEW`** — Local control inspection, volunteer enlistment (`warfare.enlist`), service/relief contracts, and server feature availability.
2. **`MAP` (`CampaignMapWidget` & `IntelSnapshot`)** — Pan (`N`/`S`/`E`/`W`), zoom (`+`/`-`), list/canvas view toggle, and date-stamped **fog-of-war** sightings (`IntelSighting` with uncertainty radii and age—private enemy troop moves and concealed stocks are never exposed to opposing clients).
3. **`FORCES`** — Enlistment, service record, non-lethal training drills, returning borrowed gear, and honorable discharge.
4. **`LOGISTICS`** — Delivery/escort contracts, institution routes, and neutral resource access.
5. **`DIPLOMACY`** — Local campaigns, declarations, and sovereignty accords.
6. **`FIELD`** — Opens the Field Command screen or toggles the Field HUD between **Normal** and **Quiet** modes.
7. **`CHRONICLE`** — Civilian recovery work and `CompanionHealthService` status.

Every mutating action inside War Room V2 delegates to server-reviewed **Kingdom Tasks** forms; no client packet trusts local GUI coordinates or inventory counts.

### `FieldCommandWheelScreen` (`V`)
- **Keybind:** Press **`V`** (`key.mcakingdoms.field_command`, category `key.categories.mcakingdoms`)—or use a **Field Journal** / **War Horn**—to open tactical company controls (with both **Wheel View** and keyboard-accessible **List View**, plus automatic list fallback on compact viewports `< 320×240`, and a **HUD: Normal / Quiet** toggle).
- **19 `OrderKind`s & 5 `OrderMode`s:** Server-issued short-lived `SelectionHandle`s preview destination coordinates and yaw before dispatching `MOVE`, `FOLLOW`, `HOLD`, `FACE`, `REGROUP`, `GUARD_SITE`, `PATROL_ROUTE`, `WATCH_CROSSING`, `ESCORT`, `DELIVER`, `RECOVER`, `EVACUATE`, `OBSERVE_REPORT`, `CONTEST`, `DEFEND`, `RELIEVE`, `WITHDRAW`, `DISENGAGE`, or `RETURN_STANDING` under mode `REPLACE`, `APPEND`, `CANCEL`, `REPEAT_PATROL`, or `RETURN_STANDING`. (The primary radial/list buttons highlight the 8 core tactical orders `MOVE`, `HOLD`, `FOLLOW`, `GUARD_SITE`, `DEFEND`, `ESCORT`, `WITHDRAW`, `RETURN_STANDING` plus center `Cancel`.)
- **Formations (`FormationEngine`):** Cycles the 5 primary formations (`LINE`, `COLUMN`, `LOOSE_SPACING`, `COMPACT_GUARD`, `RING`), with `WEDGE` also supported in `FormationEngine`, legacy enum aliases normalized (`SKIRMISH` → `LOOSE_SPACING`, `SHIELD_WALL` → `COMPACT_GUARD`), and automatic single-file `COLUMN` compression when marching through narrow terrain or doorways.
