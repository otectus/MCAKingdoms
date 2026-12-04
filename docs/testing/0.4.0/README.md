# Testing 0.4.0 — Living Realms requirement record

This is the requirement-to-code and evidence ledger for the 0.4.0 handoff
(`MCAKingdoms_0.4.0_Living_Realms_Implementation_Handoff.md`). Status words:
**Implemented** (code, content and at least one automated check), **Partial** (implemented with a named gap) and
**Not implemented** (a blocker stated plainly). The build is **not** the complete 0.4.0 release that the handoff defines:
the companion contracts are implemented (2026-12-01, section below), but R16 and N06 keep named gaps, and the
Recruits 1.16 governor module is tested only on an unreleased source build.

## Checks run (2026-11-17)

Final jar `mcakingdoms-0.4.0.jar` SHA-256 `f98e8972…bb09` (all hashes in `build/v040-evidence/jars.sha256`).

| Check | Command | Result |
| --- | --- | --- |
| Unit tests, addon example, API jar | `gradlew-quiet.sh <repo> check` | PASS |
| Fiscal arithmetic | `FiscalEngineTest` (12 tests) | PASS: split sales equal one sale; fractions carry; duplicates once; offline periods without cap; a stopped server adds nothing; non-compounding capped fines; one stage per interval; oldest-first payments and credit; closing never sheds debt; prospective ordinances; appeals from records; per-kind production carry |
| Model | `RealmModelTest` (10 tests) | PASS: non-decimal exact change or a blocked payment; reservations and unconfirmed deposits; lost withdrawals return; money conserved between stores; acyclic bounded liege graph; tribute from collected receipts only (40 at 15% → 6); admission refuses neutral, spectator, far and wrong-dimension players and admits a resident or a recorded ally; state round trip; one custody owner per person |
| Definitions | `RealmDefinitionsTest` (4 tests) | PASS: shipped chains cover food, water, timber, stone, metal, tools and equipment; plans cover every required function, with a generic housing fallback; four presets; five mission families; two-part blocks charged once; the example pack loads; overlapping seeds refused; unsafe plans and production from nothing refused |
| GameTests | `python3 tools/test/run_gametests.py --seed -7539419663294119207` (final run `build/gametest-runs/20261117-174902`) | PASS: 138 of 138, including the `realms` batch (8): same-culture towns become separate realms and enroll once; deposits count only after the player's save, and a lost withdrawal returns; a wheat cycle consumes seed, wears the hoe, trains the worker and replants the loaded field; an offline player is billed for every period, and only the registered purse is seized, with money conserved; the gate refuses a bystander, admits a resident and continues after they leave; a cottage is built from reserved materials and registers housing; a traveller arrives as the same entity, once; starvation never harms a managed person while ordinary damage still does. Logs: `build/v040-evidence/logs/` |

**Not executed:** packaged client or server runs, full-stack runs with Recruits, Workers, Quests, Crime, Conversations,
Townstead or Custom Trade Currency installed, the fault-injection matrix of handoff 23.2 (only the store's rollback and
the evidence protocol are exercised), the nine end-to-end acceptance worlds of 23.3, a multi-hour soak, the
5/10/15-settlement performance measurements, and human usability sessions. No performance claim is made: the scheduler
time per pass is shown in `/kingdoms realm status`.

## Requirements

