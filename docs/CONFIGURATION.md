# Configuration Reference

MCA: Kingdoms creates **nine TOML files** inside the instance's `config/` directory in the full build (`mcakingdoms-0.7.0.jar`) or **eight TOML files** in `mcakingdoms-0.7.0-standalone.jar` (which excludes Living Realms and omits `mcakingdoms-realms-common.toml`): eight (or seven) **common** files (authoritative on the server, and on the integrated server in single-player) plus one **client** file (`mcakingdoms-client.toml`).

> [!TIP]
> **Modpacks & Dedicated Servers:** Put pre-configured common files in your instance's `config/` folder (or `defaultconfigs/` if your pack tools synchronize `config/` defaults). Never copy `mcakingdoms-client-state.json`—that file holds each player's personal bookmarks and history.

## Reload Timing & Units

Forge and NeoForge watch all TOML files and reload saved edits automatically:
- **`live`** — Read each time the setting is checked; edits apply immediately after saving.
- **`start`** — Read once when the server starts; restart required after changing.
- **`reload`** — Read during datapack loading; takes effect on the next `/kingdoms reload`.
- **`start-up pass`** — Applies only during the one-time world start-up reconciliation pass.

**Units:** Durations are in **game ticks** (`20` ticks = `1` second at full TPS; `24,000` ticks = `1` Minecraft day = `20` real minutes). Distances are in **blocks** unless noted as **chunks** (`16` blocks).

Inspect live switches and effective settings anytime via **Server rules** (`K` → Rules / `/kingdoms rules [topic]`), **Server health** (`K` / `/kingdoms health`), or **Features on this server** (players). Operators also receive automatic configuration warnings in `/kingdoms health` when conflicting or high-impact settings are combined (capital transfer vs capital protection, `fieldMode = ALL`, `realmArmies = NATIVE` while native warfare is off, `annexation = OCCUPATION` with offline loss disabled, `maxCompanySize > professionalPoolPerTown`, or an unknown `dynasty.defaultLaw`). Also see [Configuration Presets](presets/README.md) for peaceful and warfare example setups.

---

## `mcakingdoms-common.toml` *(60 keys)*

Connected Homelands (`[territory]`), core settlement recognition, civic identity, founding & survival interregnum recovery, Capitals interop, heraldry, dynasty, settlement development, Waystones timing, conversational governance (`[conversation]`), and villager political feelings (`[immersion]`).

### `[territory]`

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `mode` | `HOMELANDS` | `HOMELANDS`, `BIOME` | `start` | `HOMELANDS`: one continuous regional homeland per kingdom per dimension (default). `BIOME`: legacy per-biome & structure-style classifier. Switching modes never alters saved settlements |
| `spacingBlocks` | `3072` | `512`–`32768` | creation / `/kingdoms territory layout` | Scale between homeland sites when creating a new layout (`1536` compact, `3072` standard, `6144` long expeditions). Does not rewrite an existing saved profile until applied |
| `kingdoms` | `[]` | Valid unique `namespace:path` IDs | creation / `/kingdoms territory layout` | Empty includes every loaded kingdom at layout creation; non-empty selects specific IDs (excluded kingdoms stay valid for explicit assignment) |

### `[settlementDiscovery]`

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `defaultSettlementRadius` | `64` | `16`–`512` | `live` | Horizontal radius for newly detected settlements. Observation and merges never grow wider than `8×` this radius |
| `poiSearchRadius` | `48` | `16`–`256` | `live` | Radius searched for village POIs (beds, bells, workstations) when inspecting a loaded chunk |
| `poiMinimumCount` | `5` | `1`–`64` | `live` | Minimum village POIs needed to recognize a POI cluster as a settlement |
| `chunkScansPerTick` | `2` | `1`–`64` | `live` | Maximum queued loaded chunks examined per server tick (never force-loads chunks) |
| `candidateMergeDistance` | `32` | `0`–`256` | `live` | Spatial fallback only: anchor distance to match an existing settlement when no structure or POI rule decides |
| `villageIdentity` | `STRUCTURE` | `STRUCTURE`, `SPATIAL` | `live` | `STRUCTURE`: everything inside a generated village footprint is one village and fragments merge. `SPATIAL`: distance/overlap matching only, no merging |
| `structureMergeMargin` | `48` | `0`–`128` | `live` | Blocks beyond a generated village's structure box still belonging to that village |
| `autoReconcile` | `true` | `true` / `false` | `live` | Merge split records of one generated village as chunks scan |
| `reconcileOnStartup` | `true` | `true` / `false` | `start` | Run a one-time reconciliation pass at server start (skips future starts once version 1 completes) |
| `reconcileStartupChunkBudget` | `64` | `0`–`4096` | `start-up pass` | Maximum unloaded chunks the start-up pass may read for structure references |
| `reconcileChunkReadsPerTick` | `4` | `1`–`64` | `start-up pass` | Start-up reconciliation chunk reads spent per server tick |
| `villageStructureTags` | `["minecraft:village"]` | Structure tag/ID list (`#` optional) | `live` | Structure tags or IDs treated as generated villages |
| `poiLinkDistance` | `40` | `8`–`128` | `live` | Horizontal distance within which village POIs form one cluster |
| `poiRequireHomeOrMeeting` | `true` | `true` / `false` | `live` | Require at least one bed or bell in a POI cluster |
| `poiSurfaceOnly` | `true` | `true` / `false` | `live` | Ignore POI clusters whose mean height is >24 blocks below the surface |
| `candidateOverlapFraction` | `0.5` | `0.1`–`1.0` | `live` | Spatial fallback only: share of smaller bounds that two settlements must overlap to match |

