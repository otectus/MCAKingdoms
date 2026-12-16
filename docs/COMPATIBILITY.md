# Compatibility & Companion Integrations

Every companion mod supported by MCA: Kingdoms is **optional**. When a companion is absent—or when an unverified version changes an internal API—MCA: Kingdoms **fails closed** on that single capability rather than crashing, leaving your core world and native fallbacks intact.

Inspect live probe results anytime via **Server health** (`K`), `/kingdoms health`, `/kingdoms integrations`, or `/kingdoms realm status`.

## Companion Overview (`1.20.1` Forge — `0.5.2`)

| Companion | Metadata Range | Validated Version(s) | What MCA: Kingdoms Uses It For | Fallback When Absent |
| --- | --- | --- | --- | --- |
| **MCA Reborn** (`mca`) | `[7.6,)` | `7.6.26` *(+ Architectury `9.2.14`)*, `7.7.1-beta.5`, `7.7.1-beta.6`, `7.7.2` | Reads MCA villages, villager homes, buildings, marriages, and family trees for dynasty succession; restores `DECEASED` residents revived via **MCACorpses** | Recognizes settlements from structures & POIs; vanilla adult villagers for offices |
| **Townstead** (`townstead`) | `[0.7.6,)` | `0.7.6` *(legacy)*, `0.8.0`, `0.8.1` | Village Life/Work/News pages, Blueprint civic header, `api.v1` buildings/careers/spirit/needs/schedules, Chronicle posts, reactions | MCA's own buildings & Living Realms internal needs |
| **MCA Capitals** (`mcacapitals`) | Optional | `1.1.1` *(MCA 7.6.26)*, `1.3.7` *(MCA 7.7.1+)* | Read-only crown deference per kingdom (`PER_KINGDOM`) while keeping civic offices & development active | Native Kingdoms governments manage crowns |
| **Waystones** (`waystones`) & **Balm** (`balm`) | `[14.1.21,)` & `[7.3.44,)` | `14.1.21` + `7.3.44` *(naming & edit observer exact-version/SHA-gated)* | Automatic settlement waystone naming, follow renames, backfill, discovery on use, Ledger list, travel rules | Waystones keep Waystones' own names |
| **Recruits** (`recruits`) | `[1.15.2,)` | `1.15.2` *(released)*, `1.16.0` *(source `0acc0187`)* | `1.15.2`: legacy campaigns, accords, mobilization, transfers. Both: unit lending (`lend`/`recall`) to realm armies. `1.16`: Governor `hire`/`fund` | Uses standalone native `SoldierEntity` companies, supply convoys, and native warfare loop |
| **Recruits: Living Villages** (`recruitsvillages`) | `[1.1.0,)` | `1.1.0` *(SHA-256 gated + Recruits 1.15.2)* | Stable village bindings, realm identity across capital changes, war preflight/arbitration, persistent residents, adoption | Standard Kingdoms settlements, independent councils, and native warfare |
| **Villager Workers** (`workers`) | `[2.1.0,)` | `2.1.0` *(adapter binds to 2.1.x)* | Lend player-owned workers to Living Realms production chains with save-confirmed storage custody | MCA residents run production chains |
| **MCA Quests** (`mcaquests`) | `[1.6.5,)` | `1.7.1`, `1.9.x`, **`2.0.0`** *(realm contracts)* | Guild deed receipts, `mcakingdoms:kingdom` condition, paid workshop jobs (`institutionalCompletionConsumer`), realm delivery quests in journal | Kingdom Tasks handles realm jobs; guild deeds wait |
| **MCA Reputation** (`mcareputation`) | `[0.6.0,)` | `0.6.1+` *(tested through **`0.6.6`**)* | Live standing synchronization (`SHADOW` default; `MCA_TO_FACTION` / `BIDIRECTIONAL_SEMANTIC` on `0.6.1+`) | Internal kingdom standing only |
| **MCA: Crime** (`mcacrime`) | `[0.7.5,)` | `0.7.5`, `0.8.2+` *(tested through **`0.9.7`**)* | Workshop legality, jurisdiction snapshots, and (`0.8.2+`) Crime guards executing realm tax arrest warrants | Kingdoms' native civil justice |
| **MCA Conversations** (`mcaconversations`) | Optional | `1.8.0`, `1.8.4+`, **`2.0.0`** | `kingdom_gate` dialogue topics, civic actions, and (`1.8.4+`) `realm_court` petitions, favors & jobs | Kingdom Tasks (`K`) |
| **Custom Trade Currency** (`customtradecurrency`) | Optional | `0.8.1` | Freezes CTC `CurrencyDescriptors` ladder as treasury money for new Living Realms (including Runecraft's silver-standard ladder) | Numismatic Overhaul, configured items, or Emeralds |
| **Numismatic Overhaul Reforged Again** (`numismaticoverhaul`) | Optional | `2.0.1`, `2.0.2+` | Gold (`10000`), Silver (`100`), Bronze (`1`) coins **and** per-player Numismatic purse with automatic bronze/silver/gold scaling (money bag items excluded) | Configured items or Emeralds |
| **Millénaire** (`millenaire`) & **MineColonies** (`minecolonies`) | Optional | Millénaire `9.1.1+mc1.20.1` *(SHA-gated)*; MineColonies `1.1.1318` | External settlements recognized for Ledger, arrival banners, map markers, and Waystones without interfering with native claims | Native Settlements only |
| **Map Mods** | Optional | JourneyMap `6.0.8` (API `2.0.0`), Xaero's `26.6.0`/`1.47.0`, Map Atlases `6.0.20` + Moonlight `2.16.39`, Antique Atlas 4 `3.1.2` + Surveyor `1.2.4` | Discovered settlement map overlays/markers and on-request waypoints | Village Ledger lists coordinates |
| **Runecraft RPG Ecosystem & Packs** | Optional | `MCACorpses`, `MCAMobCompatibility` (`0.3.2+`), `Sophisticated Storage`, `Lootr`, `Locks Reforged`, `Regions Unexplored`, `Traverse`, `Ars Nouveau`, `JNE`, `Deeper and Darker`, `Lio's Outlandish Villages`, `Towns & Towers`, `CTOV`, `Moog's`, `IVP`, `More Villagers`, `VillagersPlus`, `Runic Skills`/`Gods`/`Races`, `RPG Lore`, `FTB Quests` | Excludes proxy/hostile mobs & FakePlayers (`EntityFilters`); restores revived MCA villagers; custody reads double chests & `ITEM_HANDLER` barrels/chests while skipping Lootr & locked chests; expanded biome tags, structure styles, and workstation production chains | Vanilla `#minecraft:village` structures & chests |

---

## NeoForge `1.21.1` Dependencies & Tested Siblings (`0.5.2`)

**NeoForge `1.21.1`** ships **MCA: Kingdoms `0.5.2`** (targeting Java `21` and NeoForge `21.1.x`) at full parity with Forge `1.20.1`, including both `mcakingdoms-0.5.2.jar` (Full) and `mcakingdoms-0.5.2-standalone.jar` (Standalone Native Warfare without Living Realms).

| Component / Sibling (`1.21.1` NeoForge) | Version / Notes | Role |
| --- | --- | --- |
| **Minecraft / NeoForge / Java** | `1.21.1` / `21.1.x` / Java `21` | Required runtime |
| **MCA: Kingdoms** (`mcakingdoms`) | `0.5.2` | Required on both client and server |
| **MCA Reborn** (`mca`) | `[7.7,)` (optional; tested with `7.8.0-beta.1` / `7.8.2+1.21.1`) | Villages, homes, family trees for dynasty & succession |
| **Townstead** (`townstead`) | `[0.7.6,)` (`0.8.1+1.21.1` tested) | Village Life/Work/News pages, `api.v1`, Blueprint civic header |
| **Waystones** & **Balm** (`1.21.1`) | `[21.1.48,)` & `[21.0.68,)` (optional) | Automatic settlement naming & `WaystoneTeleportEvent.Pre` cancellation |
| **MCA Quests** (`mcaquests`) | `2.0.0` (optional; guild deeds tested with `2.0.2`) | Guild deeds and realm delivery contracts *(note `2.0.0` external contract checks on `1.21.1`)*. Guild commissions, paid workshop jobs and the four `evolution` commissions need MCA: Quests on Forge; the NeoForge build has no commission boards |
| **MCA Conversations** (`mcaconversations`) | `2.0.0` (optional) | `kingdom_gate` topics & `realm_court` dialogues |
| **MCA: Crime** (`mcacrime`) | `0.9.7` (optional) | Workshop legality & arrest-warrant enforcement |
| **MCA Reputation** (`mcareputation`) | `0.6.6` (optional) | Live kingdom standing synchronization |

---

## Detailed Integration Guides

### MCA Reborn
- MCA: Kingdoms stores all civic data separately from MCA's NBT, **never** overwriting a villager's personal name, family tree, home, genetics, personality, or hearts.
- Reads MCA village records, positive villager home evidence, and family trees (for Dynasty succession laws and Living Realms succession).
- **Important pairing note:** MCA `7.6.26` requires Architectury `9.2.14`. MCA `7.7.1+` dropped the Architectury requirement, and **Townstead `0.8.0` / `0.8.1`** enforce exact MCA `7.7.1-beta.5` / `7.7.1-beta.6` dependencies in their own metadata.

### Townstead (`0.7.6`, `0.8.0`, `0.8.1`)
At server start, Kingdoms selects one Townstead backend for the session:
- **`v1`** (`0.8.x` public `api.v1`): Reads villages, building completions, residents, needs, careers, work orders, advisory storage, settings, spirit, Chronicles, and reactions—member-probed, zero mixins.
- **`legacy`** (`0.7.x`): Uses the 0.7.x facade (requires `Patchouli`).
- **`mca` / `none`**: Uses MCA's own buildings when Townstead is absent or disabled.

**Who owns what:**
- **Village Life / Work / News / Government Pages:** Exposed in Kingdom Tasks & Village Ledger when `townstead.enableVillageLife = true`. Includes optional welfare suggestions and **Where a guild contact is** schedule status.
- **Blueprint Header:** Draws the settlement's name, kingdom, and local-government state above Townstead's Blueprint GUI.
- **Living Realms Cooperation:** Townstead keeps ownership of hunger/thirst; Living Realms feeds villagers in hunger crisis from realm relief/granary stores once per villager per day and pauses Townstead schedules for villagers leased to realm armies/jobs. Production chains pause if an active Townstead work order already crafts that item (`townstead_owns`).
- **Political Authority & Conflicts:** Townstead `0.8.0` publishes no external-government mutation API, so Kingdoms never writes to Townstead's council. If both mods govern one settlement (`CONFLICT`), operators inspect `/kingdoms compat townstead authority <settlement>` and explicitly `adopt` (Kingdoms) or `release` (Townstead stops receiving Kingdoms' local appointments/recognitions). If a Townstead backup is restored to an earlier day (`RECOVERY_REQUIRED`), inspect and run `acknowledge`.
- **Important note on `workshop`:** Neither MCA Reborn `7.6`/`7.7` nor Townstead `0.7.6`/`0.8.0` defines a `workshop` MCA building type by default; packs enabling Lamplighters chapters should define `building_types/workshop.json` or remap institution families via `mcakingdoms_townstead/institutions/`.

