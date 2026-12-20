# MCA: Kingdoms

Give every village a lasting place in the world.

MCA: Kingdoms recognizes settlements, assigns each one a permanent name and kingdom, and keeps that identity stable across restarts and datapack changes. By default (**Connected Homelands**, `territory.mode = "HOMELANDS"`), each participating kingdom spans one continuous regional homeland per dimension so villages stay unified across varied terrain; `territory.mode = "BIOME"` keeps the classic per-biome and structure-style classifier as an explicit opt-in.

## Getting started

1. Put either `mcakingdoms-0.5.4.jar` (Full edition, including Living Realms) or `mcakingdoms-0.5.4-standalone.jar` (Core + Standalone Native Warfare, without Living Realms) in the `mods` folder on both the client and the server. MCA Reborn is optional. The `-api.jar` and `-sources.jar` files are development artifacts and are not installed.
2. Press the **Kingdom Hub key — K by default** (rebind it under Controls › MCA: Kingdoms) to open the **Homelands** map view or browse tasks. Press **V by default** (or use a crafted **Field Journal** or **War Horn**) to open **Field Command** for tactical orders and **War Room V2**.
3. Walk into a village: the first time, a quiet title names it and its kingdom with a reminder to press K for **Kingdom Hub**.
4. In **Kingdom Hub**, check your bearings, choose **Make this my home** after sleeping in a bed, or browse **Browse open local jobs**, **Guilds**, and **Known Settlements**. **Features on this server** shows which optional layers the server enables.
5. Craft the books when you want them:
   - **Book of Kingdoms** — one book and one paper, shapeless. It explains every system, includes live server-synced crafting recipes, and opens matching tasks.
   - **Village Ledger** — paper across the top row; paper, book, paper in the middle row; a compass in the bottom middle. It lists the settlements you have discovered, by kingdom.

If Read this settlement finds nothing yet, walk further into the village and try again: settlements are recognized from village structures and from clusters of beds, bells and workstations in loaded chunks.

## Features

- **Kingdom Hub (`K`):** browse and run settlements, residence, guilds, politics, diplomacy, trade, and Living Realms actions without typing UUIDs. **Features on this server** summarizes what is active.
- Persistent settlement names, kingdom membership, territory, and discovery records
- Register your own civic residence: the server checks that your bed-set respawn point is in the settlement and that you are there, and a cooldown applies to moves. It is a civic record, not a land claim.
- Optional political notices for foundings, accessions, vacancies and memorials, turned on per player, plus office badges above public office holders. Names and skins are never changed.
- Six kingdoms with distinct name pools, biome rules, colors, and heraldry
- **Standalone Native Warfare (`0.5.4`):** independent town councils, non-royal military careers, native `Soldier` companies (including leased MCA adults and generated professionals with individual faces) across 9 roles, 9 layered uniforms, and 3 tiers, 5 craftable military site blocks (Command Standard, Muster Post, Supply Depot, Field Camp, Field Barricade) plus Field Journal and War Horn, 6-stage sieges with reversible temporary fieldworks, a 7-surface **War Room V2** (plus conditional `8. Recruits` tab) with a fog-of-war Campaign Map, the `V` Field Command wheel/list and quiet HUD, positional battlefield audio, and 4 server presets (`PEACEFUL`, `WITNESSED`, `LIVING_WORLD`, `FRONTIER`) — works with no army or economy companion required
- **Living Realms (optional, in the full jar):** autonomous rulers, physical production chains, storehouses, strongboxes, market stalls, caravans, published taxes, vassal charters, armies, and covert operations
- Dynasty and court: laws of succession read from MCA family trees (every government starts with Manual only, which changes nothing), ceremonial ranks in each kingdom's own style, claims, legitimacy, memorials and mourning
- Kingdom banners, heraldic shields, court noticeboards, a seal press and charters that are official only while the record they prove holds
- Optional settlement development (off by default): public works funded with real deliveries, small works built safely on surveyed plots, and an abstract goods ledger; no currency and no tax
- Automatic detection of village structures and village point-of-interest clusters
- The Book of Kingdoms guide and the Village Ledger, with kingdom filters and detail pages
- Configurable settlement-entry titles and heraldry
- Operator tools: Server health, companion capability checks, reload reports that name rejected definitions, village reconciliation, performance profiling, and `/kingdoms help`
- Datapack-defined kingdoms, names, biome and structure rules, politics, guilds, realms, native warfare (`mcakingdoms_warfare/`), and world content
- Public API for addons (including Realms v1 and `NativeWarfareApi` v1)
- Optional Minecraft Comes Alive Reborn integration
- English, Spanish and Simplified Chinese