### `[politics]` *(9 keys)*

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `openFounding` | `true` | `true` / `false` | `live` | Allow a player with a verified civic residence in an ungoverned kingdom to found its government with themselves as leader |
| `politicalNotices` | `true` | `true` / `false` | `live` | Send committed foundings, accessions, vacancies, and death memorials to players who opted in |
| `officeBadges` | `true` | `true` / `false` | `live` | Send public office lines for holders tracked by nearby clients |
| `electorateScope` | `REGISTERED` | `REGISTERED`, `ONLINE` | `live` | Who may vote in resident elections (`REGISTERED`: active registered residents; `ONLINE`: connected residents when voting opens) |
| `electorateActivityDays` | `14` | `1`–`365` | `live` | Real days within which a registered resident must have logged in to count as an eligible voter under `REGISTERED` |
| `offerExpiryTicks` | `72000` | `1200`–`2400000` | `live` | Ticks office offers, drafts, and local assignments wait for an answer (`72000` = 3 game days) |
| `agreementProposalTicks` | `720000` | `24000`–`7200000` | `live` | Ticks a proposed inter-kingdom agreement stays open (`720000` = 30 game days) |
| `interregnumRecovery` | `COUNCIL_THEN_ELECTION` | `COUNCIL_THEN_ELECTION`, `OPERATOR_ONLY` | `live` | How a native-crown kingdom without a lawful successor recovers a leader (`COUNCIL_THEN_ELECTION` survival recovery vs. `OPERATOR_ONLY`) |
| `interregnumGraceTicks` | `72000` | `0`–`2400000` | `live` | Ticks the throne stays empty after mourning before automatic interregnum recovery begins (`72000` = 3 game days) |

### `[civicIdentity]`

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `evidenceInterval` | `200` | `20`–`24000` | `live` | Ticks between positive home-evidence checks for each loaded NPC |
| `playerRegistration` | `true` | `true` / `false` | `live` | Let players register/move their own civic residence from verified bed/presence evidence |
| `residenceMoveCooldown` | `24000` | `0`–`2400000` | `live` | Overworld ticks between player residence moves (`0` disables wait; first registration has no cooldown) |

### `[migration]`, `[capitals]`, and `[heraldry]`

| Section & Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `migration.legacyProgress` | `false` | `true` / `false` | `start` | One-time per world: rewrite `ultima_kingdoms:` advancements & stats to `mcakingdoms:` (backs up as `.ultima-bak`) |
| `capitals.interop` | `PER_KINGDOM` | `PER_KINGDOM`, `ALL_READ_ONLY` | `live` | With MCA Capitals: `PER_KINGDOM` defers crowns only for Capitals-governed kingdoms; `ALL_READ_ONLY` locks all crowns |
| `heraldry.enabled` | `true` | `true` / `false` | `live` | Enable kingdom banner/shield/noticeboard binding, kingdom color changes, and sealing new charters |

### `[dynasty]`

*(Cosmetic legitimacy weights were simplified to `DynastyConfig.Weights.DEFAULT` in `0.5.1`.)*

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `dynasty.enabled` | `true` | `true` / `false` | `live` | Enable adopting succession laws, automatic succession cases, and court titles |
| `dynasty.acceptanceTicks` | `72000` | `1200`–`2400000` | `live` | Ticks a player heir has to accept or decline the crown before review |
| `dynasty.mourningTicks` | `24000` | `0`–`2400000` | `live` | Ticks a kingdom mourns a deceased ruler (`0` disables) |
| `dynasty.claimCooldownTicks` | `24000` | `0`–`2400000` | `live` | Ticks before a player can appeal the same decided claim kind (`0` disables) |
| `dynasty.announcements` | `true` | `true` / `false` | `live` | Notify connected officials when succession laws change or cases open/wait |
| `dynasty.defaultLaw` | `"mcakingdoms:designated_then_lineage"` | Loaded succession law ID | `live` | Succession law assigned to newly founded governments (existing saved governments keep their saved law; unknown IDs fall back to `mcakingdoms:manual_only`) |

### `[development]` & `[waystones]`

| Section & Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `development.mode` | `OFF` | `OFF`, `OBSERVE`, `PROJECTS`, `MANAGED_GROWTH`, `FULL_ECONOMY` | `live` | Progressive settlement development ceiling |
| `development.constructionPaused` | `false` | `true` / `false` | `live` | Pause physical block placement while keeping deliveries/records |
| `development.economyPaused` | `false` | `true` / `false` | `live` | Pause deliveries, abstract production, and abstract trade |
| `development.blocksPerPass` | `4` | `1`–`32` | `live` | Maximum development blocks placed per second server-wide |
| `development.maxProjects` | `64` | `1`–`512` | `live` | Maximum concurrent open public works server-wide |
| `development.projectsPerSettlement` | `4` | `1`–`16` | `live` | Maximum concurrent open public works per settlement |
| `development.tradeCap` | `8` | `0`–`64` | `live` | Max abstract commodity units traded daily between two settlements (`FULL_ECONOMY`; `0` disables) |
| `development.homeProtectionRadius` | `8` | `0`–`32` | `live` | Radius around a player's protected bed never touched by construction |
| `development.dimensions` | `["minecraft:overworld"]` | Dimension IDs | `live` | Dimensions where development construction may occur |
| `waystones.settlementNames` | `true` | `true` / `false` | `live` | Automatically name normal waystones inside recognized settlements |
| `waystones.pendingTicks` | `6000` | `200`–`72000` | `live` | Ticks an unnamed new waystone waits for settlement recognition before keeping Waystones' name |

### `[conversation]` *(0.6.0+)*

Server-authoritative controls for the conversational governance bridge (`KingdomAudienceApi`), pending appointment offers, NPC clerical duties, public concerns, and opt-in civilian NPC agreement evaluation (`live`):

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `access` | `FULL` | `FULL`, `READ_ONLY`, `OFF` | `live` | `FULL`: review and commit governance decisions through MCA: Conversations (`AudienceTaskRunner` + `AudienceAtlas`). `READ_ONLY`: explain live facts without mutating state. `OFF`: disables the audience bridge; Kingdom Hub and commands remain usable |
| `appointmentOffers` | `true` | `true` / `false` | `live` | Allows creating new pending appointment offers/nominations. Existing pending offers remain answerable and withdrawable when `false` |
| `npcClericalDuties` | `true` | `true` / `false` | `live` | Enables bounded clerical maintenance by NPC officials (Registrar, Reeve of Works, Speaker for the Commons, Herald) |
| `publicConcernIntervalTicks` | `2400` | `200`–`72000` | `live` | Ticks between bounded public-concern evaluation passes per settlement |
| `civilianNpcResponses` | `true` | `true` / `false` | `live` | Allows governments whose charter opted into civilian NPC responses to evaluate incoming recognition and eligible nonmilitary accords |
| `stewardReminderTicks` | `12000` | `1200`–`168000` | `live` | Shortest time in ticks between steward reminders on the same subject (`12000` = half a game day) |

