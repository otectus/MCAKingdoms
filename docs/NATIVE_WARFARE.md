# Standalone Native Warfare

MCA: Kingdoms `0.7.0` ships **Standalone Native Warfare** on both **Forge `1.20.1`** and **NeoForge `1.21.1`**: a complete polity, diplomacy, supply, garrison, 6-stage siege, tactical command, peace-settlement, and aftermath loop (`WarDirector` + `OperationService` + `ConflictLedger`) that runs out of the box with no external army or economy mod required.

## Complete Native Warfare Loop (`0.7.0`)

- **End-to-End Player & NPC Loop (`WarDirector`):** Rulers and marshals raise companies (`warfare.raise_company`), issue evidence-backed demands (`warfare.issue_demand`), declare wars (`warfare.declare_native_war`), launch and recall marching operations (`warfare.launch_operation`, `warfare.recall_operation`), and negotiate peace (`warfare.propose_peace`, `warfare.answer_treaty`). Ceasefires automatically apply deterministic default terms on expiry so every war reaches `CLOSED`.
- **Unified 5-Tab War Room (`/kingdoms warfare room`):** Consolidates `Situation` (with server-computed role-ordered actions, disabled reasons, and Field HUD toggle), `Map` (drag pan, pointer wheel zoom, keyboard pan/zoom/`Home`, clustering, and sighting age), `Forces` (companies, career, supplies, and routes), `Diplomacy` (demands, wars, treaties, and optional Recruits campaign links), and `History`.
- **Single Conflict & Longest Truce (`ConflictLedger`):** Native Warfare, Living Realms, and Recruits campaigns share `ConflictLedger` and `ConflictRules` so no two systems can open duplicate wars between the same powers and the longest active truce always applies. `native_warfare.realmArmies` (`AUTO`, `NATIVE`, `REALMS`) selects the executor for new Living Realms wars without moving soldiers mid-war.

## Who is on watch?

With MCA Reborn installed, the person on duty is an adult MCA villager. A resident keeps their UUID, name, family, profession and inventory. A professional comes from the company roster and gets an MCA identity at their first live deployment. Without MCA, professional troops use the Kingdoms soldier model. Existing live soldiers complete their current handoff before adopting the new body.

The War Room and Field Command wheel still control the company. Use ordinary MCA interaction to talk to a villager. While an order is active, Kingdoms directs movement and combat. A field item shown in an empty hand belongs to the company. It does not enter the resident’s personal inventory.

Operators with permission level 2 can explicitly lease one eligible adult to an existing company. Use `/kingdoms warfare lease <resident> <company UUID> <role ID>` with one loaded entity, for example a villager UUID and the role `mcakingdoms:local_watch`. The company’s home needs a verified census and enough civilians to retain the 60% floor. Use `/kingdoms warfare dismiss <resident UUID>` to end the lease. Recall alone keeps the lease active. A return from an unloaded chunk waits for the person to load.

Read the shoulder colours for allegiance. Fitted kit adds the kingdom crest and edge binding. Veterans add a clasp and a role-specific upgrade. From behind, look for the Marksman’s high case, the Scout’s narrow scarf, the Pioneer’s square, the Medic’s low roll and the Carrier’s framed pack.

### Reproducing the development showcase

Use a disposable checkout with local Minecraft launcher libraries. Build the two editions and the separate test mod with `../.mcmod-tools/gradlew-quiet.sh "$PWD" build showcaseJar -I tools/native/init.gradle`. Use the loader’s Java version, set `XVFB` to the Xvfb executable and set `MCAKINGDOMS_MC_INSTALL` to the launcher installation containing libraries, versions and assets. For MCA runs set `MCA_JAR` to its absolute path and set `ARCHITECTURY_JAR` to its Forge dependency.

Run `python3 tools/native/scene.py` then `python3 tools/native/launch.py standalone plain` for the fallback views, reload and FPS samples. For a fresh MCA fixture, run `python3 tools/native/life.py prime` and `python3 tools/native/launch.py` once to let the MCA setup screen close before taking pictures. Then run `python3 tools/native/life.py` followed by `python3 tools/native/launch.py`. On the next launch use `python3 tools/native/camp.py` first. Finally run `python3 tools/native/life.py resume` and launch again to exercise recall, a wound and dismissal. Keep the same edition for all three MCA launches. The fixture replaces the warfare state in its own test world. Never point it at a player save. The latest log and images are under `build/native-review/client.log` and `build/native-review/captures/screenshots/`. Save each log before relaunching.