### MCA Capitals
- **Read-only crown deference (`capitals.interop = PER_KINGDOM`):** Every `100` ticks, Kingdoms polls Capitals' governing capitals and links each to its settlement's kingdom. Crown actions (founding, seat moves, succession laws, elections, regency, crown charters, and warfare declarations) are refused on Kingdoms' side for Capitals-governed kingdoms while civic offices, guild chapters, institutions, agreements, and settlement development keep running.
- **Quarantine & Release:** Two governing capitals in one kingdom, or a capital whose village moved kingdoms, enter `NOT_SYNCHRONIZED` until an operator runs `/kingdoms capitals accept <capitalUuid>`. Ending a capital in Capitals keeps the crown locked until an operator runs `/kingdoms capitals release <capitalUuid>`. Setting `ALL_READ_ONLY` locks all Kingdoms crowns whenever Capitals is present.

### Waystones & Balm
- **Exact-version safety:** Naming activates only when verified Waystones/Balm builds are loaded (**Forge `1.20.1`:** Waystones `14.1.21` + Balm `7.3.44`, with player-edit tracking SHA-gated on `14.1.21`; **NeoForge `1.21.1`:** Waystones `21.1.48+` + Balm `21.0.68+`). Any unverified build leaves Waystones untouched.
- **Behavior:**
  - Newly activated generated stones or newly placed unnamed stones inside a settlement (plus `compat.waystones.bufferBlocks`, or Millénaire/MineColonies settlements when `externalSettlementNames = true`) take the `compat.waystones.nameTemplate` (default `{settlement}`, supporting `{kingdom}` and `{biome}`).
  - Duplicates append ` (2)` (`NUMBER`) or cardinal direction first (`CARDINAL`).
  - **Follow & Backfill:** Renaming/merging a settlement updates stones still carrying the integration-given name (`syncWaystoneNameOnSettlementRename`), and generated stones previously observed with random Waystones names update once their surrounding settlement is recognized (`backfillOnRecognition`). **Player-chosen names are never overwritten.**
  - **Travel Rule:** `compat.waystones.travelRule` (`OFF`, `WARN`, `SURCHARGE`, `BLOCK`) restricts teleporting into occupied or contested settlements (waived for creative/ops, safe conduct, or an active `HOSPITALITY` agreement). On Forge `1.20.1`, where Waystones' teleport `Pre` event is not `@Cancelable`, `BLOCK` redirects destination to the traveler's own position with no warp cost or cooldown; on NeoForge `1.21.1`, `WaystoneTeleportEvent.Pre` cancels cleanly before any XP, item, or cooldown cost is consumed.