### `[immersion]` *(3 keys — `0.7.0`)*

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `villagerFeelings` | `true` | `true` / `false` | `live` | Let villagers' MCA hearts and personality temperaments (`mcakingdoms/temperaments/*.json`) apply a small read-only modifier on petitions, NPC elections, court offers, and dialogue (never affects permissions, taxes, punishments, or inheritance) |
| `feelingsStrength` | `1.0` | `0.0`–`2.0` | `live` | Multiplier on villager feeling strength (`0.0` disables; final modifier is always bounded to `±20`) |
| `mcaHeartsFromGovernance` | `false` | `true` / `false` | `live` | Opt-in: allow good governance (resolved petitions or rescued residents) to raise a villager's MCA hearts by at most `+3` per day (never removes hearts) |

---

## `mcakingdoms-client.toml` *(15 keys — Client Only)*

Editable in `config/mcakingdoms-client.toml` or via the 4-tab **Kingdom Hub → Settings** screen (`Arrival`, `News`, `Help`, `Badges`; `mcakingdoms-client-state.json` separately holds bookmarks/favourites/recents).

| Section & Key | Default | Range / Allowed | Effect |
| --- | --- | --- | --- |
| `entryOverlay.enabled` | `true` | `true` / `false` | Show settlement entry titles |
| `entryOverlay.firstVisitOnly` | `true` | `true` / `false` | Show title only on first visit per settlement |
| `entryOverlay.kingdomBordersOnly` | `false` | `true` / `false` | Show title only when crossing into a different kingdom |
| `entryOverlay.durationTicks` | `80` | `20`–`400` | Entry title display duration in client ticks |
| `entryOverlay.y` | `54` | `0`–`1000` | Vertical screen offset in pixels from top |
| `onboarding.showIntro` | `true` | `true` / `false` | Show intro paragraph at top of Kingdom Hub start view |
| `tasks.openTo` | `START` | `START`, `ALL_TASKS` | Screen opened by the Kingdom Hub key (`K`) |
| `guide.reducedMotion` | `false` | `true` / `false` | Stop cycling multi-item recipe ingredients in Book of Kingdoms |
| `politics.notices` | `OFF` | `OFF`, `CHAT`, `BANNER` | Display server-sent political notices (`OFF`, chat line, or silent banner + chat) |
| `politics.officeBadges` | `true` | `true` / `false` | Show office badge line above nearby public officials |
| `politics.officeBadgeDistance` | `16` | `4`–`48` | Render distance in blocks for office badges |
| `politics.stewardGuidance` | `IN_PERSON` | `IN_PERSON`, `LETTERS_ONLY`, `QUIET` | Local Steward style preference (`IN_PERSON` NPC approach with letter fallback, `LETTERS_ONLY`, or `QUIET` manual Journal only) |
| `fieldHud.quietMode` | `false` | `true` / `false` | Hide the compact Field Command status HUD plaque (`Show field status: Hidden`) while keeping chat/War Room notices |
| `realms.ambientNotices` | `true` | `true` / `false` | Show throttled Living Realms local notices (`Village news`: food shortages, public jobs, alerts) in chat |
| `notices.minimumImportance` | `ROUTINE` | `ROUTINE`, `NOTABLE`, `URGENT` | Minimum importance for optional on-screen political/village news (legal bills, warrants, elections, and pending answers always appear, and Journal keeps all) |

---

## `mcakingdoms-civic-common.toml` *(5 keys)*

Section `[regional_civic_network]` (`live`):

| Key | Default | Range | Effect |
| --- | --- | --- | --- |
| `enabled` | `true` | `true` / `false` | Enable guild chapter services (preserves records when off) |
| `institutionalServices` | `true` | `true` / `false` | Enable paid workshop commissions and agreement civilian effects |
| `introductionRadius` | `4096` | `128`–`32768` | Maximum block radius to find neighboring chapters for introductions |
| `contactRange` | `8` | `2`–`32` | Distance (with line of sight) required to interact with a guild/contract contact |
| `introductionCooldown` | `24000` | `20`–`168000` | Ticks between new chapter introductions per player and guild |

---

## `mcakingdoms-factions-common.toml` *(8 keys)*

Kingdom standing and optional **MCA Reputation** sync (`live`):

| Section & Key | Default | Range / Allowed | Effect |
| --- | --- | --- | --- |
| `reputationSync.mode` | `SHADOW` | `OFF`, `SHADOW`, `MCA_TO_FACTION`, `BIDIRECTIONAL_SEMANTIC` | `SHADOW` logs what would sync without altering standing; live modes require MCA Reputation `0.6.1+` |
| `reputationSync.localDeltaContribution` | `0.5` | `0.0`–`4.0` | Multiplier converting eligible MCA reputation deltas into kingdom standing |
| `reputationSync.propagateDecay` | `false` | `true` / `false` | Propagate MCA reputation decay |
| `reputationSync.propagateAdminChanges` | `false` | `true` / `false` | Propagate operator/command MCA reputation edits |
| `reputationSync.factionOverlayMax` | `50` | `0`–`1000` | Maximum +/- kingdom standing overlay added to local MCA standing |
| `reputationSync.receiptRetentionTicks` | `12096000` | `1`–`2147483647` | Ticks processed reputation receipts are retained for deduplication (`168` hours default) |
| `reputationSync.missingMappingCapacity` | `2048` | `1`–`100000` | Maximum queued reputation events waiting for unmapped settlements |
| `migration.legacyAggregation` | `MEAN` | `MEAN`, `MEDIAN`, `MAX`, `MIN`, `SUM` | How multiple legacy village scores combine when importing standing |

---

## `mcakingdoms-warfare-common.toml` *(14 `[political_warfare]` keys + 33 Native Warfare keys = 47 keys)*

### `[political_warfare]` *(14 keys — `live` unless noted)*