Run `python3 tools/native/check_life.py <start.log> <resume.log>` on the saved pair. For migration, place the full 0.5.2 and 0.5.3 JARs in `build/libs/` and run `python3 tools/native/upgrade.py`. It uses a separate development profile, preserves the original 0.5.2 world and checks the upgraded copy after another recall. Run one showcase at a time because the control file is shared.

---

## Standalone vs. Full Editions & Safe Switching

| Release Artifact | Included Systems | Config & Data Notes |
| --- | --- | --- |
| `mcakingdoms-0.7.0.jar` | Settlements, Politics, Conversational Governance, Guilds, Native Warfare, **Living Realms**, Companion Bridges | Generates all **9** TOML config files (including `mcakingdoms-realms-common.toml`). |
| `mcakingdoms-0.7.0-standalone.jar` | Settlements, Politics, Conversational Governance, Guilds, **Native Warfare**, Companion Bridges *(excludes Living Realms)* | Generates **8** TOML config files (omits `mcakingdoms-realms-common.toml`). Core still registers the four `CustodyCompatBlocks` (`storehouse`, `strongbox`, `market_stall`, `detention_cell`) so existing blocks never disappear when switching jars. |
| `mcakingdoms-0.7.0-api.jar` | Developer `compileOnly` API (`dev.otectus.mcakingdoms.api.*`, including `NativeWarfareApi` v1, `KingdomsAuthorityApi`, `ExternalPoliticalApi`, and `KingdomAudienceApi` v1/v2) | Zero runtime dependency; **do not** place in `mods/`. |

- **Living Realms Decoupling (`RealmsWarfareBridge`):** Whether you run `mcakingdoms-0.7.0-standalone.jar` or set `[startup].enabled = false` in `config/mcakingdoms-realms-common.toml`, native warfare continues running cleanly from `<world>/data/mcakingdoms_warfare_state.dat` without corrupting dormant `mcakingdoms_realms.dat`. When Living Realms is active, it supplies civic sovereignty, residents, and supplies; reattaching Living Realms later reconciles by deterministic revision so an older civic snapshot never overwrites newer native treaties or war results.
- **No Recruits Requirement (Optional Legacy Recruits `1.15.2`):** Native warfare provides its own soldiers, equipment custody, convoys, and command wheel without requiring **Recruits**. If **Recruits `1.15.2`** is installed, legacy 0.3.x claim mapping, accords, and temporary recruit deployments remain available alongside (or under) server policy, surfaced directly inside the unified War Room; see [Compatibility](COMPATIBILITY.md).

---

## Presets & Rule Precedence

Settings live in `config/mcakingdoms-warfare-common.toml` under `[warfare_presets]`, `[native_warfare]`, `[warfare_companies]`, `[warfare_timing]`, `[warfare_outcomes]`, `[warfare_policy]`, and `[warfare_limits]` (see [Configuration Reference](CONFIGURATION.md)). Server owners and players can inspect the active synced rules anytime via **Server Rules** (`K` → Settings → Help → `Server rules…` or `/kingdoms rules war`).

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
- **Polity Succession & Councils:** Polities track a `SuccessionRule` (`HEREDITARY`, `COUNCIL_ELECTION`, `SENIOR_CAPTAIN`, or `REGENCY_HOLD`) and support standalone town governance petitions (`CoalitionEngine` / `WarfareCommandService`) even when Living Realms is disabled. Council petitions derive player standing server-side via `KingdomsFactionsApi`, enforce `OPEN` status and receipt idempotency, block self-decisions, and require non-operator council authority. When paired with **MCA: Conversations `2.1.0+`**, enlistment, discharge, mustering, contracts, campaigns, and accords are also playable directly in the **Defence** dialogue tab (`KingdomAudienceApi.warfareStatus` also publishes public alert levels and contested routes for ambient dialogue).
- **Scoped Authority (`AuthorityRules`):** Ranks from `VISITOR`, `RESIDENT`, `VOLUNTEER`, `REGULAR`, `OFFICER_CANDIDATE`, `CAPTAIN`, `QUARTERMASTER`, `MARSHAL`, `ENVOY`, `REGENT`, `RULER`, and `COUNCIL_MEMBER` gate 28 explicit permissions (`VOLUNTEER_SERVICE`, `MANAGE_ASSIGNED_SQUAD`, `SET_FORMATION`, `PROPOSE_TERMS`, `DECLARE_WAR`, `RATIFY_PEACE`, etc.) under `DIRECT`, `DELEGATED`, or `STANDING_ORDER` command modes with deterministic disconnect fallbacks (`REGROUP_AND_DEFEND`, `HOLD_STATION`, `SAFE_WITHDRAW`).

### Non-Royal Military Career Progression (`CareerModel`)
Players enlist at a settlement (via War Room V2 or Kingdom Hub) to advance through five service ranks:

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