| ID | Status | Implementation | Evidence and gaps |
| --- | --- | --- | --- |
| R01 | Implemented | `RulerPlanner`, `RealmPetitions` | Decisions publish reasons; players influence through petitions, favours and offices. GameTests do not yet drive a planner decision end to end. |
| R02 | Implemented | `RealmService.roles/powers`, `Authority` | Legacy governments stay the only authority of their realm; native courts have no council veto. |
| R03 | Implemented | `RealmPetitions` (standing = residence, completed jobs, favours, outlaw status; donations excluded) | Unit-tested indirectly; no GameTest of a petition decision. |
| R04 | Implemented | Petitions, jobs and rescue contracts through Kingdom Tasks; realm jobs with goods as MCA Quests 1.9.1 external contracts (`QuestContracts`); petitions, audiences, favours and jobs through MCA Conversations 1.8.4 (`RealmConversations`, the `realm_court` topic) | Jobs without goods (rescue, escort) stay in Kingdom Tasks: Quests contracts carry item deliveries only. See [companion contracts](../../Living-Realms-Companion-Contracts.md). |
| R05 | Implemented | `WarService`: residents mustered and equipped from real armouries, march in travel custody, fight with native AI; Recruits soldiers lent to armies (`RecruitsRealms`, one executor per unit); Recruits 1.16 governor module hires for armies and takes realm funding | Recruits 1.16.0 is unreleased: tested on a source build of main `0acc0187`. Its unloaded-claim hooks are not called by Recruits yet; Kingdoms does not depend on them. |
| R06 | Partial | Occupation, imposed charters, independence by breach, uprisings and secession, alliances via existing agreements | Annexation as a sovereignty change and claimant civil wars are not separate flows: a successful uprising secedes. |
| R07 | Implemented | `ProductionService`, `ConstructionService`, stores | Real inputs, workers, tools, sites and outputs; buildings mint nothing. |
| R08 | Implemented | Settlement stores and the realm treasury; player purses and stalls stay private | — |
| R09 | Implemented | `CurrencyResolver` (operator → CTC descriptor → configured → emeralds); CTC 0.8.1 `CurrencyDescriptors` contract 1 with change events (`CustomTradeCurrencyEvents`) | Older CTC: configured money or emeralds apply. |
| R10 | Implemented | Scheduler on the simulation clock; production and trade run unloaded; world journal for unloaded harvests | Construction needs a short chunk ticket on its plot. Surveys need loaded chunks. |
| R11 | Implemented | `EventGate` and `model/Admission` | Unit tests and a GameTest. |
| R12 | Implemented | Durable admission, bounded chunk ticket, resume at start | GameTest: the event continues after its witness leaves. A restart during a battle is not tested. |
| R13 | Implemented | Expansion by rulers, staged buildings, founding expeditions | Founding depends on settlement discovery recognizing the camp. |
| R14 | Partial | Real casualties, captured supplies, damaged defences, occupation grievance | Civilian capture during battles and fire or explosion damage to player property are not implemented. Kidnapping covers capture by operatives. |
| R15 | Implemented | Recruits, Villager Workers and MCA Quests adapters; `mods.toml` declares them optional with tested ranges (`[1.15.2,1.16.0]`, `[2.1.0,2.2)`, `[1.6.5,1.9.1]`), the complete-distribution tuple is in `tools/test/companions.json` | Declared optional by the owner's decision of 2026-11-30, not mandatory. |
| R16 | Partial | Internal needs (food, water, housing, productivity, skills, emigration) when Townstead is absent; one needs owner; with Townstead api.v1: needs read into welfare, keyed relief, schedule holds for leased villagers, order ownership (`TownsteadCooperation`) | Without Townstead, schedules, rest and meetings are not simulated. Townstead's own order and storage transactions remain read-only (no public write API). |
| R17 | Implemented | MCA resident census, observed births, limited immigration with provenance, emigration in travel custody | — |
| R18 | Implemented | Hunger, grievance, productivity and emigration; `PopulationService.protect` | GameTest proves the guard. Townstead's and Recruits' own starvation settings are not tested against it. |
| R19 | Partial | Round-robin budgets per pass | Not measured at 5, 10 or 15 settlements. |
| R20 | Implemented | Independent start by default; datapack realm seeds applied once with receipts | Seed application is not covered by a GameTest. |
| R21 | Implemented | Resumable enrollment, legacy kingdoms preserved, prospective tax migration at login, identity outbox consumer | No old-world upgrade fixture was run. |
| R22 | Implemented | 36 Kingdom Tasks, commands, Book topics, blocks, in three languages | No manuscript-screen changes beyond the task forms; no GUI scale or narration session. |

| ID | Status | Notes |
| --- | --- | --- |
| N01 | **Partial** | See R04, R05, R15 and R16. |
| N02 | Implemented | Production levy, trade tax, resident dues, business receipts and licence; visitors untaxed. |
| N03 | Implemented | Negotiated and imposed charters keep the local government; tribute, aid, protection, autonomy, release and independence. |
| N04 | Implemented | Notices, grace, fines, seizure, arrest, outlaw status and resolution. |
| N05 | Implemented | No inactivity cap or offline exemption; GameTest with an absent player. |
| N06 | Partial | Rescue, sabotage, cargo theft, kidnapping and assassination by player operatives. NPC-against-NPC kidnapping and assassination are not implemented. |
| N07 | Implemented | Scouting, knowledge with provenance, favours and petitions; no informant network. |
| N08 | Implemented | [Provenance](../../Living-Realms-Provenance.md). |