The core is durable village and civic identity. Kingdom standing, governments, guilds, standalone native warfare, Living Realms, world sites and an evolving world are optional layers built on it. Each depends on server settings and, for some, companion mods; the in-game Book of Kingdoms and **Features on this server** explain what applies on your server.

## Requirements

- **Forge 1.20.1:** Minecraft `1.20.1`, Forge `47.x` (built with `47.4.23`), Java `17`
- **NeoForge 1.21.1:** Minecraft `1.21.1`, NeoForge `21.1.x` (built with `21.1.268`), Java `21`
- Required on both client and server (use matching `0.5.4` builds on both sides)

## Minecraft Comes Alive Reborn

MCA Reborn is optional. MCA: Kingdoms works as a standalone settlement and warfare system when MCA is absent.

On Forge `1.20.1`, the optional dependency metadata accepts MCA Reborn `7.6` and later; runtime validation used `7.6.26+1.20.1`, `7.7.1-beta.5+1.20.1`, `7.7.1-beta.6+1.20.1`, `7.7.2+1.20.1`, and `7.7.5` (with Architectury API `9.2.14` when required by older MCA builds). On NeoForge `1.21.1`, it accepts MCA Reborn `7.7` and later (verified with `7.8.x`, including `7.8.2+1.21.1` and `7.8.4+1.21.1`). Newer builds are capability-probed and fail closed per capability. With MCA, MCA: Kingdoms recognizes MCA villages, records an MCA villager's civic origin and residence from positive home evidence, reads family trees for dynasty succession, and synchronizes scoped Kingdoms office/regency recognition onto linked MCA Blueprint screens and rule checks without modifying global MCA rank rules.

MCA: Kingdoms civic identity is stored separately from MCA identity. The integration does not overwrite a villager's personal name, family relationships, home, genetics, personality, dialogue state, or relationship values. A resident can remain the same MCA character while their settlement is renamed or administered through MCA: Kingdoms.

## Other companions

All optional — every integration fails closed per capability with native fallbacks, and Server health (`/kingdoms health` / `/kingdoms warfare companions`) reports live status:

- **Townstead** `0.7.6`, `0.8.0` or `0.8.1` (validated, open upper bound). With `0.8.x`, realms read its villagers' needs, feed the hungry from their stores and pause its schedules for villagers on realm duty.
- **Recruits** `1.15.2` for legacy military actions and lending soldiers to realm armies; **Recruits `1.16`** adds a Governor module that hires and is funded for the realm. Native warfare runs with its own native soldiers even when Recruits is absent.
- **Recruits: Living Villages** `1.1.0` (with Recruits `1.15.2`, SHA-verified) for integrated villages, persistent residents, and war arbitration.
- **Villager Workers** `2.1.x` to run realm production with your own workers.
- **MCA Quests** `1.6.5+` for guild jobs and commissions; `1.9.1+` (`1.9.2` and `2.0.0` supported) puts realm delivery jobs in your quest journal. Paid workshop jobs also need a Quests build with the MCA: Kingdoms institutional contract; Server health shows whether yours has it.
- **MCA Reputation** `0.6.1+` (`0.6.6` supported) for live standing synchronization.
- **MCA: Crime** `0.7.5+` for paid workshop jobs; `0.8.2+` (`0.9.7` supported) lets its guards arrest for unpaid realm taxes.
- **MCA Conversations** for kingdom-gated topics; `1.8.4+` (`2.0.0` supported) adds petitions, audiences, favours and realm work in conversation.
- **Custom Trade Currency** `0.8.1` for realm treasuries in its coins.
- **Numismatic Overhaul** (`numismaticoverhaul`: Reforged Again `2.0.2` on Forge `1.20.1`; Reforged Again `2.0.0`/`2.0.1` and NotSosig `4.0.0` on NeoForge `1.21.1`) for realm treasuries in its gold, silver and bronze coins **and** per-player Numismatic purses with automatic coin scaling.
- **Waystones** (`14.1.21` + Balm `7.3.44` on `1.20.1`) for automatic settlement naming, follow renames, and contested-settlement travel rules.
- **External settlements & map mods:** **Millénaire** and **MineColonies** settlements appear in the Village Ledger, arrival banners, and Waystones without duplicating native claims; **JourneyMap**, **Xaero's**, **Map Atlases** (Moonlight), and **Antique Atlas 4** (Surveyor) display discovered settlements.

The README and the Compatibility guide in the repository separate the accepted range, the validated jar and the public source. With **MCA Capitals** installed, each kingdom whose village is a governing Capitals capital has its crown governed by Capitals, while its civic offices, agreements and guilds continue here; Capitals is only read.

## For modpack authors