### Recruits & Recruits: Living Villages
- **Recruits `1.15.2` vs. `1.16.0`:**
  - `1.15.2` enables all 0.3.x military actions (`warfare`, `mobilization`, `transfer`) plus Living Villages and Living Realms unit lending (`lend`/`recall`). Sieges also honor Living Realms' Event Gate.
  - `1.16.0` (built against `api.governor`) registers the `mcakingdoms:realm` Governor module (`hire`/`fund`, Overworld only) and unit lending, while leaving 0.3.x military mixins off.
- **Recruits: Living Villages (`1.1.0`):**
  - Hooks and resident-preservation mixins activate **only** for the audited `1.1.0` release jar + Recruits `1.15.2`. If an existing world has protected integrated residents and a mismatched jar loads, startup refuses to prevent Living Villages from respawning residents unless `livingVillages.allowUnprotectedResidents = true`.
  - Keeps residents persistent (`persistentResidents`, spawned as MCA villagers if MCA is installed), prevents AI wars across active treaties or protected capitals, and lets operators adopt ordinary villages (`/kingdoms livingvillages adopt`).

### Currency, Quests, Crime, Conversations & External Settlements
- **Living Realms Companions:**
  - **Custom Trade Currency (`0.8.1+`):** Automatically supplies treasury denominations; changing the ladder creates a new currency version for newly founded realms without altering existing treasuries.
  - **Numismatic Overhaul Reforged Again (`2.0.1+` / `2.0.2+`):** Gold/Silver/Bronze coins and the per-player Numismatic purse work seamlessly as realm currency across tax payments, bail, market purchases, strongbox deposits (`Fund strongbox or treasury from purse`), and seizures—with automatic bronze/silver/gold conversion for both bronze-standard (`1:100:10000`) and Runecraft's silver-standard (`silver_coin = 1, gold_coin = 100`) coin ladders (`AUTO` selects after CTC). Physical money bags remain items.
  - **MCA Quests (`1.9.1+` / `2.0.0`):** Realm item-delivery jobs appear in the Quest Journal (`ExternalContractApi`). Earlier builds without `institutionalCompletionConsumer()` (`1.7.1` public source) keep ordinary guild deeds active while refusing paid workshop jobs (`legacy_consumer_contract`).
  - **MCA: Crime (`0.8.2+` / `0.9.7`):** Crime guards enforce unpaid tax arrest warrants in person via `FiscalEnforcementApi` (never issuing guard fines or teleporting offline players).
  - **MCA Conversations (`1.8.4+` / `2.0.0`):** Adds `realm_court` NPC dialogue topics for petitions, favors, audiences, and realm jobs.