![Strategic War Room campaign map plotting patrol routes and offensive waypoints across regions](/screenshots/docs/mca-kingdoms/war-room-campaign-map.webp "Chart troop deployments and contested frontier zones across the War Room campaign map.")

### 6-Stage `SiegeModel`
Active sieges reject flag-only instant capture and advance through six ordered stages (`DEFAULT_SEAT_TICKS = 1200`, i.e., `60` seconds at 20 TPS) across four classified layouts (`OPEN_VILLAGE`, `WALLED_TOWN`, `IRREGULAR_COASTAL`, `FALLBACK_UNMODIFIED`):
1. `SURVEY_ANNOUNCE` — Classifies layout, verifies defending records, and announces the siege boundary.
2. `CAMP` — Establishes the attacker approach camp outside the seat.
3. `CONTEST_ACCESS` — Contests perimeter gates, bridges, or approaches.
4. `OUTER_OBJECTIVE` — Contests outer districts or defensive posts.
5. `CONTEST_SEAT` — Contests the town seat for `requiredSeatTicks` while supply and access remain open.
6. `CONCLUDE_LIFT` — Concludes either by attacker capture, defender relief, or bounded withdrawal on offline-defender protection.

### Reversible Fieldworks (`WorldEditJournal`)
- When `[native_warfare].allowTemporaryFieldworks = true`, siege/camp temporary placements only touch already-loaded replaceable/air blocks, respect block interaction and `mobGriefing` rules, and record each prior block in `WorldEditRecord`.
- On siege conclusion or cancellation, bounded cleanup restores recorded blocks cleanly without force-loading unloaded chunks and **never overwrites** blocks subsequently modified by a player (`preservedPlayerEdit = true`).

### Conservation & Aftermath (`AftermathModel`)
- **Casualties & Medical Care:** `[warfare_policy].casualtyMode` defaults to `REVERSIBLE_WOUNDS_FIRST` (`LIGHT_WOUND` → `CONVALESCING` → `RECOVERED`, with `DECEASED` as final fallback), alongside `BALANCED` and `LETHAL`.
- **Humane Captives:** If `[warfare_policy].allowCivilianCapture = true`, captives strictly forbid child capture and forbid simultaneous civic/criminal detention (`CaptiveStatus`: `HELD`, `EXCHANGED`, `RANSOMED`, `RESCUED`, `EXPIRED_RELEASED`).
- **Identity-Preserving Occupation & Uprisings:** `OccupationRecord` preserves the settlement's `originalSovereignPolityId`, `originalKingdomId`, and `originalCultureId` while tracking garrison funding. Civic and warfare modules share deterministic `UprisingCase.sharedRebellionId(...)` identifiers so one town never spawns duplicate rebellions, and `ReconstructionTask` tracks post-war repair material deliveries.

---

## Soldiers, Military Sites, Items, Recipes & Sounds