| Key | Default | Range | Effect |
| --- | --- | --- | --- |
| `enabled` | `true` | `true` / `false` | Master switch for warfare, mobilization, civilian contracts, and world context |
| `militaryActions` | `true` | `true` / `false` | Enable campaigns, accords, and military deployments |
| `civilianContracts` | `true` | `true` / `false` | Enable civilian recovery and service contracts |
| `targetProtection` | `true` | `true` / `false` | Enforce target protection across allies, civilians, pets, surrendered units, and safe-conduct visitors |
| `worldContext` | `true` | `true` / `false` | Enable world sites, institution routes, and encounter receipts |
| `protectCapitals` | `true` | `true` / `false` | Refuse campaigns and control changes against kingdom capital seats |
| `requireDefenderOnline` | `true` | `true` / `false` | Bound settlement sieges require a defending leader online unless offline policy overrides |
| `campaignNoticeTicks` | `1200` | `20`–`168000` | Delay ticks between campaign declaration and active phase (requires reload/restart validation; precedes active window without consuming it) |
| `campaignDurationTicks` | `168000` | `1200`–`2400000` | Active window for campaigns and proposed accords (`2h 20m` default) |
| `mobilizationTicks` | `6000` | `100`–`24000` | Duration of temporary recruit deployments before restoring orders (`5` min default) |
| `unitsPerCommander` | `16` | `1`–`64` | Maximum simultaneously deployed legacy recruits per player |
| `reconcileInterval` | `100` | `20`–`1200` | Ticks between bounded state reconciliation batches |
| `claimsPerBatch` | `8` | `1`–`32` | Control records and campaigns checked per reconciliation batch |
| `recordRetentionDays` | `30` | `1`–`365` | Game days finished Recruits campaigns, accords, and unreferenced receipts remain in detail before archiving |

### `[warfare_presets]`, `[native_warfare]`, `[warfare_companies]`, `[warfare_timing]`, `[warfare_outcomes]`, and `[warfare_policy]`

> [!NOTE]
> The `[warfare_presets]`, `[native_warfare]`, `[warfare_companies]`, `[warfare_timing]`, `[warfare_outcomes]`, `[warfare_policy]`, and `[warfare_limits]` sections apply on **both** **Forge `1.20.1`** and **NeoForge `1.21.1`**.

Precedence: **Server prohibitions & legal vetoes** win first, then **explicit world choices**, then **preset defaults**, then **datapack tuning**. Existing restrictive choices survive upgrade; disabling Living Realms `[startup].enabled` never disables native warfare.

| Section & Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `warfare_presets.preset` | `LIVING_WORLD` | `PEACEFUL`, `WITNESSED`, `LIVING_WORLD`, `FRONTIER` | `live` | Default ruleset preset (`WITNESSED` for upgraded active worlds without stricter choices) |
| `native_warfare.enabled` | `true` | `true` / `false` | `live` | Enable standalone native warfare independently of Living Realms |
| `native_warfare.autonomousNpcWars` | `true` | `true` / `false` | `live` | Allow bounded utility-planned NPC campaigns under non-peaceful presets |
| `native_warfare.useCivicBridgeIfAvailable` | `true` | `true` / `false` | `live` | Reuse Living Realms sovereignty/residents/supplies when active |
| `native_warfare.foundingProtectionDays` | `3` | `0`–`30` | `live` | Simulation days (`24000` ticks/day) newly enrolled towns are shielded from offensive wars & annexation |
| `native_warfare.allowTemporaryFieldworks` | `true` | `true` / `false` | `live` | Allow journaled reversible siege fieldworks restored on termination |
| `native_warfare.realmArmies` | `AUTO` | `AUTO`, `NATIVE`, `REALMS` | `live` | Executor for wars started by Living Realms (`AUTO`: Native Warfare on fresh worlds, Realms on older upgraded worlds; `NATIVE`: force Native Warfare; `REALMS`: keep legacy realm armies) |
| `warfare_companies.companiesPerTown` | `2` | `0`–`8` | `live` | Maximum companies one settlement can maintain |
| `warfare_companies.maxCompanySize` | `16` | `4`–`64` | `live` | Maximum soldiers in a newly raised company (existing larger companies remain intact) |
| `warfare_companies.raiseCostPerSoldier` | `2` | `0`–`100` | `live` | Cost in service credits (or realm money when Living Realms funds it) to equip each new soldier |
| `warfare_companies.nutritionPerSoldierDay` | `6` | `0`–`20` | `live` | Food consumed per soldier per day on campaign (home duty uses half; `0` disables soldier hunger) |
| `warfare_companies.raiseCooldownDays` | `3` | `0`–`30` | `live` | Game days before the same settlement can raise another company (waived after disbanding without fighting) |
| `warfare_timing.demandWindowTicks` | `24000` | `1200`–`168000` | `live` | Ticks to answer a diplomatic demand before it may escalate to war (`FRONTIER` uses half) |
| `warfare_timing.noticeTicks` | `12000` | `1200`–`168000` | `live` | Warning ticks between declaring a Native Warfare war and the first attack |
| `warfare_timing.warDurationDays` | `7` | `1`–`60` | `live` | Maximum active period of a Native Warfare war in game days |
| `warfare_timing.ceasefireTicks` | `12000` | `1200`–`168000` | `live` | Ticks for both sides to ratify peace terms after fighting stops before default terms apply |
| `warfare_timing.truceDays` | `3` | `1`–`60` | `live` | Peace truce period in game days after a war concludes |
| `warfare_timing.warCooldownDays` | `10` | `0`–`200` | `live` | Minimum game days before the same NPC power can initiate another war (adjusted by preset) |
| `warfare_outcomes.occupationDays` | `5` | `1`–`60` | `live` | Maximum game days a captured settlement stays occupied (shared by Native Warfare and Living Realms) |
| `warfare_outcomes.annexation` | `TREATY` | `NEVER`, `TREATY`, `OCCUPATION` | `live` | How territory may change hands (`NEVER`, signed `TREATY`, or completed `OCCUPATION`; capital and offline protections always win) |
| `warfare_policy.allowPvpWarfare` | `false` | `true` / `false` | `live` | Affirmative opt-in for voluntary enlisted PvP warfare (requires server PvP enabled) |
| `warfare_policy.allowCapitalTransfer` | `false` | `true` / `false` | `live` | Affirmative opt-in allowing capital transfer when `protectCapitals = false` |
| `warfare_policy.allowOfflineTerritorialLoss` | `false` | `true` / `false` | `live` | Affirmative opt-in allowing offline territorial loss after grace expiry |
| `warfare_policy.allowPropertyDamage` | `false` | `true` / `false` | `live` | Affirmative opt-in allowing reversible structural siege effects |
| `warfare_policy.allowCivilianCapture` | `false` | `true` / `false` | `live` | Affirmative opt-in for identity-preserving non-combatant capture/detention |
| `warfare_policy.casualtyMode` | `REVERSIBLE_WOUNDS_FIRST` | `REVERSIBLE_WOUNDS_FIRST`, `BALANCED`, `LETHAL` | `live` | Soldier casualty handling (`REVERSIBLE_WOUNDS_FIRST` favors retreat and convalescence) |