- **Runecraft RPG Ecosystem Compatibility (`0.4.2+`):**
  - **`MCACorpses` & `MCAMobCompatibility`:** Revived MCA villagers transition from `DECEASED` back to `RESIDENT`, while `FakePlayer` instances and `MCAMobCompatibility` proxy/hostile entities are filtered out of citizen tracking and `nearby_npc` pickers.
  - **Modded Storage & Protection (`WorldContainers`):** Supports vanilla double chests and `ForgeCapabilities.ITEM_HANDLER` containers (such as `Sophisticated Storage`), while automatically skipping `Lootr` per-player containers and locked `Locks Reforged` chests.
  - **Biomes, Villages & Production Chains:** Includes biome tags (`Regions Unexplored`, `Traverse`, `Ars Nouveau`, `JNE`, `Deeper and Darker`), village structures/styles (`Lio's Outlandish Villages`, `End`/`Warped`/`Sky` outposts), subterranean/Deepslate/Nether/End resource scans, and workstation chains (`More Villagers`, `VillagersPlus`).
- **Millénaire & MineColonies:** Both are suppressed from duplicate native settlement recognition by default (`suppressNativeRecognition = true`), show up under *Other peoples' settlements* in the Village Ledger, trigger arrival banners and map markers, and name Waystones. Millénaire's legacy `biomeFallback` preview explicitly retains legacy biome + resolver semantics (`previewLegacyBiomeResolution` -> `Affiliation.BIOME`) rather than conflating regional homeland lookups with biome evidence. MineColonies owners can pledge colonies to a kingdom (`Pledge a colony`), and Millénaire supports an opt-in bidirectional reputation bridge (`compat.millenaire.reputationBridge`).
- **Standalone vs. Optional Living Realms (`0.5.2`):** `mcakingdoms-0.5.2-standalone.jar` excludes Living Realms completely; in the full jar, setting `[startup].enabled = false` pauses civics while native warfare continues normally. `CompanionHealthService` (`/kingdoms warfare companions`) publishes live detection, verified capability, and active native fallback per companion.
- **Client/Server Sync & Network Channels:** Both client and server must run matching **MCA: Kingdoms `0.5.2`** on Forge `1.20.1` or NeoForge `1.21.1`. Logical channels require exact client/server protocol agreement (`Server health` reports any capability or version mismatch; NeoForge `1.21.1` registers all payloads under the shared `mcakingdoms:main` registrar `"9"`):
  - `mcakingdoms:main` — protocol `10` *(Forge `1.20.1`)* / registrar `"9"` *(NeoForge `1.21.1`)*
  - `mcakingdoms:politics` — protocol `4`
  - `mcakingdoms:civic` — protocol `4`
  - `mcakingdoms:war_room` — protocol `4`
  - `mcakingdoms:interactions` — protocol `5`
  - `mcakingdoms:townstead_civic` — protocol `2`
  - `mcakingdoms:field_commands` — protocol `4` *(Forge `1.20.1`; shared registrar `"9"` on NeoForge `1.21.1`)*