All geography, naming, politics, guild, realm, and native warfare (`mcakingdoms_warfare/`) definitions are datapack resources. Packs can add or replace kingdom definitions, name pools, biome and biome-tag rules, structure-style rules, political definitions, guild rules, unit roles, formations, doctrines, siege layouts, war aims, scenarios, and world content without rebuilding the mod. A reload reports each definition domain as accepted or rejected, and a rejected domain keeps its previous definitions. Existing settlements retain their saved identities after a reload unless an operator explicitly changes them. Peaceful and warfare configuration presets are included in the documentation.

Two runtime jars are published for `0.5.4`: `mcakingdoms-0.5.4.jar` (Full, with Living Realms) and `mcakingdoms-0.5.4-standalone.jar` (without Living Realms). Switching between them preserves existing worlds and custody blocks safely. The release also includes a classes-only `-api.jar` artifact (`McaKingdomsApi`, `KingdomsRealmsApi`, and `NativeWarfareApi` v1) for addons that need settlement lookup, civic identity, warfare hooks, or lifecycle events without depending on MCA classes.

MCA: Kingdoms is All Rights Reserved.

## New in 0.5.4: Settlement-Scoped Treasuries, Unified Authority, MCA Blueprint Rank Sync & Steward Briefings

- **Settlement-scoped treasuries & fiscal isolation (`TreasuryResolver`, `FiscalHoldService`):** Scopes public treasuries per host settlement so split-settlement worlds never share or debit another town's treasury; pauses billing, fines, and warrants cleanly during missing or quarantined treasuries without hidden penalties; and hardens tax/bail/market/job custody transfers with save-confirmed receipts. Stop the server and back up the full world before upgrading; inspect migration readiness via `realm.diagnostics` / `realm.resolve_treasury` and `/kingdoms realm status`.
- **Unified Server Authority & Scoped MCA Blueprint Rank Sync:** Consolidates canonical settlement, legacy government, Living Realms court/regency, and Townstead ownership checks behind `AuthorityResolver`, and synchronizes Kingdoms office/regency recognition onto linked MCA Blueprint screens and server rule checks for **MCA Universal `7.7.5`** and **MCA NeoForge `7.8.4`** without fabricating MCA tasks or permanent ranks.
- **Redesigned Kingdom Hub (`K`) & Separated Realm Jobs:** Opens directly onto your local settlement story and at most 3 controls (**Primary**, **Journal**, **Index**) via `START` (`interactions` protocol `6`), separates `openJobs` into `[Accepted]`, `[Local]`, and `[<settlement>]`, and keeps keyboard search (`/` / `Ctrl+F`), **All tasks**, **Book of Kingdoms**, and **Settings** one step away.
- **Steward Briefings (`mcakingdoms_steward.dat`):** Newly committed rulers/regents receive a one-time non-binding briefing from an eligible adult NPC steward (or council letter fallback) configurable between **Approach in person**, **Letters only**, and **Quiet (manual Journal only)** in **Settings → Politics**.

## New in 0.5.3: Leased Companies, Layered Uniforms & Numismatic Purse Parity

- **Leased MCA adult companies & 9 layered uniforms:** Military companies now deploy leased MCA adults (`/kingdoms warfare lease` / `dismiss`) and retain generated professionals by UUID across 9 layered uniforms, 3 equipment tiers, kingdom colours, shoulder crests, and individual faces.
- **Hardened Numismatic Overhaul purse bridge:** Full Forge `1.20.1` (`2.0.2`) and NeoForge `1.21.1` (`2.0.0`/`2.0.1` & `4.0.0`) purse parity with exact coin scaling and zero partial debits.

## New in 0.5.2: Connected Homelands, War Room & Name Sync

- **Continuous regional homelands by default (`territory.mode = "HOMELANDS"`):** Each kingdom receives one seeded, smoothly bent homeland region per dimension so nearby villages across mixed biomes share a coherent frontier instead of shifting settlement cultures per biome patch. Existing settlements retain their saved kingdoms on update; `territory.mode = "BIOME"` restores legacy biome classification cleanly.
- **In-game Homelands map view (`K` › Homelands):** Player-centered north-up contour map (`4,096` / `8,192` / `16,384` block windows), accessible geometric patterns and directions legend, knowledge-filtered town markers (highlighting differing historical exceptions), and separated local homeland, saved settlement, government, and permission-checked controller context.
- **Safe operator migration & tools:** Stable start-chunk placement coordinates (`PlacementPoint`), Schema 2 world profiles (`mcakingdoms_settlements.dat`) reserving polygons cleanly if a pack removes a frozen ID, `/kingdoms territory here|inspect|layout|review|apply`, Kingdom Tasks parity, and serialized page reviews with backup reminders and single-use bound confirmation tokens.
- **War Room V2 handshake & MCA Village Name Sync (`Forge 1.20.1 & NeoForge 1.21.1`):** Fixed War Room V2 opening crashes and incomplete-snapshot states with explicit request/response synchronization, keeps optional `MCA: Quests` guild commissions working without NeoForge commission boards, and synchronizes village/blueprint names bidirectionally with MCA Reborn (`McaVillageNameSync`, per-village `LastSyncedMcaNames` watermark) while preserving deliberate renames in either mod.
- **Civic Manuscript UI, Field HUD & Market Polish:** Unified manuscript controls (`BookSkin`/`BookButton`), updated `Field Journal` and `War Horn` textures, clearer market stall item/price/stock rows with quantity review, refined Field Command HUD and wheel layout, and smoother Homelands map pan/zoom controls.