### `[warfare_limits]` *(7 keys)*

| Key | Default | Range | Applies | Effect |
| --- | --- | --- | --- | --- |
| `enrollmentBatchSize` | `8` | `1`–`64` | `live` | Maximum settlements inspected per bounded enrollment batch |
| `aiCadenceTicks` | `200` | `20`–`24000` | `live` | Simulation ticks between utility-planner decisions per active polity |
| `maxBattleEntitiesPerSide` | `24` | `4`–`64` | `live` | Maximum materialized soldiers per side in one tactical battle (surplus waits in reserve) |
| `professionalPoolPerTown` | `24` | `0`–`128` | `live` | Cap on native standing-garrison professionals per settled town |
| `civilianFloorReserve` | `4` | `0`–`64` | `live` | Minimum adult residents retained for civilian life when levying or recruiting |
| `maxPacketRatePerSec` | `10` | `1`–`60` | `live` | Maximum War Room / Field Command packets processed per player per second |
| `maxConcurrentNpcWars` | `3` | `0`–`32` | `live` | Maximum NPC-initiated Native Warfare wars running simultaneously (`0` stops new NPC-started wars) |

---

## `mcakingdoms-evolution-common.toml` *(5 keys)*

Root-level keys (no section; `live`). Worlds still require explicit operator opt-in via `/kingdoms evolution configure`.

| Key | Default | Range | Effect |
| --- | --- | --- | --- |
| `interval` | `1200` | `200`–`24000` | Ticks between active-region evaluations |
| `regionBudget` | `4` | `1`–`16` | Maximum online players/regions sampled per evaluation |
| `concurrentScenarios` | `8` | `1`–`64` | Maximum concurrent open opportunities and world events per world |
| `digestInterval` | `24000` | `1200`–`240000` | Ticks between opportunity digest notices for subscribers |
| `autoEligibleRegions` | `true` | `true` / `false` | Automatically treat governed kingdoms' settlements as eligible once the world opts in |

---

## `mcakingdoms-integrations-common.toml` *(62 keys)*

### `[kingdomGating]` *(2 keys)*

| Key | Default | Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `enabled` | `true` | `true` / `false` | `live` | Enable `mcakingdoms:kingdom` quest conditions and `kingdom_gate` conversation topics |
| `unknownKingdomPolicy` | `DENY` | `DENY`, `ALLOW` | `reload` | Fallback answer when kingdom cannot be determined and predicate omits `when_unknown` |

### `[livingVillages]` *(24 keys — `live` unless noted)*

Active only with **Recruits `1.15.2`** and the audited **Recruits: Living Villages `1.1.0`** jar:

| Key | Default | Range / Allowed | Effect |
| --- | --- | --- | --- |
| `enabled` | `true` | `true` / `false` | Enable Living Villages integration |
| `autoBindNativeVillages` | `true` | `true` / `false` | Automatically bind unambiguous Living Villages settlements |
| `autoCreateRealmRecords` | `true` | `true` / `false` | Maintain realm records for all Living Villages factions |
| `preserveExistingNames` | `true` | `true` / `false` | Keep existing settlement names when binding Living Villages villages |
| `adoptOrdinaryVillagesAutomatically` | `false` | `true` / `false` | Automatically place eligible generated villages under Living Villages management |
| `allowAiVsAiWars` | `true` | `true` / `false` | Allow verified AI realms to fight each other |
| `playerTargetPolicy` | `PROVIDER_AND_KINGDOMS` | `PROVIDER_AND_KINGDOMS`, `PROVIDER_ONLY` | Include Kingdoms' offline-defender check for player-led targets |
| `aiRealmCapitalPolicy` | `ALLOW_UNLESS_PROTECTED` | `ALLOW_UNLESS_PROTECTED`, `PROTECT_ALL` | Whether ordinary AI realm capitals can be attacked |
| `respectExistingCapitalProtection` | `true` | `true` / `false` | Honor `political_warfare.protectCapitals` for kingdom capitals |
| `aiTreatyDecisions` | `true` | `true` / `false` | Let AI realms accept/refuse treaties automatically by recorded policy |
| `nativeRelationArbitration` | `true` | `true` / `false` | Prevent Living Villages periodic relations from overturning active treaties |
| `minimumTruceTicks` | `24000` | `0`–`2400000` | Mandatory truce after peace or ceasefire |
| `persistentResidents` | `true` | `true` / `false` | Keep integrated village residents persistent (prevents discard/respawn) |
| `mcaResidents` | `true` | `true` / `false` | Spawn new integrated residents via MCA Reborn's villager factory |
| `automaticRecruitmentOfProtectedResidents` | `false` | `true` / `false` | Allow automatic conversion of married/family/titled/named residents |
| `constructionInAdoptedVillages` | `false` | `true` / `false` | Allow Living Villages construction/terraforming inside manually adopted villages |
| `protectExternalBuildings` | `true` | `true` / `false` | Prevent Living Villages from building over other settlements, protected homes, or block entities |
| `companionContext` | `true` | `true` / `false` | Supply realm/war context to companions and grant standing for supply deliveries |
| `deduplicateNotifications` | `true` | `true` / `false` | Suppress Kingdoms duplicates of wars/battles Living Villages announces itself |
| `changedRecordsPerBatch` | `8` | `1`–`64` | Changed Living Villages records reconciled per batch |
| `batchIntervalTicks` | `20` | `1`–`1200` | Ticks between reconciliation batches |
| `reconciliationIntervalTicks` | `200` | `20`–`24000` | Ticks between full binding/treaty/adoption checks |
| `matchDistance` | `48` | `0`–`256` | Anchor distance (blocks) to match an existing Overworld settlement |
| `allowUnprotectedResidents` | `false` | `true` / `false` *(start)* | Allow starting a world with integrated residents even when protection hooks are inactive |