## The sixteen scenario briefs

| Scenario | How it plays in this build |
| --- | --- |
| The first public budget | A preset is published and *Public budget* shows the ordinance, shares and collections. |
| The disputed bill | *Appeal a tax bill* is decided from the records and credits any adjustment. |
| Work in lieu of payment | A `WORK_OFF_TAX` job credits the tax case. Offering it from a task is not implemented: rulers post supply jobs. |
| A village short of grain | The ruler imports food by caravan or posts a funded delivery job. |
| A charter of protection | *Propose a vassal charter* (template `protection_pact`); a sealed document item is not produced. |
| The unpaid obligation | Late tribute becomes a breach and then a dispute; inability and refusal are recorded apart. |
| The broken promise | A failed protection duty is a breach that lets the vassal claim independence. |
| A founding expedition | Ruler-driven expeditions found a settlement once discovery recognizes the camp. |
| The damaged crossing | A damaged crossing stops caravans until a repair restores it. |
| The missing shipment | Cargo theft leaves a missing-shipment record and a recovery job. |
| A prison rescue | *Plan a covert operation* → rescue → escort home. |
| The captured official | Kidnapping, a regency for a captive ruler, ransom or a rescue reward from the ruler. |
| An attack on command | Assassination by the operative's own hand; succession follows the realm's law. |
| The depleted army | Food and morale blockers; weary rulers demobilize. |
| A town after war | Repairs consume materials, and relief caravans run. Resettlement of people is limited to emigration. |
| A contested crown | Uprisings with a leader can secede. Dynasty-based claimant wars are not connected. |

## Integrations requested as 0.3.2 (2026-11-30)