![Uniformed leased MCA village soldiers holding shields beside camp tents with squad status HUD](/screenshots/docs/mca-kingdoms/native-warfare-garrison-camp.webp "Lease adult MCA villagers as uniformed Realm Soldiers under native tactical commands.")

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
Native warfare defines **9** logical `SiteFunction` capacities: `command_standard` (`32`), `muster_point` (`16`), `supply_depot` (`64`), `field_camp` (`24`), `watch_post` (`8`), `training_yard` (`12`), `barracks` (`24`), `infirmary` (`10`), and `refuge` (`32`). **5** of those have craftable physical marker blocks in world (`command_standard`, `muster_post`, `supply_depot`, `field_camp`, `field_barricade`), paired with two portable field items (`field_journal`, `war_horn`): breaking any marker block preserves stored assets and triggers safe fallback relocation without halting active campaigns. See [Tasks, Books & Blocks](KINGDOM_TASKS_AND_BOOKS.md#native-warfare-field-items--military-site-blocks-forge-1201--neoforge-1211) for full item summaries and crafting grids.

### Positional Audio (`sounds.json`)
`warfare.horn_rally`, `warfare.horn_retreat`, `warfare.standard_plant`, `warfare.march_cadence`, `warfare.signal_chime`, and `warfare.ceasefire_bell` (all in category `neutral` with `subtitles.mcakingdoms.warfare.*` closed-caption subtitles).

---

## Command Interfaces: 5-Tab War Room & Field Command Wheel

### `WarRoomV2Screen` (5 Streamlined Tabs)
Accessible from Kingdom Hub (`K`), the Village Ledger, `/kingdoms warfare room`, or the **War Room** footer button inside Field Command, the folio screen organizes warfare into **5 tabs**:
1. **`1. Situation`** — Current local status, cultural kingdom, controlling realm/polity, active wars and pacts, **server-computed role-ordered actions** (with clear tooltips explaining why any disabled action is restricted), **Field Command Wheel** launcher, and **Field status: Shown / Hidden** HUD toggle.
2. **`2. Map` (*Campaign Map* — `CampaignMapWidget` & `IntelSnapshot`)** — Mouse-drag panning, cursor-centered scroll-wheel zoom across **10 zoom steps**, keyboard navigation and `Home`-key recentering, `W`/`E`/`N`/`S`/`+`/`-`/`Center` buttons, **Map View / List View** toggle, marker clustering with cluster popovers, and date-stamped **fog-of-war** sightings (`IntelSighting` with uncertainty radii, sighting age, and server-side redaction of foreign war totals and unscouted coordinates).
3. **`3. Forces` (*Companies, Career & Logistics*)** — Raise companies (`warfare.raise_company`), launch or recall operations (`warfare.launch_operation`, `warfare.recall_operation`), volunteer/enlist (`warfare.enlist`), inspect service record (`warfare.career`), run non-lethal training drills (`warfare.drill`), return borrowed gear (`warfare.return_equipment`), request honorable discharge (`warfare.discharge`), take supply/escort contracts (`warfare.service_contract`), browse routes and neutral resource access (`world.routes`, `world.resource`), and deploy nearby Recruits when optional **Recruits `1.15.2`** is installed.
4. **`4. Diplomacy` (*Demands, Wars & Treaties*)** — Issue evidence-backed demands (`warfare.issue_demand`), declare wars (`warfare.declare_native_war`), propose or answer peace offers (`warfare.propose_peace`, `warfare.answer_treaty`), and access legacy Recruits campaign/sovereignty-accord controls when optional **Recruits `1.15.2`** is installed.
5. **`5. History` (*Rules, Recovery & Chronicle*)** — Active ruleset preset and source, civilian recovery contracts (`warfare.contract`), synced **Server Rules** (`ServerRulesScreen`), **Companion & Server Health** (`help.available`), and **Local Control Record**.

![War Room briefing screen organizing fielded banners, skirmish targets, and supply readiness](/screenshots/docs/mca-kingdoms/war-room-campaign-brief.webp "Plan realm campaigns and field assignments from the War Room briefing screen.")

Every mutating action inside the War Room delegates to server-reviewed **Kingdom Hub** task forms; no client packet trusts local GUI coordinates or inventory counts.

### `FieldCommandWheelScreen` (`V`)

![Radial Field Command wheel hovering over uniformed troops offering Hold, Advance, and Regroup orders](/screenshots/docs/mca-kingdoms/field-command-radial-wheel.webp "Issue fast tactical orders to your leased squads in combat with the Field Command wheel.")

- **Keybind:** Press **`V`** (`key.mcakingdoms.field_command`, category `key.categories.mcakingdoms`)—or use a **Field Journal** / **War Horn**—to open tactical company controls (with both **Wheel View** and keyboard-accessible **List View**, automatic list fallback on compact viewports `width < 380` or `height < 288`, and a **HUD: Normal / Quiet** toggle).
- **19 `OrderKind`s & 5 `OrderMode`s:** Server-issued short-lived `SelectionHandle`s preview destination coordinates and yaw before dispatching `MOVE`, `FOLLOW`, `HOLD`, `FACE`, `REGROUP`, `GUARD_SITE`, `PATROL_ROUTE`, `WATCH_CROSSING`, `ESCORT`, `DELIVER`, `RECOVER`, `EVACUATE`, `OBSERVE_REPORT`, `CONTEST`, `DEFEND`, `RELIEVE`, `WITHDRAW`, `DISENGAGE`, or `RETURN_STANDING` under mode `REPLACE`, `APPEND`, `CANCEL`, `REPEAT_PATROL`, or `RETURN_STANDING`. (The primary radial/list buttons highlight the 8 core tactical orders `MOVE`, `HOLD`, `FOLLOW`, `GUARD_SITE`, `DEFEND`, `ESCORT`, `WITHDRAW`, `RETURN_STANDING` plus center `Cancel`.)
- **Formations (`FormationEngine`):** Cycles the 5 primary formations (`LINE`, `COLUMN`, `LOOSE_SPACING`, `COMPACT_GUARD`, `RING`), with `WEDGE` also supported in `FormationEngine`, legacy enum aliases normalized (`SKIRMISH` → `LOOSE_SPACING`, `SHIELD_WALL` → `COMPACT_GUARD`), and automatic single-file `COLUMN` compression when marching through narrow terrain or doorways.