### `[compat]` & Subsections *(32 keys — `live`)*

| Key | Default | Range / Allowed | Effect |
| --- | --- | --- | --- |
| `enableWaystonesCompat` | `true` | `true` / `false` | Master switch for Waystones integration |
| `enableMillenaireCompat` | `true` | `true` / `false` | Master switch for Millénaire settlement resolution |
| `enableMinecoloniesCompat` | `true` | `true` / `false` | Master switch for MineColonies settlement resolution |
| `enableValarianCompat` | `true` | `true` / `false` | *(0.7.0)* Read-only Valarian Conquest (`4.2.2`) faction structure presentation (`mcakingdoms_compat/valarian_factions/*.json`); never mutates entities, AI, claims, or cultural kingdoms |
| `enableWarringNationsCompat` | `true` | `true` / `false` | *(0.7.0, NeoForge 1.21.1 only)* Read-only Warring Nations (`4.0.0`) public API political/claim context overlay (`ExternalPoliticalApi`); no-op on Forge `1.20.1`, never mutates nations, FTB claims, or native crowns |
| `enableMapMarkers` | `true` | `true` / `false` | Enable Moonlight, JourneyMap, and Surveyor/Antique Atlas markers |
| `enableQuestTriggers` | `true` | `true` / `false` | Enable `mcakingdoms:kingdoms_event` advancement criterion |
| `enableModdedVillageTag` | `true` | `true` / `false` | Include `#mcakingdoms:settlement_structures` in village discovery |
| `waystones.nameTemplate` | `"{settlement}"` | String containing `{settlement}` (<=96 chars) | Template supporting `{settlement}`, `{kingdom}`, `{biome}` |
| `waystones.duplicateStyle` | `NUMBER` | `NUMBER`, `CARDINAL` | Number duplicates `(2)` or try cardinal direction first (`Oakfield North`) |
| `waystones.bufferBlocks` | `0` | `0`–`64` | Extra blocks outside settlement bounds still matched for Waystones |
| `waystones.backfillOnRecognition` | `true` | `true` / `false` | Rename observed random-named generated stones once a settlement is recognized |
| `waystones.syncWaystoneNameOnSettlementRename` | `true` | `true` / `false` | Update integration-named stones when a settlement renames/merges (never touches player names) |
| `waystones.externalSettlementNames` | `true` | `true` / `false` | Name waystones in Millénaire villages and MineColonies colonies |
| `waystones.discoverSettlementOnUse` | `true` | `true` / `false` | Record settlement discovery when activating or travelling to a waystone |
| `waystones.ledgerWaystones` | `true` | `true` / `false` | Show up to 8 activated waystones on a settlement's Ledger page |
| `waystones.travelRule` | `OFF` | `OFF`, `WARN`, `SURCHARGE`, `BLOCK` | Waystone travel policy into occupied/contested settlements (waived for creative/ops/safe conduct/hospitality) |
| `waystones.surchargeLevels` | `3` | `0`–`30` | Extra XP levels charged when `travelRule = SURCHARGE` |
| `millenaire.suppressNativeRecognition` | `true` | `true` / `false` | Suppress automatic MCA: Kingdoms settlements inside Millénaire villages |
| `millenaire.arrivalBanner` | `ALWAYS` | `ALWAYS`, `FIRST_VISIT`, `NEVER` | Arrival banner frequency in Millénaire villages |
| `millenaire.biomeFallback` | `true` | `true` / `false` | Use biome kingdom rules for unmapped Millénaire cultures |
| `millenaire.reputationBridge` | `false` | `true` / `false` | Mirror subsequent Millénaire culture reputation gains/losses to kingdom standing |
| `millenaire.reputationScale` | `0.05` | `0.0`–`1.0` | Kingdom standing per Millénaire reputation point |
| `millenaire.reputationCap` | `100` | `0`–`1000` | Max +/- standing per player/kingdom/culture via bridge |
| `millenaire.mirrorStanding` | `false` | `true` / `false` | Mirror kingdom standing changes back to mapped Millénaire cultures |
| `millenaire.mirrorScale` | `2.0` | `0.0`–`64.0` | Millénaire reputation per mirrored standing point |
| `millenaire.mirrorCap` | `1024` | `0`–`4096` | Max +/- Millénaire reputation mirrored per player/culture |
| `minecolonies.suppressNativeRecognition` | `true` | `true` / `false` | Suppress automatic MCA: Kingdoms settlements inside MineColonies claims |
| `minecolonies.arrivalBanner` | `ALWAYS` | `ALWAYS`, `FIRST_VISIT`, `NEVER` | Arrival banner frequency in MineColonies colonies |
| `minecolonies.affiliateByOwnerResidence` | `true` | `true` / `false` | Affiliate unpledged colonies with their owner's civic residence kingdom |
| `minecolonies.allowDeclaredAffiliation` | `true` | `true` / `false` | Allow **Pledge a colony** task |
| `valarian.suppressNativeRecognition` | `true` | `true` / `false` | *(0.7.0)* Suppress automatic MCA: Kingdoms settlements inside Valarian Conquest strongholds, castles, outposts, and villages |

### `[mcaBlueprint]` *(4 keys — `live`)*

| Key | Default | Range / Allowed | Effect |
| --- | --- | --- | --- |
| `enabled` | `true` | `true` / `false` | Enable scoped Kingdoms office/regency recognition on linked MCA Blueprint screens and server rule checks |
| `strictLocalOwnership` | `false` | `true` / `false` | Require explicit local settlement ownership before syncing Blueprint rank recognition |
| `allowNativeMayor` | `true` | `true` / `false` | Allow native MCA mayors to retain Blueprint authority alongside synced Kingdoms offices |
| `officeRanks` | `["mcakingdoms:leader=MONARCH", "mcakingdoms:chancellor=NOBLE", "mcakingdoms:local_steward=NOBLE"]` | list of `officeId=MCA_RANK` | Maps Kingdoms offices to temporary scoped MCA Blueprint rank equivalents |

---

## `mcakingdoms-townstead-common.toml` *(21 keys)*

Section `[townstead]`:

| Key | Default | Range / Allowed | Applies | Effect |
| --- | --- | --- | --- | --- |
| `enabled` | `true` | `true` / `false` | `start` | Master switch for Townstead integration |
| `allowInternalFallback` | `true` | `true` / `false` | `start` | Allow reflection fallback on Townstead `0.7.x` for spirit/reactions |
| `buildingReconcileIntervalTicks` | `200` | `20`–`24000` | `live` | Ticks between building fingerprint checks for active settlements |
| `maxActiveSettlements` | `32` | `1`–`256` | `live` | Maximum nearby settlements rechecked per interval |
| `enablePoliticalReactions` | `true` | `true` / `false` | `live` | Trigger nearby villager reactions on standing changes |
| `enableBlueprintCivicHeader` | `true` | `true` / `false` | `live` | Draw settlement civic header above Townstead's Blueprint GUI |
| `blueprintRequestRange` | `192` | `32`–`1024` | `live` | Maximum block distance from anchor for Blueprint civic headers |
| `usePublicApi` | `true` | `true` / `false` | `start` | Prefer Townstead `0.8.0+` public `api.v1` |
| `enableVillageLife` | `true` | `true` / `false` | `live` | Enable Village life, Village work, and Village news pages |
| `villageLifeRefreshTicks` | `600` | `20`–`72000` | `live` | Cache duration for shared village-life summaries |
| `welfareMinimumCoverage` | `0.5` | `0.0`–`1.0` | `live` | Minimum resident coverage fraction before describing welfare |
| `welfareMaximumSampleAgeDays` | `3` | `0`–`365` | `live` | Max age (Minecraft days) for cached readings when unloaded |
| `welfareSuggestions` | `true` | `true` / `false` | `live` | Show optional civic-aid suggestions on Village life page |
| `careerRequirements` | `true` | `true` / `false` | `live` | Enforce Townstead profession/skill requirements from datapacks |
| `politicalOwnership` | `true` | `true` / `false` | `live` | Track & resolve local government authority conflicts with Townstead |
| `chronicleProjection` | `true` | `true` / `false` | `live` | Post committed institutions, agreements, and public works to Chronicles |
| `heraldryFallback` | `false` | `true` / `false` | `live` | Paint plain guard shields with mapped kingdom livery when no Townstead arms apply |
| `eventQueueCapacity` | `512` | `16`–`8192` | `live` | Max queued Townstead change events |
| `eventBudgetPerTick` | `8` | `1`–`256` | `live` | Townstead events processed per tick |
| `stockRefreshTicks` | `1200` | `100`–`72000` | `live` | Cache ticks for advisory storage counts |
| `advisoryStock` | `["minecraft:bread", "minecraft:wheat", "#minecraft:logs"]` | Up to 8 item/tag IDs | `live` | Advisory goods shown on the Village work page |

---

## `mcakingdoms-realms-common.toml` *(64 keys — Full edition only)*

Settings for **Living Realms (omitted in `mcakingdoms-0.7.0-standalone.jar`)**. Turning a system off stops new dependent work while keeping payments, appeals, release, refunds, and cancellations functional.