## New in 0.5.x: Standalone Native Warfare & 0.5.1 Usability Update

- **Full Forge `1.20.1` & NeoForge `1.21.1` parity:** Both loaders ship the `0.5.4` release in Full (`mcakingdoms-0.5.4.jar`) and Standalone (`mcakingdoms-0.5.4-standalone.jar`) editions, with Living Realms cleanly decoupled behind an optional bridge so native warfare runs with or without Living Realms, Recruits, Living Villages, or MCA Reborn.
- **Native armies, sites & field gear:** Vanilla-AI native `Soldier` entities across 9 roles × 3 tiers (`Watch`, `Guard`, `Marksman`, `Outrider`, `Scout`, `Pioneer`, `Medic`, `Carrier`, `Standard`), 5 craftable military site blocks (`Command Standard`, `Muster Post`, `Supply Depot`, `Field Camp`, `Field Barricade`), `Field Journal` & `War Horn` items, and positional horns/chimes/cadence sounds with subtitles.
- **War Room V2 & Field Command (`V`):** A 7-surface War Room V2 folio (`Overview`, `Campaign Map` with server-side fog-of-war sightings, `Forces`, `Logistics`, `Council`, `Field`, `Chronicle`) plus the `V` Field Command wheel/list screen, quiet HUD overlay, formations, and 19 tactical order types.
- **Independent councils, 6-stage sieges & reversible fieldworks:** Same-culture towns enroll as independent councils unless federated; wars freeze declared goals (`8` war goals, `10` treaty clauses), reject instant flag-only capture in favor of 6-stage sieges with reversible block-journal fieldworks that never overwrite player edits, default to reversible wounds first, and enforce offline defender & non-combatant protections.
- **Presets, migration & Public API v1:** Four ruleset presets (`PEACEFUL`, `WITNESSED`, `LIVING_WORLD`, `FRONTIER`), idempotent `0.3.x`/`0.4.2` world migration preview/apply, `/kingdoms warfare` player and audited operator commands, `CompanionHealthService`, and `NativeWarfareApi` v1 / `WarfareEvents`.

## New in 0.4.2

- Open lower-bound companion compatibility for newer MCA companion updates (MCA Quests `1.9.2+`, MCA: Crime `0.9.0+`, MCA Conversations `1.8.6+`, MCA Reputation `0.6.5+`) and broadened Runic progression probes.
- Direct **Numismatic Overhaul purse** spending and deposits (with automatic bronze/silver/gold scaling across taxes, bail, markets, strongboxes, and seizures, plus the *Fund strongbox or treasury from purse* task).
- Full modded pack support: `MCACorpses` villager revival, `MCAMobCompatibility` / `FakePlayer` filtering, double chests & `Sophisticated Storage` (`Lootr` & `Locks Reforged` safely skipped), safe placement checks, underground/Nether/End resource scans, and expanded biome/village/workstation datapacks (`Regions Unexplored`, `Traverse`, `Ars Nouveau`, `JNE`, `Deeper and Darker`, `Lio's Outlandish Villages`, `More Villagers`, `VillagersPlus`).
- Reliability & UI fixes across background saving, tax reopen windows, settlement merges, war casualties, politics/dynasty/protection checks, Kingdom Tasks choice prompts, and the Village Ledger.

## New in 0.4.0: Living Realms

- Independent towns and established kingdoms with rulers who decide for themselves, and tell you why.
- A physical economy: farms, groves, quarries and mines worked by villagers, storehouses, market stalls and caravans.
- Published taxes for registered residents and stalls, with appeals, installments, autopay and gradual, lawful collection.
- Vassal charters with tribute and protection, armies of real villagers, uprisings, and covert operations.
- Battles and other major events start only when a player of one side is near, and then see their result through.
- Villagers never die of hunger or thirst from shortages.
- Works with Recruits, Villager Workers, MCA Quests, MCA: Crime, MCA Conversations, Townstead, Custom Trade Currency, and Numismatic Overhaul when they are installed, and without them when they are not.