The pasted "MCA: Kingdoms 0.3.2" handoff (settlement resolver, Waystones, Millénaire, MineColonies, Runecraft RPG
compat), folded into this release by the user's decision. Plan, verified jar facts, generators and logs:
`build/v032-evidence/` (`WORKPLAN.md`, `scripts/run_packaged.py`, `runtime/summary.txt`). Operator and pack documentation:
[Other mods' settlements](../../Other-Mods-Settlements.md), [Waystones](../../Waystones-Integration.md).

### Checks run

Every packaged run below used the final jar `mcakingdoms-0.4.0.jar` SHA-256 `58ba7596…e8f3` (hashes in
`build/v032-evidence/final-jars.sha256`; run directories `build/v032-evidence/runtime/{waystones-2, millenaire-2,
minecolonies-1, moonlight-1, waystones-unsupported-1, waystones-untested-build-1, initial-1}`). The 0.3.1 Waystones version
gates (`waystones-unsupported`, `waystones-untested-build`) and the standalone `initial` phase also pass on it.

| Check | Command | Result |
| --- | --- | --- |
| Unit tests, API jar, addon example | `gradlew-quiet.sh <repo> check build` | PASS (479 tests; new: `ExternalSettlementsTest` 10, `MillenaireCulturesTest` 4, `KingdomsEventTriggerTest` 3, `WaystoneNamesTest` +4) |
| GameTests | `python3 tools/test/run_gametests.py --seed -7539419663294119207` (`build/gametest-runs/20261130-213755`) | PASS 141 of 141, including the `external` batch (3): automatic recognition leaves an autonomous external settlement alone and resumes when its provider is gone; MCA: Kingdoms' own settlement wins where both exist, a discovery is recorded once, the buffer reaches exactly as far as set; a development plot inside an external settlement is refused with `EXTERNAL` |
| Packaged: Waystones 14.1.21 + Balm 7.3.44 | `run_packaged.py waystones` | PASS 34 + 11 checks: the 0.3.1 checks, follow mode (managed stones follow a rename with free numbers; players' stones do not, even with the same text), discovery on activation, Ledger lines only for stones the reader activated, backfill of an observed random name once a settlement is recognized; restart keeps every name; store schema 2 |
| Packaged: Millénaire 9.1.1+mc1.20.1 + Waystones | `run_packaged.py millenaire` | PASS 16 + 4 + 6 checks: a village spawned with Millénaire's own command (*Sainte-Honorine les-pâtures*, 23 buildings) is reported with Millénaire's name, Norman culture and Serenum by the bundled mapping; a bell and beds inside it are not recognized; a waystone there takes its name, records its source and counts as discovery; the waystone follows Millénaire's own rename; everything survives a restart; with Millénaire removed the server starts, `mcakingdoms_external_settlements.dat` is byte-identical, the waystone keeps its name and recognition resumes |
| Packaged: MineColonies 1.20.1-1.1.1318 (+ Structurize, BlockUI, Domum Ornamentum) + Waystones | `run_packaged.py minecolonies` | PASS 12 checks: a colony made through MineColonies' API is reported with its name, key and owner; its claim answers membership; nothing is recognized inside; a pledge becomes its affiliation; a waystone takes its name |
| Packaged: Moonlight 2.16.39 + Map Atlases 6.0.20 | `run_packaged.py moonlight` | PASS 3 checks: the marker source binds; Moonlight receives a Serenum marker named after a settlement the reader discovered, and none for a player who has not |

### Requirements

| Handoff item | Status | Where |
| --- | --- | --- |
| Isolated, optional compat packages | Implemented | `compat/millenaire`, `compat/minecolonies`, `compat/maps`, `compat/waystones`; providers registered only when their mod is loaded; reflection only |
| Unified settlement resolver | Implemented | `api/external`, `external/` |
| Waystones: default naming, template, duplicates, rename preservation, load order, backfill, rename sync | Implemented | `WaystonesIntegration`, `WaystoneNames`; config `compat.waystones` |
| Waystones: discovery sync, Ledger display, travel rules, cleanup | Implemented; travel rule not run | The travel rule (`WaystoneTravel`) was not exercised in a packaged run (it needs a contested settlement); it is off by default |
| Millénaire: recognition, names, culture mapping, Ledger and banners | Implemented | Mapping path is `mcakingdoms_compat/millenaire_cultures/` (the core loader refuses unknown folders under `mcakingdoms/`) |
| Millénaire: reputation bridge, coexistence, Waystones cross-compat | Implemented; bridge unit-tested only | The bridge's arithmetic is unit-tested; a packaged run with reputation changes was not made |
| MineColonies | Implemented | Colony officers are read but no colony had officers in the packaged run |
| Map markers | Implemented: Moonlight (maps, Map Atlases), JourneyMap markers, Antique Atlas 4 via Surveyor, Xaero's and JourneyMap waypoints on request | Added on request (2026-11-30, below); none of these mods is in the pack |
| Claims, teams, quests | Implemented for quests (advancement trigger); FTB Teams/Chunks and Bountiful deferred | Reasons in [Other mods' settlements](../../Other-Mods-Settlements.md#runecraft-rpg-scope-2026-11-30) |
| Modded village packs | Implemented | `#mcakingdoms:settlement_structures`, `structure_styles/modded_*.json`; Towns and Towers and CTOV checked on a packaged server (below); the pack's other village mods not installed in a run |
| Runic progression | Implemented | Accepts Runic Skills 2.4.2, Gods 0.3.0, Races 1.7.3 (members checked against the installed jars; not run in-game) |
| Config, Book, lang, MODMAP, changelog | Implemented | 80 keys in en/es/zh; Book topics `waystone_names` (updated), `other_settlements`, `maps_and_quest_triggers` |
| Save safety | Implemented | Packaged `millenaire-absent`; stores keep newer or damaged files read-only |

**Not executed:** a client session (the Ledger's *Other peoples' settlements* page, the arrival banner for an external
settlement and map markers drawn in Map Atlases were not looked at on screen); the travel rule against a contested
settlement; the reputation bridge and mirror on live Millénaire reputation; a full Runecraft RPG pack profile (356 mods,
client and server); the modded village packs installed; MineColonies with officers and owner-residence affiliation.

### Map and village-pack integrations added on request (2026-11-30, later)

JourneyMap, Xaero's Minimap and World Map, Antique Atlas 4, Towns and Towers and CTOV, none of which is in the Runecraft
RPG pack. Jars from Modrinth, SHA-512 checked (`build/v032-evidence/map-mods.txt`); APIs read from the jars
(`build/v032-evidence/jars/`). Every run below used `mcakingdoms-0.4.0.jar` SHA-256 `b38f5f71…`; the final jar `7082b87d…`
differs from it only in the Book's `other_settlements` pages (text, three languages). The same `b38f5f71…` jar passed fresh
runs of all the earlier phases (`waystones-3`, `millenaire-3`, `minecolonies-2`, `moonlight-2`, `waystones-unsupported-2`,
`waystones-untested-build-2`, `initial-2`: all pass).

| Check | Command | Result |
| --- | --- | --- |
| Unit tests, `check build`, `check_mod` | `gradlew-quiet.sh <repo> check build`; `check_mod.py` | PASS: 484 tests (new `MapPointsTest` 3, `XaeroWaypointsTest` 2); 0 errors |
| GameTests | `run_gametests.py --seed -7539419663294119207` (`build/gametest-runs/20261130-222128`) | PASS 141 of 141 |
| Village data against the jars | `python3 -I build/v032-evidence/scripts/verify_village_data.py` | PASS: every Towns and Towers and CTOV id in the style rules and tag exists |
| Packaged server: Towns and Towers 1.12 + Cristel Lib, CTOV 3.4.14 + Lithostitched | `run_packaged.py village-packs` | PASS 15 checks: structures registered and counted as villages; the piglin village only via `#mcakingdoms:settlement_structures`; in the Nether (no biome rule) a CTOV mushroom village resolves to Shimaguni and a T&T snowy taiga village to Lunari by style |
| Packaged server: JourneyMap 6.0.8 | `run_packaged.py journeymap` | PASS: the dedicated server starts with the client plugin present (JourneyMap lists only its own server plugin); points per player, none for a stranger |
| Packaged server: Surveyor 1.2.4 under Connector + Forgified Fabric API | `run_packaged.py surveyor` | PASS 6 + 4 checks: landmarks per player with name, nobody else owns them, saved across a restart; a merged-away settlement's landmark swept at the first update |
| Packaged client: JourneyMap | `python3 build/v032-evidence/scripts/maps_client.py journeymap` | PASS: points reach the client; the plugin attaches and draws the marker; *Add as a waypoint* adds a JourneyMap waypoint, listed by JourneyMap; minimap screenshot `runtime/client-journeymap-2/screenshots/` |
| Packaged client: Xaero's Minimap + World Map | `maps_client.py xaero` | PASS: Xaero's "New Waypoint" screen opens pre-filled (name, coordinates, Dark Green for Yew, Overworld), the confirmed waypoint is listed (screenshots in `runtime/client-xaero-3/screenshots/`) |
| Packaged client: Antique Atlas 4 + Surveyor under Connector (singleplayer) | `maps_client.py atlas` | PASS: the landmark reaches the client, Antique Atlas picks `mcakingdoms:textures/atlas/marker/settlement.png`, lists it at zoom 0–6, and draws it (screenshot `runtime/client-atlas-9/screenshots/maps-atlas.png`) |

Found and fixed while testing: Antique Atlas listens only to Surveyor's client events, which the singleplayer host does
not get for a landmark added mid-game, and Surveyor files the host under a fixed host id; the bridge now owns landmarks by
`Surveyor.getUuid` and the host's client resyncs Surveyor when its list changes. Xaero's adds a shared waypoint only after
the player confirms its own screen, so the Ledger says nothing itself for Xaero's. Plain RGB colour matching turned Yew's
green into grey for Xaero's; the match is hue-first.

**Not executed:** a dedicated server with a separate Antique Atlas client (the remote-client sync path is Surveyor's own);
JourneyMap and Xaero's in multiplayer; Towns and Towers and CTOV villages generated in a world (only registry, tag and
style resolution were run); Connector with the full Runecraft RPG pack.

## Companion contracts (2026-12-01)

Every contract in [Living Realms companion contracts](../../Living-Realms-Companion-Contracts.md), on both sides where
the companion is ours. Final jar `mcakingdoms-0.4.0.jar` SHA-256 `8266ea355f9410582575ccefead4174efa8667d79124873162ae8e080445188c`.
Evidence: `build/companion-evidence/` (plan `WORKPLAN.md`, jars in `downloads/`, runs in `runtime/`, logs in `logs/`).

| Check | Command | Result |
| --- | --- | --- |
| Kingdoms build, unit tests, API and acceptance jars | `gradlew-quiet.sh . build productionTestJar -I tools/test/production-tests.gradle --offline` | PASS; 484 unit tests, 0 failures, 1 skipped (`/tmp/gradle-.-build-20261201-015510.log`) |
| GameTests (fresh directory, seed -7539419663294119207) | `python3 tools/test/run_gametests.py --seed -7539419663294119207` | PASS, 146/146 (`build/gametest-runs/20261201-014141`), including five companion tests in `CompanionContractGameTests` |
| MCA: Crime 0.8.2 | `gradlew-quiet.sh MCACrime build` | PASS; 3043 tests, 0 failures, 26 skipped |
| MCA Quests 1.9.1 | `gradlew-quiet.sh MCAQuests build` | PASS; check 1730 tests, 0 failures, 16 skipped |
| MCA Conversations 1.8.4 | `gradlew-quiet.sh MCAConversations build` (content regenerated with `generateConversationContent`) | PASS; 1987 tests, 0 failures, 14 skipped |
| Custom Trade Currency 0.8.1 | `gradlew-quiet.sh CustomTradeCurrency build` | PASS; 48 tests, 0 failures |
| Packaged boots: full tuple with Recruits 1.15.2, with Recruits 1.16.0, older companions (Crime 0.8.1, Quests 1.9.0, Conversations 1.8.3), MCA only | `python3 -I build/companion-evidence/scripts/run_companions.py` | PASS, 4/4 on the final jar (`runtime/summary.txt`, runs `*-3`/`full-recruits116-4`); every companion's status line as documented |
| Packaged acceptance `companions` (CTC currency, Townstead writes, Workers and Recruits adapters, governor module, Quests and Conversations contracts, Crime request/replay/lookup/cancel/acknowledge) | `tools/test/integration_runtime.py --phase companions` | PASS, 15 checks each on Recruits 1.15.2 and 1.16.0 on the final jar (`runtime/accept-docs-*`; earlier `accept-final-*` on `079174d3…`, which lacked only the Book topic) |
| Townstead 0.8.1 with MCA 7.7.1-beta.6, four boots | `tools/test/integration_runtime.py --phase townstead` | PASS (`runtime/townstead081-1`, jar `f8083eac…`, which lacks only the validated-tuple list and the Book topic added afterwards) |
| Companion jars against the manifest | `python3 -I tools/test/verify_companions.py --mod …` | PASS for Crime 0.8.2, Quests 1.9.1, Conversations 1.8.4, CTC 0.8.1, Recruits 1.16.0, Townstead 0.8.1, Workers 2.1.0 |

**Not executed in a packaged server:** a Villager Workers worker actually working a realm job, a Recruits Governor hiring
for an army or receiving funding, Townstead relief applied to a real hungry villager, a Crime guard arresting on a
Kingdoms warrant, a realm job completed through the Quests journal, and a court conversation in the dialogue screen.
These paths are covered by the GameTests (with provider ports) and the companions' own unit tests, not by end-to-end
play.


## Latest MCA, Numismatic Overhaul, Custom Trade Currency 0.8.1 (2026-12-01)

Requested the same day: Custom Trade Currency's version is 0.8.1 (it was 0.1.2), MCA Conversations' startup crash on MCA
7.8.0-beta.1, Numismatic Overhaul support, and every MCA-family mod on the latest MCA (7.7.2+1.20.1 for Forge,
7.8.0-beta.1+1.21.1 for NeoForge). Final Kingdoms jar `mcakingdoms-0.4.0.jar` SHA-256
`2fa5bd4a219d1fd0521c4c59d79237f4eb1704627b97def1d55c6e78104ee48f`. Evidence: `build/companion-evidence/mca-latest/`
(plan `WORKPLAN.md`, jars in `jars/`, scripts in `scripts/`, logs in `logs/`, Forge runs in `forge-runtime/`, NeoForge
runs in `neo-server/instances/`).

| Check | Command | Result |
| --- | --- | --- |
| Conversations crash, reproduced | `neo_boot.py conv183-mca780` (Conversations 1.8.3 + MCA 7.8.0-beta.1, NeoForge 21.1.234) | Crash as reported: `InvalidInjectionException` on `mcaconversations$holdStillWhileTalking`, expected `(VillagerEntityMCA, long, CallbackInfo)` (`logs/conv183-mca780-crash.txt`) |
| Conversations crash, fixed | `neo_boot.py conv184-mca780` and `conv184-mca7736` | PASS on 7.8.0-beta.1 (timed handler woven into the exported `InteractTask`) and 7.7.36-beta.3 (one-argument handler woven) |
| MCA Conversations 1.8.4, Forge and port | `gradlew-quiet.sh MCAConversations build`; `… MCAConversations_1.21.1 build` | PASS; 1987 tests (14 skipped) and 2028 tests (14 skipped), 0 failures. Probes include 7.7.2 and 7.8.0-beta.1 |
| Custom Trade Currency 0.8.1 | `gradlew-quiet.sh CustomTradeCurrency build` | PASS; 50 tests, 0 failures (new `CurrencyPresetTest`) |
| MCA: Kingdoms | `gradlew-quiet.sh . build productionTestJar -I tools/test/production-tests.gradle --offline` | PASS; 485 unit tests, 0 failures, 1 skipped (new `numismaticOverhaulCoinsPayAndGiveChange`) |
| GameTests (fresh directory, seed -7539419663294119207) | `python3 tools/test/run_gametests.py --seed -7539419663294119207` | PASS, 146/146 (`build/gametest-runs/20261201-031425`) |
| MCA: Crime 0.8.2, Quests 1.9.1, Reputation 0.6.2, Mob Compatibility 0.3.2 (Forge) | `gradlew-quiet.sh <mod> check` (Crime and Reputation with `test --rerun`) | PASS; 3043, 1732, 908 and 170 tests, 0 failures; each MCA probe replays 7.7.1-beta.6 and 7.7.2 |
| Ports: Crime 0.8.1, Quests 1.9.1, Mob Compatibility 0.3.2, Reputation 0.6.2 | `gradlew-quiet.sh "1.21.1 Ports/<mod>" check` / `test --rerun` | PASS; 3137, 1757, 170 and 997 tests, 0 failures. Quests needed `Building#getFloorCells` (7.8 dropped `getSize`); Reputation's audited members all exist in 7.8.0-beta.1 (`-Pmca_version=7.8.0-beta.1+1.21.1`; only the deliberate artifact-hash pin differs) |
| Forge packaged boots on MCA 7.7.2 | `python3 -I build/companion-evidence/mca-latest/scripts/forge_boot.py` | PASS 3/3: the whole family with CTC 0.8.1 and Numismatic Overhaul 2.0.1 (every contract line, MCA villagers spawned, Conversations hold woven); Numismatic Overhaul alone (`Numismatic Overhaul coins` chosen); CTC with the `NUMISMATIC_OVERHAUL` preset (ladder `bronze=1, silver=100, gold=10000`) |
| NeoForge packaged boots of the ports | `neo_boot.py family-mca780` / `family-mca7736` (NeoForge 21.1.265, GeckoLib 4.8.3, owo-lib 0.12.15.6-beta.1, Numismatic Overhaul 2.0.1) | PASS on 7.8.0-beta.1 and 7.7.36-beta.3: every port binds, Crime registers `mcacrime:numismatic`, MCA villagers spawn |
| Companion boots and acceptance on the final jar | `run_companions.py`; `integration_runtime.py --phase companions` | PASS 4/4 (`runtime/*-4`, `full-recruits116-5`); PASS 15 checks each on Recruits 1.15.2 and 1.16.0 (`runtime/accept-ctc081-*`) |
| Companion jars against the manifest | `python3 -I tools/test/verify_companions.py --mod …` | PASS for all seven; the rebuilt Quests, Conversations and CTC hashes are recorded in `tools/test/companions.json` |

Numismatic Overhaul Reforged (Nyfaria) has no 1.20.1 or 1.21.1 build; Reforged Again uses the same mod id and items, so
both are covered by id. Its NeoForge build needs owo-lib without declaring it (Modrinth lists it).

**Not executed:** a realm treasury paying or receiving Numismatic Overhaul coins in play, a quest reward paid in them, a
Crime fine taken from the purse, and a conversation held while a villager follows on MCA 7.8 (the hold is verified as
woven, not observed). These paths are covered by unit tests only.