| Section & Key | Default | Range / Allowed | Effect |
| --- | --- | --- | --- |
| `startup.enabled` | `true` | `true` / `false` | Run the Living Realms simulation |
| `startup.politicalStart` | `INDEPENDENT` | `INDEPENDENT`, `LEGACY_KINGDOMS` | Enrollment for ungoverned settlements (`INDEPENDENT` = per-settlement realm; `LEGACY_KINGDOMS` = per-culture) |
| `startup.enrollmentBatch` | `4` | `1`–`64` | Settlements enrolled per scheduler pass |
| `economy.currencyProvider` | `AUTO` | `AUTO`, `EMERALDS`, `CUSTOM_TRADE_CURRENCY`, `NUMISMATIC_OVERHAUL`, `CONFIGURED` | Currency ladder selection for new realms |
| `economy.configuredDenominations` | `[]` | `"item_id=value"` strings | Custom denomination items in minor units when `CONFIGURED` |
| `economy.configuredCurrencyId` | `"mcakingdoms:configured"` | String | Stable currency ID (change if denominations change value) |
| `economy.newWorldTreasurySeed` | `16` | `0`–`10000` | One-time starting treasury for new realms in new worlds |
| `economy.storeSlots` | `54` | `9`–`270` | Slots per storehouse |
| `economy.npcFoodPurchases` | `ASK` | `ASK`, `NEVER`, `ALLOW` | Whether hungry NPC realms may buy food from player-led settlements (`ASK`: propose 2-day offer; `NEVER`: never buy from player sellers; `ALLOW`: automatic sale retaining `essentialReserveDays + 4` days reserve) |
| `production.enabled` | `true` | `true` / `false` | Run physical settlement production chains |
| `production.cyclesPerPass` | `12` | `1`–`256` | Production cycles executed per pass server-wide |
| `production.surveyRadius` | `48` | `16`–`128` | Max radius from anchor for resource site surveys (loaded chunks only) |
| `production.quarryMode` | `NATURAL` | `NATURAL`, `DESIGNATED`, `OFF` | Where villagers may dig stone/ore (`NATURAL`: natural outcrops away from builds; `DESIGNATED`: marked worksites only; `OFF`) |
| `production.fieldMode` | `VILLAGE` | `VILLAGE`, `DESIGNATED`, `ALL`, `OFF` | Which crops villagers may harvest (`VILLAGE`: village/realm/MCA/Townstead fields; `DESIGNATED`: marked worksites only; `ALL`: includes player fields; `OFF`) |
| `production.buildClearance` | `6` | `0`–`16` | Minimum clearance in blocks kept between gathering work and `#mcakingdoms:constructed` builds/structures (`0` disables clearance check) |
| `production.trackPlacedBlocks` | `true` | `true` / `false` | Track player-placed stone, ore, logs, and crops per dimension near settlements so villagers leave them untouched |
| `population.needs` | `true` | `true` / `false` | Simulate food/water needs when Townstead is absent |
| `population.deprivationProtection` | `true` | `true` / `false` | Cancel starvation/thirst damage for managed people, soldiers, and captives |
| `population.immigrantsPerTenDays` | `2` | `0`–`16` | Max generated newcomers per 10 days (requires free beds and food) |
| `population.essentialReserveDays` | `2` | `0`–`30` | Days of food kept in reserve by ruler plans |
| `population.civilianFloorPercent` | `60` | `20`–`95` | Minimum % of adults kept in civilian work when mustering |
| `population.grievanceDecayPerDay` | `2` | `0`–`20` | Daily decay of old grievances once their cause has stopped (`0` disables automatic decay) |
| `fiscal.enabled` | `true` | `true` / `false` | Enable new tax assessments and collection |
| `fiscal.productionLevyBp` | `1000` | `0`–`9000` | Default NPC production levy in basis points (`1000` = `10%`) |
| `fiscal.tradeTaxBp` | `500` | `0`–`9000` | Default NPC trade tax in basis points (`5%`) |
| `fiscal.businessTaxBp` | `500` | `0`–`9000` | Default registered Market Stall sales tax (`5%`) |
| `fiscal.residenceDue` | `1` | `0`–`100000` | Default registered-resident dues per period (minor units) |
| `fiscal.businessLicense` | `0` | `0`–`100000` | Default fixed business license fee per period |
| `fiscal.personalPeriodDays` | `24` | `1`–`365` | Simulation days per tax period |
| `fiscal.graceIntervals` | `2` | `1`–`12` | Grace periods after a bill's due date |
| `fiscal.fineBp` | `500` | `0`–`2500` | Non-compounding fine per missed interval (`5%` default) |
| `fiscal.fineCeilingBp` | `2500` | `0`–`10000` | Max total fine share of principal (`25%` default) |
| `fiscal.migrationGraceDays` | `24` | `1`–`365` | Upgraded worlds: days between migration notice and first billing period |
| `law.seizure` | `true` | `true` / `false` | Allow asset seizure warrants against taxable stores |
| `law.arrest` | `true` | `true` / `false` | Allow arrest warrants for persistent tax default |
| `law.outlawry` | `true` | `true` / `false` | Allow local outlaw decisions after persistent default |
| `law.forcefulArrest` | `false` | `true` / `false` | Guards attack resisting outlaws (`false`: escalates case instead) |
| `law.detentionMaxDays` | `3` | `1`–`60` | Max days detained for debt before review releases |
| `law.crimeEnforcement` | `true` | `true` / `false` | Let MCA: Crime `0.8.2+` guards execute realm tax warrants |
| `law.questContracts` | `true` | `true` / `false` | Place item-delivery realm jobs into MCA Quests `1.9.1+` journal |
| `law.arrestRange` | `16` | `4`–`64` | Blocks within which a guard challenges a wanted player to surrender |
| `law.custodyHistoryDays` | `30` | `1`–`365` | Days finished detention records are kept before pruning (open cases and stored belongings are never removed) |
| `law.playerRansom` | `true` | `true` / `false` | Allow players to pay ransom to free eligible captives (existing payments still finish when `false`) |
| `law.covertConsequences` | `true` | `true` / `false` | Apply warrants, lost standing, and diplomatic consequences to exposed covert agents |
| `diplomacy.vassalDepth` | `3` | `1`–`6` | Maximum acyclic liege-vassal chain depth |
| `diplomacy.tributeArrearsLimit` | `3` | `1`–`12` | Missed tribute periods (excluding verified food hardship) before the overlord may demand settlement |
| `warfare.armies` | `true` | `true` / `false` | Enable realm armies of equipped adult residents |
| `warfare.civilianCapture` | `false` | `true` / `false` | Allow admitted battles to capture civilians (identity kept) |
| `warfare.propertyDamage` | `false` | `true` / `false` | Allow admitted battles to damage eligible buildings (journaled) |
| `warfare.battleMinutes` | `10` | `2`–`60` | Max minutes an admitted battle runs before stalemate/withdrawal |
| `warfare.maxSoldiers` | `12` | `1`–`64` | Max soldiers fielded by one realm army |
| `missions.enabled` | `true` | `true` / `false` | Enable covert operations |
| `events.admissionRadius` | `192` | `32`–`512` | Blocks within which an affiliated player admits a major event |
| `events.ticketMinutes` | `12` | `1`–`60` | Max minutes an admitted event keeps its area chunk-ticketed after player exit |
| `rulers.planner` | `true` | `true` / `false` | Allow autonomous NPC ruler governance |
| `rulers.uprisings` | `true` | `true` / `false` | Allow badly treated settlements to rise up (turning off ends open uprisings without a winner) |
| `rulers.thinkInterval` | `6000` | `1200`–`48000` | Simulation ticks between decisions per NPC ruler |
| `rulers.targetPlayers` | `PROVOKED` | `NEVER`, `PROVOKED`, `ALWAYS` | When NPC rulers may start wars against player-led realms (`PROVOKED`: recorded attack, breach, or unpaid demand in last 30 days) |
| `rulers.warCooldownDays` | `20` | `1`–`200` | Minimum game days between wars started by the same NPC ruler (realm armies) |
| `budgets.schedulerInterval` | `20` | `5`–`200` | Ticks between Living Realms scheduler passes |
| `budgets.settlementsPerPass` | `4` | `1`–`64` | Round-robin settlements processed per pass |
| `budgets.fiscalPerPass` | `16` | `1`–`256` | Taxpayers and cases processed per pass |
| `presentation.ambientNotices` | `true` | `true` / `false` | Show throttled ambient notices of nearby public events |
| `presentation.noticeSeconds` | `30` | `5`–`600` | Minimum seconds between ambient notices per player |

**Currency Provider Notes (`economy.currencyProvider`):**
- Existing realms keep their founded/enrolled currency ID in `mcakingdoms_realms.dat`. Changing `economy.currencyProvider` applies only to **newly created/enrolled realms** so earlier treasuries and debts are never silently revalued.
- Setting `NUMISMATIC_OVERHAUL` binds **Numismatic Overhaul Reforged Again** (`2.0.2` on Forge `1.20.1`; `2.0.0`/`2.0.1` on NeoForge `1.21.1`) and **Numismatic Overhaul: Neoforged** (`4.0.0` on NeoForge `1.21.1`) under `numismaticoverhaul:coins` (`1:100:10000`), while **Deposit from Numismatic purse** (`economy.fund_purse`) works with an empty inventory and leaves any bronze remainder below 1 minor unit (such as under a `100`-bronze silver ladder) untouched in the player's purse.
