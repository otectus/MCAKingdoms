# Changelog

## 0.7.1 — 2026-12-28 (Forge 1.20.1 & NeoForge 1.21.1)

- **Optional Cooperative Presentation Hooks for MCA: Unified (`KingdomsPresentationHooks`, `PinnedTask`, `InteractionClient`, `PoliticalPresentation`, `ClientPresentationState`):**
  - Added client-only cooperative bridge (`dev.otectus.mcakingdoms.client.KingdomsPresentationHooks`) supporting optional pinned-task HUD yield, Kingdom Hub keybind yield (`K`), political notice forwarding, current settlement/kingdom readouts, and cached authorized Village Ledger page access across both Full (Living Realms) and Standalone editions with zero dependency on MCA: Unified.
  - Preserved all urgent tactical and strategic controls (`FieldCommandWheelScreen` `V`, `WarRoomV2Screen`, `HomelandsMapScreen`, `VillageLedgerScreen`, `GuildScreen`, `KingdomGuideScreen`) and full standalone behavior when MCA: Unified is absent.

## 0.7.0 — 2026-12-25 (Forge 1.20.1 & NeoForge 1.21.1)

- **Optional Read-Only Warring Nations Bridge (`compat/warringnations/WarringNationsBridge`, `api/external/ExternalPoliticalApi`, `ExternalPoliticalContext`, NeoForge `1.21.1` active / Forge `1.20.1` clean unavailable stub):**
  - Added Standalone-safe public read-only API (`dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi` and `ExternalPoliticalContext`, shipped in `mcakingdoms-api.jar` with zero companion dependencies) modeling nations, active wars, public relations, and settlement territory overlaps (`UNCLAIMED`, `SINGLE_FULL`, `SINGLE_PARTIAL`, `CONTESTED`, `UNAVAILABLE`).
  - Added reflection-only NeoForge `1.21.1` bridge strictly against Warring Nations `4.0.0`'s documented public Java API (`dev.tacyeet.warringnations.api.WnApi`, `WarringNationsAPI`, `NationView`, `ClaimView`, `ActiveWarView`, `WnEvents`) with zero hard dependency, zero bundled jars, event-driven cache invalidation (`WnEvents`), a bounded 200-tick polling fallback, per-server cache isolation, and config switch `compat.enableWarringNationsCompat` (`true` default).
  - Surfaces read-only territory-overlap association evidence in `/kingdoms external status|nations|overlap`, `/kingdoms integrations` (`ProviderMatrix`), `/kingdoms health`, `/kingdoms village here`, `/kingdoms admin inspect settlement`, and Kingdom Hub homeland context JSON without annexing settlements, modifying cultural homelands or resident identity, duplicating wars/claims/taxes, or writing to Warring Nations / FTB Teams & Chunks. Forge `1.20.1` cleanly reports `UNAVAILABLE_LOADER`.
- **Optional Read-Only Valarian Conquest Adapter (`compat/valarian/ValarianProvider`, `ValarianFactions`, bundled `mcakingdoms_compat/valarian_factions/default.json` on Forge `1.20.1` & NeoForge `1.21.1`):**
  - Added a zero-reflection, zero-mixin `ExternalSettlementProvider` activated only when `valarian_conquest` (`4.2.2`) is loaded and `compat.enableValarianCompat = true`. Reads already-loaded chunk structure starts only (zero chunk loading) and maps all `21` Valarian Conquest worldgen castles, outposts, camps, and ruins via datapack-overridable `data/<ns>/mcakingdoms_compat/valarian_factions/*.json` (faction label, site kind, relation hint, and optional explicit cultural kingdom—never assigning cultural kingdoms by proximity and never modifying Valarian entities, AI, or faction mechanics).
- **Hot-Path Performance & Lifecycle Hardening (`IntelSnapshot`, `UtilityPlanner`, `CapitalsBridge`, `GovernmentService`):**
  - Added O(sightings) `IntelSnapshot.hasActiveThreatSighting(...)` for `UtilityPlanner.evaluateCouncilCycle(...)`, eliminating redundant full `ViewerMapSnapshot` map projections on every council planner step (`200`-settlement benchmark p95 well under `2.0 ms`).
  - Recorded `vacancySince` atomically inside `GovernmentService.confirmedDeath(...)`, preventing a spurious second `InterregnumService` transaction/revision bump on the next 200-tick boundary.

## 0.6.3 — 2026-12-25 (Forge 1.20.1 & NeoForge 1.21.1)

- **MCA Capitals Typed Snapshots, Fail-Closed Safeguards & Unified Authority (`CapitalsBridge`, `CapitalsInterop`, `CapitalsReport`, `CapitalsSavedData` v2, `McaCompat`, `AuthorityResolver`, `GovernmentService`, `GovernmentActionPolicy`, `RealmService`, `ConstructionService`, `RealmTasks`, `HubOverview`, `InteractionNetwork`, `PoliticalNetwork`, `WarDirector`, `WarfareCommandService`, `AudienceContext`/`AudienceAtlas`/`AudienceEngine`):**
  - Reproduced and resolved the MCA Capitals Royal Charter integration issue on both Forge `1.20.1` (Capitals `1.3.7` + MCA `7.7.1-beta.6`) and NeoForge `1.21.1` (Capitals `1.3.5` + MCA `7.7.36-beta.3`) where claiming a village as a player sovereign left Living Realms refusing `realm.build` (barracks/armoury) with `realm.mcakingdoms.refusal.power`.
  - Replaced bare list reads with typed `CapitalsBridge.Snapshot` (`OK`, `EMPTY`, `TRUNCATED`, `FAILED`, `UNSUPPORTED`, `ABSENT`), deterministic UUID sorting before the `256`-record bound, server-isolated player-knowledge caching (eliminating hot-path disk I/O), rate-limited diagnostics, unreadable MCA village saved-data guards, and fail-closed locking so failed/truncated/unverified reads or `QUARANTINED` rival capitals never reactivate native crowns or permit premature binding release.
  - Added per-cause `RealmService.diagnosePower(...)` (`CAPITALS_UNREADABLE`, `CAPITALS_QUARANTINED`, `CAPITALS_OTHER_SOVEREIGN`), live authority fingerprints + `ActionRegistry.requirements`/`effects` + `operationId` idempotency on `realm.build`, fixed cultural-kingdom spillover so a Capitals crown over one independent village never grants authority over unrelated independent villages sharing that culture, fixed unloaded-NPC labeling in `Names.person(...)`, and surfaced live Capitals provider/quarantine/degraded state directly in Kingdom Hub (`HubOverview`), `/kingdoms village here`, and `/kingdoms capitals report`.
- **Audited Operator Administrative Governance Suite (`/kingdoms admin` & Kingdom Hub `AdminTasks`, `AdminCommands`, `AdminGovernanceService`, `AdminConfirmationStore`, `CapitalsSavedData` v2, `Polity.AdminOverride`):**
  - Added operator-only (`level >= 2`, in-game and server console, plus 6 Kingdom Hub `AdminTasks` enforced server-side) `/kingdoms admin` commands with structured `[MCA: Kingdoms][ADMIN AUDIT]` server logging, scope-preservation guards, and 60-second single-use confirmation tokens bound to operator UUID, target fingerprint, AND live authority state revision (rejecting stale previews automatically): `authority inspect [settlement] [action]`, `inspect settlement|kingdom`, `conflicts`, `overrides`, `settlement claim|release|transfer`, `batch transfer <targetKingdom> "<settlementsCsv>"`, `rollback`, `government establish|replace|dissolve`, `sovereign set-player|set-npc|remove|transfer` (supporting online names, `@s`, cached offline names, and raw player UUIDs), `office list|assign|remove|realm-assign|realm-remove`, `override force-native|force-capitals|clear`, and `repair preview|apply|settlement`.
  - Persisted administrative governance overrides in `mcakingdoms_capitals` (Schema 2, backward-compatible with Schema 1) and `RealmState` (`Polity.AdminOverride`) so manual claims, pinned sovereigns, vacancies, and `FORCE_NATIVE`/`FORCE_CAPITALS` overrides survive restarts and are never silently reverted by automatic reconciliation; updated `/kingdoms help` (with clickable online documentation link `https://otectus.com/docs?project=mca-kingdoms`), Book of Kingdoms (`04_operators.json` across `en_us`, `es_es`, `zh_cn`, `pt_br`), and all documentation (`7,836` validated keys across all 4 locales).
- **Player-Build Protection & Gathering Safety (`PlacedBlocks`, `HarvestGuard`, `ProductionService`, `RealmConfig`, `RealmTasks`, `RealmCommands`):**
  - Added per-dimension tracking of player-placed gatherable blocks (`PlacedBlocks` with chunk saturation caps) and `HarvestGuard` build-clearance / structure-clearance checks so villagers never dig into player houses or harvest player farms under default `production.quarryMode = NATURAL` and `production.fieldMode = VILLAGE` (`production.buildClearance = 6`, `production.trackPlacedBlocks = true`).
  - Added official worksite marking (`realm.mark_worksite`, `realm.clear_worksite`, and `/kingdoms work mark <quarry|field>`) and `/kingdoms health production` diagnostics.
- **Complete Standalone Native Warfare Loop & Shared Conflict Control (`WarDirector`, `OperationService`, `RealmForces`, `ConflictRules`, `ConflictLedger`, `WarfareTasks`, `WarRoomV2Screen`, `FieldCommandNetwork`):**
  - Connected the full Native Warfare lifecycle for both players and NPC councils (`WarDirector`: raise/disband companies, issue demands, declare war, launch/recall operations, propose/answer peace, automatic default settlement terms on ceasefire expiry, casualty modes `REVERSIBLE_WOUNDS_FIRST` / `BALANCED` / `LETHAL`, and enforced presets `PEACEFUL` / `WITNESSED` / `LIVING_WORLD` / `FRONTIER`).
  - Added unified `ConflictRules` and read-only `ConflictLedger` across Native Warfare, Living Realms, and Recruits campaigns so duplicate wars between the same two powers are prevented and the longest active truce always wins; added `native_warfare.realmArmies` (`AUTO`, `NATIVE`, `REALMS`) and `RealmForces` adapter.
  - Hardened war-map fog-of-war privacy (`FieldCommandNetwork.affiliations`), stopped enrollment churn and tick-only disk writes, replaced client preset fallbacks with synced server rules (`EffectiveRulesService`, `EffectiveRulesPacket`, `ServerRulesScreen`, `/kingdoms rules [topic]`), and added `/kingdoms warfare room`, `/kingdoms health warfare`, and `/kingdoms warfare repair <id> [confirm]`.
- **Deeper Living Realms, Politics Recovery, Standing & Villager Feelings (`OccupationService`, `DiplomacyService`, `JusticeService`, `CovertService`, `ConstructionService`, `RulerPlanner`, `InterregnumService`, `ElectorateService`, `StandingRules`, `VillageFeelingService`, `McaTemperament`, `FiscalService`, `JobService`):**
  - Completed occupation lifecycles (50% levy split, garrison rations, resistance/grievance progression, liberation/return/cession/vassalization), vassal charter enforcement (review notice, autonomy proposals, garrison/store clauses, tribute arrears waivers, breach release), ransom refunds (`realm.pay_ransom`), covert exposure consequences, construction site recovery & relocation, unloaded child aging (96 days), autopay cursor pruning & exact-change legal notices, and datapack `domain_quest_templates` overrides in `JobService.offer`.
  - Added automatic interregnum recovery (`COUNCIL_THEN_ELECTION` / `OPERATOR_ONLY`), registered resident electorate rules (`politics.electorateScope`, `politics.electorateActivityDays`), configurable offer/agreement/steward lifetimes (`politics.offerExpiryTicks`, `politics.agreementProposalTicks`, `conversation.stewardReminderTicks`), automatic reeve/herald clerical notice refresh, player-granary food-purchase consent (`economy.npcFoodPurchases = ASK` default), and data-driven faction standing rules (`StandingRules`, 12 bundled JSON rules).
  - Added opt-in villager political feelings (`VillageFeelingService`, `McaTemperament`, 10 bundled temperament JSON definitions), schema-2 ruler doctrines (`iron_crown`, `steady_hand`), Native Warfare drama support (`provider: any|native|recruits`), and unified read-only `PetitionDesk`.
- **Unified Interface, Maps, Notices & Conversational Governance Localization (`WarRoomV2Screen`, `KingdomsSettingsScreen`, `HomelandsMapScreen`, `CampaignMapWidget`, `ServerRulesScreen`, `NoticeThrottler`, `KingdomAudienceApi`, `AudienceVoice`, `AudienceEngine`, `ServerFacts`):**
  - Streamlined the War Room from 8 tabs to **5 tabs** (`Situation`, `Map`, `Forces`, `Diplomacy`, `History`) with server-computed role-ordered actions and disabled reasons; reorganized Settings into **4 tabs** (`Arrival`, `News`, `Help`, `Badges`) with `notices.minimumImportance`, **Show field status**, per-group reset, and a **Server rules** view; added mouse-drag pan, pointer-centered wheel zoom, 10 zoom steps, keyboard pan/zoom/`Home` centering, marker clustering, and sighting age to maps.
  - Guaranteed legal notices always arrive directly via login digest/system messages while throttling optional routine ambient notices (`NoticeThrottler`: 30s bundling, 10s rate cap); added all 6 operator configuration health warnings to `ServerFacts`; added `KingdomAudienceApi` Contract 2 (`supportedContractVersions: [1, 2]`, serialized `Component` JSON fields, temperament-aware `AudienceVoice` backed by `audience.mcakingdoms.*` keys).
- **Cross-Loader Parity, Embedded MCA Overlay Hardening & Earlier 0.6.3 Fixes (`NeoForgeClientHarness`, `McaBlueprintRankClient`, `TownsteadBlueprintHeader`, `McaBlueprintRankService`, `CampaignService`, `en_us`/`es_es`/`pt_br`/`zh_cn`):**
  - Hardened MCA Blueprint embedded overlays (`McaBlueprintRankClient`, `TownsteadBlueprintHeader`) across Forge 1.20.1 and NeoForge 1.21.1 with explicit `GuiGraphics.flush()` framing against batched GUI/text bleed-through and width-aware ellipsis clamping (`fitText`) for long translated rank/kingdom strings on narrow viewports (paired with the MCA: Conversations `2.1.4` Kingdom Affairs exclusive modal fix).
  - Added the NeoForge 1.21.1 client harness (`src/clientTest`), fixed Forge `handleForgeSaveVillage` blueprint-permission bypass, aligned NeoForge `CampaignService` duration formatting and retention cleanup, resolved petition/conversation localization keys across all four bundled locales (`en_us`, `es_es`, `pt_br`, `zh_cn`), and preserved `kingdom_charter_sealed.json` as the active sealed-charter predicate override model.

## 0.6.2 — 2026-12-23 (Forge 1.20.1 & NeoForge 1.21.1)

- **MCA Reborn `7.7.6` / `7.8.5` & Townstead `0.8.2` Compatibility (`McaAccess`, `McaMixinPlugin`, `McaBlueprintRankClient`, `McaBlueprintRankService`, `TownsteadBlueprintHeader`, `TownsteadBinding`):**
  - Validated **MCA Reborn `7.7.6+1.20.1`** with **Townstead `0.8.2+1.20.1`** on Forge 1.20.1 and **MCA Reborn `7.8.5+1.21.1`** with **Townstead `0.8.2+1.21.1`** on NeoForge 1.21.1, and expanded Forge's `McaMixinPlugin` with dual-root Blueprint hooks supporting both modern `7.7.1+` (`forge.net.conczin.mca`) and legacy `7.6.x` (`forge.net.mca`) MCA builds.
  - Guarded `McaAccess`, `McaVillageNameSync`, and `TownsteadBinding` against MCA `7.8.5+` `VillageManager#hasUnreadableSavedData()` so unreadable MCA village data pauses destructive reconciliation instead of corrupting settlement links, wrapped `GetVillageResponse` completed-task sets in `HashSet` for MCA `7.7.2+` `PacketFilter` serialization safety, resolved MCA building footprints across `getFloorFootprintArea`, `getBlockCount`, `getSize`, and bounding-box fallbacks, and enforced explicit per-field rank checks (plus optional per-field `SaveVillageMessage#applyTo` support) on Forge rule edits.
  - Updated MCA Blueprint Rank/Rules overlays (`McaBlueprintRankClient`) and the Townstead civic header (`TownsteadBlueprintHeader`) to use MCA `7.8.5`'s `layoutBaseY()` / `layoutTitleY()` coordinates cleanly across compact GUI heights, added a localized Merchant tax-payout clarification note (`7,090` validated keys across `en_us`, `es_es`, `pt_br`, and `zh_cn`), re-attached the Blueprint `Services` button after `BlueprintScreen#setPage` clears widgets, and added immediate viewer-session eviction on Blueprint close (`BlueprintClosedPacket`, bumping `mcakingdoms:main` to protocol `12` on Forge 1.20.1 and `"13"` on NeoForge 1.21.1; client and server must update together) alongside a 60-second idle TTL, O(1) indexed MCA village lookup, and revision-decoupled viewer fingerprints.
- **Numismatic Overhaul Core Purse & Change-to-Purse Payments (`NumismaticPurseCompat`, `CurrencyBridge`, `LvEconomy`, `NumismaticPurseBridge`, `CustodyService`, `FiscalService`, `MarketService`):**
  - Added reflection-only Numismatic Overhaul purse support to core `CurrencyBridge` and `LvEconomy` (zero hard dependency, overdraft/overflow verification, and partial-credit purse refunds) supporting Forge Reforged/Reforged Again as well as all three NeoForge 1.21.1 purse adapters (Reforged Again static `CurrencyHolder`, Forge attacher, and NotSosig `4.0.0`).
  - Added `planChangeToPurse` across core payments, Living Realms taxes/custody (`CustodyService`, `FiscalService`), and market stalls (`MarketService`) so carrying an indivisible higher denomination (such as a gold coin for a smaller silver bill) pays cleanly with exact bronze change credited to the player's Numismatic purse under rollback-safe custody accounting.
- **Cross-Mod Safety, Villager Duty & Identity Preservation (`VillagerDuty`, `CivicIdentityStore`, `CanonicalActorIds`, `NpcWillingnessPolicy`, `RecruitsTransfer`, Mixins):**
  - Published the cross-mod boolean `mcakingdoms:duty = true` contract alongside structured `mcakingdoms:duty_state` (migrating pre-`0.6.2` compound duty saves automatically), released active duty and steward approaches cleanly when detained by **MCA: Crime** (`mcacrime:detained`) or Kingdoms (`mcakingdoms:detained`), cleared duty on villager conversion (`LivingConversionEvent.Post`) and orphaned soldier records, and resolved **MCA: Mob Compatibility** canonical character UUIDs (`CanonicalActorIds`) in `NpcWillingnessPolicy`.
  - Preserved villager civic identity across MCA infection-timer zombification and tombstone resurrection via a bounded `CivicIdentityStore` leave/rejoin UUID recovery cache (cleared on server stop).
  - Replaced all `@Redirect` and `@Overwrite` hooks across Recruits and Living Villages mixins with composable MixinExtras `@WrapOperation` and cancellable `@Inject` hooks (bundling `mixinextras-forge:0.5.4` via JarJar on Forge 1.20.1 and updating NeoForge 1.21.1 mixin targets to clean Mojmap signatures including `LvResidentGuardMixin`), and hardened `RecruitsTransfer` storage reflection against optimization mods adding extra fields, `null` `DimensionDataStorage` cache entries, and Minecraft `1.21.1`'s `SimpleRegionStorage#worker`.
- **Server Tick & Lifecycle Performance Hardening (`EntityFilters`, `KingdomsServiceImpl`, `StewardApproachManager`, `StewardSavedData`, `McaFamilyEvidence`, `McaPopulation`, `WarfareScheduler`):**
  - Avoided lazy empty `persistentData` NBT allocations on passive animals, fish, squid, and ambient creatures (`EntityFilters.peekPersistentData`) and pre-filtered non-civic mobs before entity join/tick observation when no external `CivicEvidenceProvider` is registered.
  - Added an O(players) `StewardSavedData.hasAnyDueInPersonBriefing` fast path before villager steward checks, cached `MethodHandle` lookups for MCA `FOLLOW` move state and `McaFamilyEvidence` family-tree/age queries, switched `McaPopulation` to direct village lookup, replaced `WarfareScheduler` full-map hashing with direct `DiplomacyEngine.tickDiplomacy` mutation flags, and extended server-stop cleanup to `CivicIdentityStore` and `MapMarkers` (plus `HomelandMapService` player/shutdown cleanup on NeoForge 1.21.1).

## 0.6.1 — 2026-12-20 (Forge 1.20.1 & NeoForge 1.21.1)

- **Brazilian Portuguese (`pt_br`) Localization, Hardcoded-Text Elimination & GUI Fit:**
  - Added complete Brazilian Portuguese (`pt_br`) localization across all `7,089` language keys (`assets/mcakingdoms/lang/pt_br.json`) and all `13` Book of Kingdoms guide chapters (`assets/mcakingdoms/guide/pt_br/*.json`, including `realms.json` in the full build and `12` chapters in the standalone build), wired `"pt_br"` into `LocalizedText` and `SearchText` (with PT-BR synonyms, stop words, and `-ões` → `-ão` plural stemming), and enforced `pt_br` in `validate_resources.py`, `verify_artifacts.py`, and the language/guide test suites.
  - Replaced remaining hardcoded player-facing English strings with translatable components across command feedback, server notifications, War Room, Living Realms, and tasks (`CivicCommands`, `FactionCommands`, `OrganizationLifecycleCommands`, `TerritoryCommands`, `WarfareCommands`, `MobilizationCommands`, `WorldContextCommands`, `WorldContextService`, `RealmCommands`, `CompanionCommands`, `CompanionContracts`, `RealmViews`, `RealmTasks`, `RealmText`, `PoliticalTasks`, `CampaignService`, `WarRoomV2Screen`, `CampaignMapWidget`, and `KingdomScreen`), fixed namespaced budget preset resolution (`mcakingdoms:balanced`) in `RealmText.budgetPreset`, and sanitized non-primitive translation arguments for NeoForge 1.21.1 `ComponentSerialization`.
  - Fixed GUI button overlap and text clipping verified in headless Forge 1.20.1 and NeoForge 1.21.1 clients across GUI scales 1, 2, and 3 (`FieldCommandWheelScreen` compact list threshold `width < 380 || height < 288`, `WarRoomV2Screen.tabsPerRow` wrapping, `HomelandsMapScreen` dynamic `Refresh` and `Known Settlements` widths, and concise PT-BR action/filter button labels).
- **Zero-Handoff Conversational Governance Parity (`AudienceAtlas`, `AudienceTaskRunner`, Espionage & Ambient SPIs):**
  - Added `AudienceAtlas` (knowledge- and permission-filtered conversational Homelands & Known Settlements Atlas with compass bearings, distances, and mid-conversation settlement focus switching) and `AudienceTaskRunner` (universal in-dialogue runner over all `254` non-operator `ActionRegistry` tasks: `191 Speak`, `63 Explain`, `0 Handoff`, `0 Excluded`, with keyword-synonym search, back-one-step revision, read-only reviews, stale-revision detection, `operationId` deduplication, live `Probe` checks, and `NextStep` follow-ups) enforced by `ConversationalParityAuditTest`.
  - Added the discretion-gated **Espionage** category (`mcakingdoms:espionage`) for authorized covert operations, active missions, intel reports, frontier scouts, and counter-intelligence alerts, three read-only ambient social dialogue SPIs on `KingdomAudienceApi` (`activeDebates`, `warfareStatus`, `attentionSignal`), and live `mcaconversations` audience status in `ProviderMatrix`.
- **Compatibility & Lifecycle Hardening:**
  - Validated `Townstead 0.8.2+1.20.1` alongside `MCA Reborn 7.7.5+1.20.1` on Forge 1.20.1 and expanded `en_us`, `pt_br`, `es_es`, and `zh_cn` to `7,089` validated keys.
  - Hardened server-stop and client-logout cleanup across `McaKingdoms`, `McaVillageNameSync`, `RecruitsEvents`, `LvHooks`, `RecruitTransferService`, `TownsteadBlueprintHeader`, and `FieldCommandClient`.

## 0.6.0 — 2026-12-19 (Forge 1.20.1 & NeoForge 1.21.1)

- **Governing Through Conversation (`api/conversation/KingdomAudienceApi`, `conversation/*`, `TaskWorkflowService`):**
  - Added Standalone-safe, reflection-friendly `KingdomAudienceApi` (contract v1, included in `mcakingdoms-api.jar`) backed by `AudienceEngine`, `AudienceContext`, `AudienceSessionStore`, `AudienceVoice` (3 deterministic voices per recurring slot), and `AudienceRuntime` so players can appoint, replace, transfer, dismiss, and follow up on officials—and handle public concerns, diplomacy, treasury bills, installments, appeals, justice, defence, guild contacts, and paid realm jobs—directly in villager conversation when paired with **MCA: Conversations 2.1.0+**, without opening Kingdom Hub.
  - Added `TaskWorkflowService` and propagated review-bound `operationId` through `InteractionNetwork` and all consequential task handlers for retry idempotency, plus aggregate-only `health.conversation_audience` diagnostics in `ServerFacts`.
  - Added verified task coverage inventory ([docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md](docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md)) enforced by `ConversationalTaskMatrixTest` and complete player/ruler/applicant/work/upgrade documentation ([docs/CONVERSATIONAL_GOVERNANCE.md](docs/CONVERSATIONAL_GOVERNANCE.md)).
- **Universal Staffing Consent, Atomic Handover & Office Transfers (`GovernmentService`, `PoliticalSavedData` v2, `NpcWillingnessPolicy`, `OfficePresentation`):**
  - Enforced universal player consent across conversation, Kingdom Hub, and commands: appointing or replacing another player creates a private 3-day durable `OfficeOffer` (answerable online or offline through any adult witness or the Journal) rather than silently assigning them; legacy synchronous `Action.APPOINT` for another player now returns `offer_required`.
  - Added single-transaction atomic replacement (`replaceOffice`), atomic office transfer (`transferOffice`, preserving unrelated posts, mandates, trades, and same-day budgets), non-crown player resignation (`resignOffice`), offer answer/withdrawal (`answerOfficeOffer`, `withdrawOfficeOffer`), monotonic ABA seat-generation guards (`seatGenerations`), deterministic `NpcWillingnessPolicy` candidate ranking/availability, and `CivicService.replaceContact` for atomic guild chapter contact handovers.
  - Added 3 strictly settlement-scoped local charter offices (`mcakingdoms:registrar`, `mcakingdoms:works_reeve`, `mcakingdoms:commons_speaker`) with closed server-side `OfficeDutyPolicy`, added them to all 6 bundled charters for new worlds, and added reviewed opt-in constitutional amendment (`amendLocalOffices` / `politics.amend_offices`) for existing 0.5.4 governments.
- **Public Concerns, Nonbinding Diplomatic Drafts, Civilian NPC Agreement Evaluation & Limited Assignments (`PublicConcernService`, `GovernmentService`, `WarfareCommandService`):**
  - Added grounded `PublicConcern` lifecycle (`RAISED → SPONSORED → REFERRED → RESOLVED/DISMISSED/SUPERSEDED`) derived strictly from verified shortages, unrest, or stalled public works (one active priority per settlement).
  - Added private nonbinding `AgreementDraft` creation/sending/returning/withdrawal/conversion, expiring `LimitedAssignment` errands, and opt-in per-charter civilian NPC agreement evaluation with typed signatory revalidation.
  - Hardened `WarfareCommandService.submitPetition` / `decidePetition` to derive player standing server-side via `KingdomsFactionsApi`, enforce `OPEN` status and receipt idempotency, block self-decisions, and require non-operator council authority.
- **Living Realms Court Staffing & Petition Fixes (`RealmService`, `RealmState` v2, `RealmPetitions`, `RealmConversations`, `RealmTasks`):**
  - Made all 11 ordinary `Polity.Role` positions (including **Treasurer** and **Clerk**) appointable, replaceable, dismissible, and resignable with monotonic seat generations, preserved same-day per-seat spend, pending-offer protection in `maintainCourt`, and 3-day post-dismissal hiring holds (`releaseStaffingHold`).
  - Added human-ruler petition review (`decideByPlayer`, `withdrawByPetitioner`, `realm.decide_petition`, `realm.withdraw_petition`), fixed `RealmPetitions.decide` to evaluate eligibility before creating projects and resolve chosen favours once inside the same transaction, fixed `RealmConversations` single-commit & `realmOf` location-fallback separation, and fixed `taxes.installments` probe lookup.
- **Configuration, Localization, Datapack Examples & Migrations:**
  - Added `[conversation]` server switches in `config/mcakingdoms-common.toml` (`access`, `appointmentOffers`, `npcClericalDuties`, `publicConcernIntervalTicks`, `civilianNpcResponses`), migrated `PoliticalSavedData` and `RealmState` non-destructively from schema `1 → 2`, expanded `en_us`, `es_es`, and `zh_cn` to `6,918` validated keys, and added valid/invalid custom charter examples under `examples/datapack/`.

## 0.5.4 — 2026-12-18 (Forge 1.20.1 & NeoForge 1.21.1)

- **Public Companion Authority API & Expanded Village Building Interop (`api/authority/KingdomsAuthorityApi`, `KingdomsAuthorityServiceImpl`, `CivicService`, `TownsteadSuggestions`):**
  - Added Standalone-safe `KingdomsAuthorityApi` / `KingdomsAuthorityService` / `SettlementAuthorityView` under `dev.otectus.mcakingdoms.api.authority` (included in `mcakingdoms-api.jar`), wrapping `AuthorityResolver`, `PoliticalService`, `OptionalRealmsHook`, mediated custody blocks (`storehouse`, `strongbox`, `market_stall`, `detention_cell`), and military site markers (`supply_depot`, `command_standard`, `muster_post`, `field_camp`, `field_barricade`) so companion mods no longer depend on internal `OptionalRealmsHook` or raw block IDs.
  - Fixed `CivicService.buildingFingerprint` honoring each organization's datapack `building_families` instead of hardcoding `"workshop"`, and updated `TownsteadSuggestions.Signal.LEARNING` to read datapack `mcakingdoms:learning` institution families.
  - Added bundled `mcakingdoms_townstead/institutions/guild.json` and extended `learning.json` and `civic_network/lamplighters.json` to recognize craft workshops and scholarly buildings (`engineer_workshop`, `carpentry_mill`, `assay_office`, `weaving_mill`, `wool_shed`, `florist_shop`, `hunters_lodge`, `chartroom`, `netherologist_study`, `enderologist_sanctum`).
- **Settlement-scoped treasuries, fiscal isolation, custody & idempotent migration (`TreasuryResolver`, `FiscalHoldService`, `FiscalService`, `CustodyService`, `RealmMigration`):**
  - Scopes public treasuries per realm host settlement (`treasuryHostSettlement`), preventing government-first or split-settlement worlds from sharing or debiting another town's treasury (`realm.resolve_treasury` / `/kingdoms realm status`).
  - Pauses billing, fines, warrants, and enforcement cleanly under `FiscalHoldService` whenever a treasury is missing or quarantined—accruing zero hidden penalties or surprise catch-up on recovery—and keeps arrears from closed former homes payable while traveling (`taxes.status`).
  - Hardens tax/bail/market/job custody transfers (`FiscalEvidence` + save-confirmed `Operation` receipts) against wrong-bill fixtures, double submissions, concurrent autopay/manual payments, offline players, and partial write failures.
  - **Upgrade & Rollback Notes:** Before upgrading an existing world, stop the server and back up the full world directory (`world/data/mcakingdoms_*.dat` plus player/MCA region data). Inspect migration readiness dry-run via Kingdom Hub tasks `realm.diagnostics` / `realm.resolve_treasury` and `/kingdoms realm status` (a second pass is idempotent; ambiguous cases quarantine funds and history with diagnostics instead of merging silently). To roll back, stop the server and restore the complete matching world backup.
- **Unified Server Authority Resolution (`AuthorityResolver`, `GovernmentActionPolicy`):**
  - Consolidates canonical settlement lookup, active/interregnum/dormant legacy governments, optional Living Realms court/regency snapshots, and external local ownership (`TownsteadAuthority`) behind one read-only server authority snapshot (`ResolutionState`, `ActingRole`) across Forge `1.20.1` and NeoForge `1.21.1`.
- **Scoped MCA Blueprint Rank Sync (`McaBlueprintRankService`, `McaRankPolicy`, `BlueprintRankPacket`, `McaMixinPlugin`):**
  - Synchronizes Kingdoms office and regency recognition onto linked MCA Blueprint screens and server rule checks (`GetVillageRequest`, `SaveVillageMessage`, `BlueprintScreen`) for both **MCA Universal `7.7.5`** (`forge.net.conczin.mca`) and **MCA NeoForge `7.8.4`** (`net.conczin.mca`) without modifying MCA global rank requirements, fabricating completed MCA tasks, or granting permanent earned ranks.
  - Exposes separate capability diagnostics (`VILLAGE_LINKING`, `RANK_READ`, `RANK_DISPLAY`, `RULE_AUTHORIZATION` via `McaBlueprintDiagnostics` / `help.available`) and invalidates/refreshes active viewers on promotion, removal, regency expiry, merge, login, reload, and dimension travel.
- **Book, Hub & Realm Jobs Redesign (`HubOverview`, `Suggestions`, `KingdomActionsScreen`, `RealmTasks`, `TaskMeta`, `InteractionNetwork`):**
  - Redesigns the `K` opening spread around the local settlement story and strictly `<= 3` opening actions (**Primary**, **Journal**, and **Index**) backed by a direct `START` server response (`mcakingdoms:interactions` protocol `6` on Forge; shared registrar on NeoForge), keeping keyboard search (`/` / `Ctrl+F`), **All tasks** legacy preference, **Index**, **Book of Kingdoms**, and **Settings** immediately reachable.
  - Separates `openJobs` in `RealmTasks` cleanly into `[Accepted]`, `[Local]`, and `[<settlement>]` work with readable destinations matching expiry, visibility, and outlaw checks, and re-enforces `TaskMeta.availability` + `ActionRegistry.requirements` server-side at `APPLY` time.
- **Steward Briefings (`StewardSavedData`, `StewardService`, `StewardApproachManager`, `StewardTasks`, `DutyAiMixin`):**
  - Triggers once per committed leadership or regency accession (or one catch-up letter upon upgrading) persisted in `mcakingdoms_steward.dat`.
  - Lets eligible adult NPC stewards/clerks approach safely during loaded daytime (or falls back to council letters without impersonating player stewards), reads live read-only decisions/treasuries/petitions/funded jobs, supports non-binding deferral (`steward.defer`), immediately revokes private briefings on loss of scope, and offers **Approach in person**, **Letters only**, or **Quiet (manual Journal only)** via `steward.preferences` and **Settings → Politics**.

## 0.5.3 — Native Warfare

- Companies now deploy leased MCA adults and retain generated professionals by UUID. Operators can lease and dismiss residents through the warfare command.
- Added nine layered uniforms, three equipment tiers, kingdom colours and shoulder crests. Standalone professional soldiers have individual faces.
- Added companies, uniforms, showcase and tests above, and updated `NumismaticPurseBridge` / Living Realms purse transactions for NeoForge `1.21.1` & Forge `1.20.1` parity:
  - Fixed `NeoForge 1.21.1` Numismatic purse integration (`NumismaticPurseBridge`, `ReflectiveBackend`), adding live-verified adapters for Numismatic Overhaul Reforged Again `2.0.0`/`2.0.1` (static `tallestred.numismaticoverhaul.cap.CurrencyHolder`) alongside Forge `1.20.1` Reforged Again `2.0.2`, plus a bytecode-matched, unit-tested adapter for NeoForge `1.21.1` Numismatic Overhaul: Neoforged `4.0.0` (`notsosig.numismaticoverhaul.cap.CurrencyHolderAttacher`, whose live server test is blocked upstream with `Villager-API 1.26.11.3` by `VillagerPackCodecsMixin` and an undeclared `owo-lib` dependency).
  - Stopped collapsing an unavailable or failing purse read to `0`: added typed `ReadStatus`/`ModifyStatus`/`MinorBalance`/`Diagnostic` reporting (`TaskMeta` `PROVIDER_MISSING`/`PROVIDER_UNSUPPORTED`, `CompanionContracts` adapter diagnostics, rate-limited operator logs naming loader, dependency version, and cause) and distinct localized refusals (`en_us`, `es_es`, `zh_cn`) for unavailable bridge, failed read/debit, sub-unit bronze remainders, wrong settlement treasury, incompatible saved realm currency, and unrecovered post-debit rollback failure.
  - Hardened `CustodyService.depositFromPurse`, `depositFromCarriedAndPurse`, shared `depositExactOrPurse`, `MarketService`, `FiscalService`, `CrimeEnforcement` (`planSeizureBalance` overflow saturation), and `economy.fund_purse` (live purse review tokens, requirement/effect remainder preview, destination authorization rechecks, and idempotent save-confirmed settlement).

## 0.5.2 — 2026-12-15 (Forge 1.20.1 & NeoForge 1.21.1)

- **War Room V2 crash & live synchronization hardening (`WarRoomV2Screen`, `WarRoomScreen`, `FieldCommandNetwork`, `WarRoomRequestTest`):**
  - Fixed a client crash and empty/stuck state when opening War Room V2 by adding explicit request/response correlation (`RequestWarRoomV2Packet(requestId, settlementId)` and `WarRoomV2SnapshotPacket` with `requestId` + `settlementVisible`), requesting snapshots defensively when uninitialized or missing, and guarding null/missing/unavailable settlements and incomplete kingdom/polity data across `WarRoomV2Screen` and `WarRoomScreen` (`protocol 4` on Forge `mcakingdoms:field_commands`).
  - Added regression coverage in `WarRoomRequestTest` on both Forge `1.20.1` and NeoForge `1.21.1`.
- **Bidirectional MCA Village ↔ Settlement name synchronization (`McaVillageNameSync`, `SettlementRecord`, `SettlementRecordWatermarkTest`, `McaVillageNameSyncTest`, `RealmVillageNameSyncTest`):**
  - Synchronizes village/blueprint names with MCA Reborn (`Village#getName` / `setName`, clamped to MCA's 32-character limit via `toMcaVillageName`) and Kingdoms `SettlementRecord.displayName` using persisted `LastSyncedMcaNames` markers per village, migrated from `LastSyncedMcaName` (backward-compatible with existing world saves; preserves Forge 2-arg `SettlementRecord.load` compatibility).
  - Reconciles divergent names safely on load/rename while preserving deliberate player or operator renames in either mod across restarts, reloads, multiplayer sessions, and dimension changes, backed by unit tests in `McaVillageNameSyncTest`, `RealmVillageNameSyncTest`, and `SettlementRecordWatermarkTest`.
- **Manuscript UI, Field Command HUD & map usability polish (`BookSkin`, `FieldCommandWheelScreen`, `CampaignMapWidget`, `HomelandsMapScreen`):**
  - Settlement rows now show the kingdom crest, with guild membership and progress displayed before descriptions; market pickers show item icons, stock, unit prices, and stalls with confirmation naming the stall and total payment.
  - Updated paper, brass edges, controls, selection, and keyboard feedback; redrew the field journal and horn; moved the Field Command panel clear of normal chat and kept morale visible beside long orders.
  - Campaign map labels turn inward near edges, clicks outside visible map rows and markers no longer select hidden entries, and Homelands headings sit cleanly inside the page.
- **Connected Homelands (`territory` package, default `territory.mode = "HOMELANDS"`, Forge `1.20.1` & NeoForge `1.21.1`):**
  - Replaces scattered local-biome settlements with one seeded, continuous, smoothly warped homeland region per participating kingdom per dimension (`HomelandV1` / `HomelandLayout` / `HomelandProfile`). Existing worlds keep every saved settlement identity unchanged on upgrade; setting `territory.mode = "BIOME"` in `config/mcakingdoms-common.toml` preserves the legacy biome and structure-style classifier (`DefinitionSnapshot.resolve`) as an opt-in without creating a homeland profile (`Schema = 1` retained when unused).
  - Anchors automatic placement to the normalized village start-chunk center `(16 * chunkX + 8, 16 * chunkZ + 8)` (`PlacementPoint`), keeping placement invariant to detector order (structure-first vs. POI-first vs. manual-inside-footprint) and bounds expansion.
  - Persists `Homelands` world profiles (`OriginX/Z` captured once at initial Overworld spawn, `0/0` in other dimensions, `Spacing`, sorted `KingdomIds`, server-only `SeedCheck` SHA-256 digest — never exposing raw world seeds) and per-settlement `Placement` / `HomelandEvidence` under `mcakingdoms_settlements.dat` (`Schema = 2` when a profile exists), failing closed on seed mismatch or corrupt profiles and reserving polygons as *Definition missing* with deferred recovery if a datapack definition is removed.
- **Operator tools, Kingdom Tasks & serialized review workflow (`/kingdoms territory`, `TerritoryReviewService`):**
  - Added `/kingdoms territory here` (public), `/kingdoms territory inspect <dimension> <x> <z>` (non-chunk-loading coordinate lookup), `/kingdoms territory layout preview|apply <token>`, `/kingdoms territory review [page]|apply <token>`, and `/kingdoms territory batch` (batch status), plus enhanced `/kingdoms village debug` (showing placement, recorded evidence, lock, and regional homeland) and Kingdom Hub `settlement.reclassify` / `settlement.debug` / `territory.*` parity.
  - Added single-use expiring operator-bound tokens, read-only 16-row stable paging over `OrderedSettlements` keeping unchanged rows in place, conservative batch eligibility checks (skipping locked, manual/addon, external, uncertain/inherited provenance, pending identity operations, custom resolvers, missing definitions, and preflight vetoes), and serialized 1-per-20-tick server-thread batch execution through `reclassify` / `IdentityOperation.Kind.REASSIGN`.
- **Player Homelands UI & Hub context (`HomelandsMapScreen`, `HomelandMapRasterizer`, `HomelandMapService`):**
  - Added **Homelands** button and local bearings to **Kingdom Hub** (`K`) with separate homeland, saved kingdom, and permission-checked government/controller lines, plus the Book-styled **Homelands** contour map (`4,096` / `8,192` / `16,384` windows, client 4-triangle cell contour smoothing, accessible geometric pattern mode, clipped region labels, direction/distance list, and knowledge-filtered markers highlighting saved exceptions; `BIOME` mode links directly to Known Settlements).
  - Updated `mcakingdoms:main` network protocol to `10` on Forge `1.20.1` (and shared registrar protocol `"11"` on NeoForge `1.21.1`) for `HomelandMapRequestPacket` and bounded worker-sampled `HomelandMapPacket`, bumped translations (`en_us`, `es_es`, `zh_cn`), Book of Kingdoms entries, documentation, and full Forge 1.20.1 & NeoForge 1.21.1 test/GameTest/perf verification suites.
- **Guild deeds are credited again with MCA: Quests on NeoForge 1.21.1 (`QuestCompletionBridge`):**
  - The bridge also required `McaQuestsApi.openCommissionMenu`, which MCA: Quests has only on Forge. Its absence switched off quest completion receipts as well, so finished guild quests never counted. The commission menu is now optional, and only commission tasks are reported as unsupported without it.
  - Server health and the government page no longer promise paid workshop commissions when the installed MCA: Quests has none.

## 0.5.1 — 2026-12-14 (Config & Townstead 0.8.1 Compatibility)

- **Townstead `0.8.1+1.20.1` validation (`gradle.properties` / `mcakingdoms-politics.properties`):** Added `0.8.1+1.20.1` to `politics_townstead_version` on Forge 1.20.1 so `TownsteadRuntime` no longer logs an unvalidated-version warning when paired with Townstead `0.8.1+1.20.1` (`neoforge-1.21.1` already listed `0.8.1+1.21.1`).
- **Jupiter config compatibility (`FactionConfig`, `ConfigEnumCanonicalizer`, `McaKingdoms`):**
  - Changed `FactionConfig.RECEIPT_RETENTION_TICKS` from `LongValue` to `IntValue` (`12,096,000` default, `1..Integer.MAX_VALUE`) on both Forge 1.20.1 and NeoForge 1.21.1 so Jupiter no longer rejects `reputationSync.receiptRetentionTicks` as an unsupported `Long` entry.
  - Added `ConfigEnumCanonicalizer` listeners on `ModConfigEvent.Loading` and `ModConfigEvent.Reloading` across all `mcakingdoms` specs (including `RealmConfig` when present without coupling `standalone`), normalizing live `Enum` instances and case variants to their exact constant names.
  - Replaced the flat task launch screen with the peaceful-first **Kingdom Hub** (`K`), added `Known Settlements` (`VillageLedgerScreen`) navigation, unified `WarRoomV2Screen` with live server `WarfarePreset` + field-command sync (`field_commands` protocol `3`, `interactions` protocol `5`, `main` protocol `9`), fixed token/stem/synonym search (`SearchText`), and added responsive layout wrapping and non-color map status tags (`[A]`/`[W]`/`[N]`).
  - Added direct in-world block/item interactions (`Seal Press`, `Court Noticeboard`, `Storehouse`, `Strongbox`, `Market Stall`, `Detention Cell`, and optional rested-bed home prompts), 12 item tooltips, all 11 missing recipe advancements plus `#minecraft:wool` banner unlock, Living Realms `ActionRegistry.probe` checks, localized `WarfareTasks`, equipment for all `SoldierEntity` roles, and ceasefire bell audio.
  - Pruned unused config keys across warfare, factions, integrations, and dynasty legitimacy; aligned `mcakingdoms-realms-common.toml` warfare defaults (`civilianCapture = false`, `propertyDamage = false`) and `docs/presets/peaceful/` toggles; expanded `/kingdoms help` (`open`, `residence`, `realm`, `dynasty`, `development`, `economy`, `maintenance`, `definitions`, `capitals`, `compat`, `waystones`, `external`, `livingvillages`, `integrations`); updated all Book of Kingdoms recipes/guides (`{key:field_command}`) and active documentation across Forge `1.20.1` and NeoForge `1.21.1`.

## 0.5.0 — 2026-12-13 (Warfare Update — Forge 1.20.1 & NeoForge 1.21.1 Parity)

Implements standalone native warfare at full feature parity across **Forge 1.20.1** and **NeoForge 1.21.1** alongside
full backwards compatibility for optional Living Realms, Recruits 1.15.2 / 1.16.0, Living Villages 1.1.0, and companion adapters.

### Highlights & Architecture

- **Standalone native warfare (`mcakingdoms-0.5.0-standalone.jar` & full `mcakingdoms-0.5.0.jar`):** Native warfare runs cleanly with `mcakingdoms_realms` disabled or physically absent, and without Recruits, Living Villages, or MCA Reborn, on both Forge `1.20.1` and NeoForge `1.21.1`. Same-culture discovered settlements enroll as independent councils unless federated under one crown or charter.
- **Pure domain core (`warfare/domain`) & persistence (`mcakingdoms_warfare_state.dat`):** Implements settlement polities, succession & delegation mandates, 8 bounded war goals, versioned peace treaties, 4-level utility planning with anti-pingpong hysteresis, land + port-aware water logistics graphs, server-side fog-of-war views (`IntelSnapshot`), 6-stage non-flag-only sieges (`SiegeModel`), reversible block-journal fieldworks (`WorldEditJournal`), offline defender & non-combatant protections (`WarfareProtectionPolicy`), and conserved aftermath/reconstruction accounting (`AftermathModel`).
- **Military roster, entities, blocks & UI (`warfare/entity`, `warfare/block`, `client/warfare`):** Adds vanilla-AI native `SoldierEntity` across 9 roles × 3 tiers, 5 military site blocks and 2 field items (`18` items / `13` blocks total), rebindable Field Command key (`V` by default) + accessible wheel/list screen + quiet HUD overlay, `CampaignMapWidget`, and the 7-surface `WarRoomV2Screen` (Overview, Campaign Map, Forces, Logistics, Council, Field, Chronicle) with Stoneborn walnut/slate contrast polish across manuscript panels and HUD overlays, plus positional horns/chimes/cadence audio and 3-locale translations (`en_us`, `es_es`, `zh_cn`).
- **Living Realms decoupling, migration & Public API v1 (`api/warfare/v1`):** Isolates Living Realms into `src/realms` behind `OptionalRealmsHook` + `RealmsWarfareBridge`, adds idempotent `0.3.x`/`0.4.2` migration preview/apply (`WarfareMigrationService`) plus live civic removal/reattachment without rollback, publishes `NativeWarfareApi` & `WarfareEvents`, and compiles `examples/addon` against `mcakingdoms-0.5.0-api.jar`.
- **NeoForge 1.21.1 full parity (`neoforge-1.21.1`):** Ports all `0.5.0` standalone native warfare systems, `src/realms` module separation (`mcakingdoms-0.5.0.jar`, `mcakingdoms-0.5.0-standalone.jar`, `mcakingdoms-0.5.0-api.jar`), `CustomPacketPayload` + `StreamCodec` `FieldCommandNetwork` channel, `DeferredRegister` + `MapCodec` military blocks/items/entities/sounds, NeoForge `RegisterGuiLayersEvent` Field HUD and `WarRoomV2Screen` UI polish, singular `1.21.1` `recipe/` and `loot_table/` datapacks + 13-family `mcakingdoms_warfare/` definitions, and the full `0.5.0` unit test and GameTest suites.
- **Presets & operator controls:** Adds `warfare_presets` (`PEACEFUL`, `WITNESSED`, `LIVING_WORLD`, `FRONTIER`), `native_warfare`, `warfare_policy`, and `warfare_limits` to `mcakingdoms-warfare-common.toml` plus `/kingdoms warfare` player parity and audited operator commands (`trace`, `pause`, `resume`, `step`, `migrate`, `orphans`, `tickets`, `validate`, `export-report`, `return-stuck`, `reconcile`).

### Known Companion Runtime Coverage Limits

- Packaged runtime tests exercised `mcakingdoms-0.5.0-standalone.jar`, full `mcakingdoms-0.5.0.jar`, and available local companion jars (such as Recruits `1.15.2`); `recruitsvillages-1.1.0.jar`, `workers-2.1.0.jar`, `recruits-1.16.0.jar`, and `customtradecurrency-0.8.1.jar` runtime binaries are not present locally on disk and remain verified against compile stubs/unit contracts only.

## 0.4.2 — 2026-12-06 (hardening & Runecraft RPG compatibility)

Fixes bugs, edge cases, and UI/network inconsistencies across all systems while broadening compatibility with the
Runecraft RPG modpack and newer optional companion releases. Saves, config schemas, and the `dev.otectus.mcakingdoms.api.*`
surface remain backwards-compatible with `0.4.1` (protocol bumped cleanly alongside updated companion/locale keys).

### Runecraft RPG & Companion Compatibility

- **Open optional companion ranges:** Changed upper-bounded metadata ranges in `mods.toml` (`mca`, `townstead`,
  `recruits`, `workers`, `mcaquests`) to lower-bound-only (`[7.6,)`, `[0.7.6,)`, `[1.15.2,)`, `[2.1.0,)`, `[1.6.5,)`)
  so newer companion updates such as MCA Quests `1.9.2`, MCA: Crime `0.9.0`, MCA Conversations `1.8.6`, and MCA
  Reputation `0.6.5` launch without Forge metadata blocks while every adapter continues to probe API members safely and
  fail closed.
- **Runic progression probes:** Broadened reflective member/class probes in `ProgressionBridge` for newer Runic Skills,
  Runic Gods, and Runic Races builds alongside Runecraft RPG pack versions.
- **Numismatic Overhaul purse integration (`compat/currency/NumismaticPurseBridge`):** Player tax payments, strongbox
  deposits, market stall purchases, bail, debt seizures, and the new Kingdom Task *Fund strongbox or treasury from
  purse* (`economy.fund_purse`) now spend seamlessly from carried coin stacks first and the Numismatic Overhaul purse
  second—with dynamic bronze/silver/gold scaling so both bronze-standard (`1:100:10000`) and Runecraft's
  silver-standard (`silver_coin = 1, gold_coin = 100`) coin ladders convert accurately without overdrafts, rolling back
  inventory changes if a purse debit fails.
- **`MCACorpses` revival & entity filtering (`util/EntityFilters`):** Villager revival via `MCACorpses` transitions
  `DECEASED` residents back to `RESIDENT` with fresh sightings/census reconciliation, while Forge `FakePlayer` instances
  and `MCAMobCompatibility` proxy/hostile entities are excluded from citizen tracking and `nearby_npc` pickers.
- **Containers & world custody (`realm/world/WorldContainers`):** Supports vanilla double chests (`ChestBlock.getContainer`)
  and `ForgeCapabilities.ITEM_HANDLER` containers (such as Sophisticated Storage barrels/chests) while skipping Lootr
  per-player containers and locked `Locks Reforged` chests cleanly.
- **Safe placement & expanded worldgen datapacks (`util/SafeGround`, `data/mcakingdoms/`):** Spawning immigrants,
  returning travel parties, construction plot surveys, and prison exits verify solid ground and exclude lava, fire,
  magma, sweet berry bushes, cactus, and powder snow. Cavern/subterranean resource surveys scan beneath ceilings for
  Deepslate, Tuff, Blackstone, Basalt, End Stone, and Nether wart blocks; bundled biome tags, village structure tags,
  structure styles, and workstation production chains now cover `Regions Unexplored`, `Traverse`, `Ars Nouveau`,
  `JNE`, `Deeper and Darker`, `Lio's Outlandish Villages`, `More Villagers`, `VillagersPlus`, and modded sky/end/warped
  outposts.

### Hardening & Bug Fixes

- **Persistence & timing:** `StoreWriter` delivers inline fallback completions cleanly after server stop;
  `DurableSavedData` tracks submitted vs. durable generations so stale async write failures cannot re-dirty newer saves;
  `RealmStore` captures rollback points prior to mutating `applied`; `KingdomsTiming.bucketCeiling` saturates to
  `Long.MAX_VALUE` without 64-bit sign overflow; `SuccessionLaw`, `NobleRank`, `DevelopmentTemplate`, and
  `WorldContextDefinitions` caches clear cleanly on server stop.
- **Economy & taxation:** `FiscalModel.Taxpayer` records `nextPeriodAt` so reopening a closed stall or residence resumes
  future billing cleanly without double-charging missed closed periods or shedding prior arrears; `CustodyService`
  withdrawals respect exact change/capacity and `MarketService` refunds partial failed purchases atomically.
- **Merges, war & politics:** `RealmService` migrates all 14 settlement-referenced sub-collections during settlement
  merges (including transfers, petitions, mind records, convoys, and expeditions); `WarService` records defeat
  casualties reliably; `GovernmentService` migrates capital and local office scopes across settlement merges, expires
  stale regencies safely, rejects invalid `REMOVE_OFFICE`/self-protectorate/even-council-tie states, and aligns
  petition approval permissions (`HONOR`/`PROPOSE`/`RECOGNIZE`); `ProtectionService` enforces a 24,000-tick proposal
  window with explicit `reject` and `withdraw` support.
- **Client UI, interactions & networking:** `InteractionNetwork` preserves optional `Kind.CHOICE` steps with skip
  support; `RealmTasks` scopes own-store/bill/muster targets accurately; `VillageLedgerScreen` fixes kingdom picker
  alignment, pagination, and click debounce; `HeraldryRenderer` falls back cleanly on missing external crests;
  `ClientState` falls back to non-atomic moves when filesystems reject atomic replace; packet handlers guard negative
  deltas, clean up per-player caches on disconnect, and keep rate limits side-effect free; `RealmViews` sends structured
  `Component` translations rather than server-rendered strings.

## 0.4.1 — 2026-12-04 (server performance)

Kingdoms now does much less of its work on the server thread, and none of its file writing. Nothing changes in
gameplay, saves, data packs or the add-on API; worlds from 0.4.0 load as they are.

- **No more lag spikes from saving.** Kingdoms' saved data is written in the background. Before, each world save could
  stop the server for hundreds of milliseconds while Kingdoms wrote its files, and longer on busy disks.
- **MCA: Crime no longer makes Kingdoms rewrite its records every second.** With MCA: Crime installed, Living Realms
  wrote its whole records file once a second whether anything had changed or not. This was the largest cost found.
- **Exploring, building and big old worlds are cheaper:** village discovery never reads unloaded chunks from disk,
  harvests owed to unloaded farms are applied without re-checking every chunk, resource surveys are spread over several
  turns, and long histories (ledger, owed world edits) are not re-encoded on every save.
- **No more freezes while chunks load:** discovery, resource surveys, harvests and construction no longer wait for a
  chunk that is still loading or generating (a "loaded" check in Minecraft is true before the chunk is ready); that
  work now happens once the chunk is ready.
- **Fixed:** a Living Realms change whose save failed after it had been prepared was kept instead of undone.
- **Fixed:** a villager dying during an uprising (or another major event without a sponsor) was not recorded, and the
  Living Realms death handling paused for five minutes.
- Operators can measure Kingdoms' own share of each tick with `/kingdoms maintenance perf start|report|stop`
  (off by default), and `/kingdoms realm status` shows writes waiting for the disk.

### Details

- **Background store writer** (`persistence/StoreWriter`): one thread writes every store file, in order per file; a
  waiting write is replaced by a newer one of the same file. Periodic saves return at once and re-mark the store dirty if
  the write fails. Commits that promise "on disk when this returns" still wait, behind any earlier write of their file.
  Saves that flush (`/save-all flush`, backup mods, the stop save) wait for every queued write (`FlushSaveMixin`), so
  backups hold current files. See [Save durability](docs/PACK_AUTHORS.md#save-durability-capacity-and-upgrades).
- **Living Realms scheduler:** a pass that changes the world queues its write; its world effects run once that write (or
  a later one) is on disk, usually a tick or two later. A failed write with nothing newer queued undoes the passes since
  the last save and drops their effects, as before. MCA: Crime receipts are read after every pass without forcing a write.
  Enrolment writes within 30 seconds instead of at once. Ledger entries and owed world edits are encoded once and reused
  (byte-for-byte the same file).
- **Rollback fix:** `RealmStore` captured its rollback point after encoding, so a write that failed after encoding kept
  the unsaved change in memory. It now restores the state from before the change.
- **World edits** owed to unloaded chunks are matched per dimension (the same X/Z in another dimension no longer applies
  them) and visited once per pass instead of once per loaded chunk per dimension.
- **Discovery:** village points of interest are read from loaded chunks only (`PoiManager.getInSquare` read unloaded
  columns from the region files and kept them in memory); clustering compares neighbours only (same groups); delayed
  rescans are kept by due time and wait for room instead of being dropped when the scan queue is full.
- **Site surveys** run at most 1,536 columns per settlement turn and find what a one-turn survey finds.
- **Chunks still loading:** `Level.hasChunk`/`isLoaded` are true once a chunk is scheduled to become full, and a read
  then parks the server thread until loading or generation finishes (seconds in new terrain). Automatic paths
  (discovery queue, POI reads, the structure detector, surveys, the world-edit journal and harvests, construction steps,
  immigration, Villager Workers jobs, justice cells, container custody) now use `settlement/LoadedChunks`
  (`getChunkNow`); a chunk still loading is re-queued or kept pending, never dropped.
- **Opt-in timing** (`perf/KingdomsTiming`, `-Dmcakingdoms.perf=true`): per-tick totals without double counting,
  per-section figures and work counters. Benchmark harness and fixtures: `tools/perf/` (`bench.py`, `report.py`).

## 0.4.0 — 2026-12-01 (Living Realms)

Settlements become living realms: rulers who govern on their own, people who need food and water, real production and
trade, published taxes with lawful collection, vassal charters, armies, a gate for major events and covert operations.

### Prospective taxation (read before upgrading)

- Registered residents and registered market stalls owe published taxes. Taxes run on a simulation clock while the
  server runs, **whether the player is online or not**; a stopped server adds nothing. Players who already had a
  recorded residence are registered at their first login after the upgrade with a notice, and their first period begins
  `fiscal.migrationGraceDays` (24) days later. Nothing from before 0.4.0 is ever charged. Visitors are never taxed.
- Unpaid bills escalate one interval at a time: grace, capped fines, collection, seizure of registered stores only,
  an arrest warrant (served by a real guard asking for surrender, never at login) and outlaw status in that realm.

### Added

- **Realms** with stable identities: settlements under an existing kingdom government join that kingdom's realm, and
  others become independent realms ([Living Realms](docs/LIVING_REALMS.md)). Native courts follow MCA family succession, with
  regencies for captive rulers. NPC rulers plan and publish their reasons.
- **Custody and money**: storehouses, strongboxes and market stalls hold exact items as mediated custody. Player moves
  use the 0.3.1 save-confirmed evidence protocol. Payments use exact change from a frozen currency descriptor (emeralds by
  default).
- **Economy**: 21 production chains on surveyed finite sites, worked by real residents with real inputs and tool wear;
  caravans that carry trade and tribute for real time; the production levy and trade tax.
- **People**: an MCA-backed person register, internal food and water needs when Townstead is absent, emigration,
  limited immigration, travel custody that never duplicates or loses a person, and **no deaths from deprivation**.
- **Construction**: 16 staged functional building plans (cottage in a generic version and six cultural variants, well,
  granary, armoury, lockup, barracks, watchtower, council house, stone crossing, road), plus founding expeditions.
- **Law**: the native civil-justice provider (warrants, cells, surrender, escape, outlawry), with appeals, installments
  and autopay.
- **Diplomacy**: vassal charters (negotiated or imposed), tribute from collected receipts, subsistence waivers,
  protection duties, breaches, release and independence.
- **Major-event gate**: battles, sieges, uprisings, imposed sovereignty changes and hostile covert acts wait for an
  affiliated player within 192 blocks, then continue after that player leaves. The Recruits claim-siege hook uses the
  same gate.
- **Armies, uprisings and covert operations**: rescue, sabotage, cargo theft, kidnapping and assassination.
- **Interface**: 36 Kingdom Tasks, `/kingdoms realm …`, four blocks and seven Book topics, in English, Spanish and
  Chinese.
- **Data**: the families under `data/<namespace>/mcakingdoms_realms/`; the example pack seeds *The Harbor League*.
- **API**: `dev.otectus.mcakingdoms.api.realms` (version 1), `RealmNewsEvent` and `PoliticalPartyRef.Polity`; the
  addon example gains `RealmsBridge`.

### Companion contracts

Each companion is optional, and each falls back to Kingdoms' own equivalent when it is absent or older. Server health
and `/kingdoms realm status` list the contract found for each. Details in
[companion compatibility](docs/COMPATIBILITY.md).

- **Custom Trade Currency 0.8.1**: new realms keep their treasuries in CTC's coins. A changed coin ladder becomes a new
  currency for new realms; existing realms keep theirs, so held coins never change value.
- **Numismatic Overhaul** (Reforged and Reforged Again, mod id `numismaticoverhaul`): new realms keep their treasuries in
  its gold, silver and bronze coins (10000, 100 and 1 bronze), as currency `numismaticoverhaul:coins`. `AUTO` picks it
  after a Custom Trade Currency descriptor; `economy.currencyProvider = NUMISMATIC_OVERHAUL` chooses it outright. Its
  purse and money bags stay its own.
- **Townstead** (public api.v1, validated 0.7.6, 0.8.0 and 0.8.1): Townstead keeps owning villagers' needs, and its
  village crisis shares feed realm welfare. Realms feed villagers in hunger crisis from relief and granary stores, once
  per villager per day; refused food goes back to the store. Villagers serving in an army, caravan, mission or building
  crew have their Townstead schedule paused and restored afterwards. A chain waits (`townstead_owns`) when an active
  Townstead order of the settlement already makes its output.
- **Villager Workers 2.1**: `/kingdoms realm workers assign|list|status|cancel`. A realm official lends one of their own
  workers to a production chain; that worker is then the order's only executor. Inputs go into its chests and outputs
  come out into the settlement's stores, and only goods confirmed by a world save count toward cycles and the levy.
- **Recruits 1.15.2**: officials lend their own soldiers to realm armies (`/kingdoms realm recruits lend|recall`).
  Recruits keeps commanding them; Kingdoms counts them in battle and records their deaths. **Recruits 1.16** (governor
  module `mcakingdoms:realm`): a Governor serving a realm official hires soldiers for that settlement's armies
  (`hire`), receives realm funding into its treasury (`fund`), reports to the realm, and a conquered claim is recorded
  as a loss. Overworld only. Recruits 1.16.0 is not released yet; it was tested on a build of its source.
- **MCA: Crime 0.8.2**: Crime's guards arrest players wanted for unpaid realm taxes, with no guard fine, and hold them
  for the realm's term. Kingdoms keeps one custody record per person, seizes realm money the detainee carries through
  its own save-confirmed custody, treats an escape as the warrant standing again, and asks Crime to release or cancel
  the warrant once the debt is paid. Kingdoms never edits Crime's wanted, case or jail records. Setting
  `law.crimeEnforcement`.
- **MCA Quests 1.9.1**: a realm job that asks for goods, accepted near a villager of its settlement, appears in the quest
  journal. Hand-overs go through MCA Quests and each is credited to the realm's stores once; turning the quest in pays the
  reward reserved in the treasury, and the journal shows the reward's state. Setting `law.questContracts`.
- **MCA Conversations 1.8.4**: "Who speaks for the realm here?" lets a player petition, ask for an audience, call in a
  favour or take a realm job by talking to the realm's people, all decided from the realm's records. A court's promise
  to decide and a player's promise to work are later judged kept or broken. API: `RealmConversationApi` (version 1).

### Other mods' settlements, Waystones, maps and quest packs

The integration update requested as 0.3.2 ships in this release. Every part is optional; details in
[Compatibility](docs/COMPATIBILITY.md#currency-quests-crime-conversations--external-settlements) and
[Waystones & Balm](docs/COMPATIBILITY.md#waystones--balm).

- **One settlement resolver** (`api.external`: `ExternalSettlementsApi`, `ExternalSettlementProvider`,
  `ExternalSettlement`, `ResolvedSettlement`): MCA: Kingdoms' own settlement first, then other mods' by provider priority.
  Waystone names, the Village Ledger, arrival banners, discovery and map markers all use it.
- **Millénaire** (tested with the Forge 1.20.1 port 9.1.1+mc1.20.1): villages keep Millénaire's names; a data-pack
  culture-to-kingdom mapping (`mcakingdoms_compat/millenaire_cultures/`, Japanese → Shimaguni and six more bundled) with a
  biome fallback; Ledger pages with culture, leaders and Millénaire reputation; a configurable arrival banner; an
  opt-in, capped, loop-proof reputation bridge in both directions. No settlement is recognized automatically inside a
  village and no development plot is allowed there.
- **MineColonies** (verified against 1.20.1-1.1.1318): colonies with their names, owners and officers, MineColonies' own
  claim check, kingdom pledges (*Pledge a colony*) or the owner's residence kingdom, and the same
  coexistence rules.
- **Waystones**: a name template (`{settlement}`, `{kingdom}`, `{biome}`), numbered or cardinal duplicates, a buffer
  outside borders, names from other mods' settlements, a backfill of random names the integration saw Waystones give
  before a settlement was recognized, a follow mode for settlement renames, merges and kingdom changes (stones a player
  renamed never follow), discovery on activation and travel, the reader's activated waystones on Ledger pages, and an
  optional travel rule for occupied or contested settlements (warn, surcharge or block). The naming store moves to schema 2.
- **Village Ledger**: *Other peoples' settlements* in the kingdom picker; waystone lines on settlement pages.
  Network protocol 8.
- **Maps**: discovered settlements of every source appear in their kingdom's colour on maps and in Map Atlases (Moonlight),
  on JourneyMap's map and minimap (marker overlays, nothing saved in the player's data) and in Antique Atlas 4 (Surveyor
  landmarks, per player). The Ledger's *Add as a waypoint* adds a JourneyMap waypoint, or opens Xaero's Minimap's own
  pre-filled "New Waypoint" screen. MCA: Quests is no longer needed for map markers.
- **Quest packs**: the `mcakingdoms:kingdoms_event` advancement trigger (settlement discovered, standing, office held,
  agreement signed) and hidden `mcakingdoms:integration/*` advancements, for FTB Quests and any mod that reads
  advancements.
- **Modded villages**: the `#mcakingdoms:settlement_structures` tag (optional entries for the village packs in the
  Runecraft RPG pack and those Improved Village Placement lists) and kingdom styles for them.
  Towns and Towers and CTOV villages are recognized and, where no biome rule answers, take a kingdom by their style.
- **Runic progression**: requirements on Runic Skills, Runic Gods and Runic Races now accept the Runecraft RPG pack's
  versions (2.4.2, 0.3.0, 1.7.3), each bound member checked against the installed jar.
- **Configuration**: section `compat` of `mcakingdoms-integrations-common.toml`, a master switch per integration plus its
  settings ([reference](docs/CONFIGURATION.md#compat--subsections-29-keys--live)). New store `mcakingdoms_external_settlements.dat`.
- **Operators**: `/kingdoms external status|list`, Server health lines for each provider, the culture mapping and
  skipped recognitions, and the Waystones settings in effect.

### Changed

- Registering a civic residence in an enrolled realm also registers you as a resident taxpayer; the review shows the
  dues first.
- A new store, `mcakingdoms_realms.dat`, and a new config, `mcakingdoms-realms-common.toml`.
- `mods.toml` accepts Recruits `[1.15.2,1.16.0]`, Villager Workers `[2.1.0,2.2)` (the adapter binds to 2.1.x) and MCA
  Quests `[1.6.5,1.9.1]`, all optional. The 0.3.x military bridge still binds only to Recruits 1.15.2.
- Validated with MCA Reborn 7.7.2 (latest, 2026-12-01): a packaged Forge server with MCA: Crime 0.8.2, MCA Quests 1.9.1,
  MCA Conversations 1.8.4, MCA Reputation 0.6.2, MCA: Mob Compatibility 0.3.2, Custom Trade Currency 0.8.1 and Numismatic
  Overhaul Reforged Again 2.0.1 starts, spawns MCA villagers and reports the contract of each installed companion. MCA
  Conversations 1.8.4 also fixes a startup crash on MCA 7.8.0-beta.1 (NeoForge 1.21.1) that its 1.21.1 port shares.

## 0.3.1 — unreleased

Recovery, lifecycle and interaction repairs from the 9 November 2026 review (AUD-01 to AUD-18), settlement names for
Waystones (WAY-01) and a clearer first session (UX-01). Update clients and servers together. Upgrade and downgrade steps
are in [Upgrade and recovery](docs/PACK_AUTHORS.md#upgrading-and-clean-removal); historical `0.3.1` test notes were recorded in `docs/testing/0.3.1/README.md`.

### Waystones

- With exactly Waystones 14.1.21 and Balm 7.3.44 installed, a normal waystone inside a recognized settlement takes the
  settlement's name the first time it needs one: a generated stone at its first activation, a newly placed unnamed stone
  before its settings screen opens. A clash gets a number, such as `Oakfield (2)`. Existing names, and every name a
  player chooses, are kept. Sharestones, warp plates and portstones are unchanged. Naming happens once; established
  stones are never renamed when a settlement is renamed or merged.
- A stone placed where a settlement is about to be recognized waits briefly (`waystones.pendingTicks`) and is named once
  the settlement is found, unless someone named it meanwhile. No chunk is loaded.
- On the tested Waystones jar, renames accepted in Waystones' settings screen are recorded, so the player's choice wins
  for good. Each name given is recorded before Waystones receives it and confirmed at the next save; after a crash,
  names are settled from what Waystones saved, never renumbered or applied twice.
- Kingdom Tasks *Why this waystone has its name* and *Name this waystone after the settlement*; Server health and
  `/kingdoms waystones status`; `/kingdoms waystones backfill [apply]` for existing worlds, which never touches a named
  stone. A Book topic in English, Spanish and Chinese. See [Waystones integration](docs/COMPATIBILITY.md#waystones--balm).

### Durability and recovery

- **Settlement identity** (AUD-01): a new settlement, a merge and a kingdom change are written at once, before any event,
  dependent record or message, and refused if the write fails. Other stores follow merges and kingdom changes through a
  durable identity outbox, retried at start and every minute until each store has its records. Server health lists what
  still waits.
- **Deliveries and refunds** (AUD-02): items moving between a player's inventory and a public work are journaled with a
  marker in the player's own saved data. They count at once and are confirmed by the player's next save; after a crash,
  each is settled from the saved copy Minecraft loaded. Nothing is taken or refunded twice.
- **Construction** (AUD-03 to AUD-05): each block is journaled before it is placed and counts as built only after world
  saves show it; after a crash, each journaled block is settled from the world. Every placement rechecks the settlement's
  consent, the approver's authority in the settlement's current kingdom, protected homes, claims and the block there. A
  changed block stops the work with a stated reason instead of being placed again. Only cells proved to be the work's
  count as its blocks, and block states are compared in full (only neighbour-derived shape properties are normalized).
  A resurvey never builds over a newly occupied cell. A rollback restores only blocks still exactly the work's, under
  every protection mod, and reads each restore back; changed, protected and unloaded cells are reported, and the
  rollback stays open while any cell waits.
- **Charters** (AUD-09): a charter is sealed in the ledger first; its delivery is confirmed by the player's next save.
  A charter that never reached a saved inventory can be put back onto a blank charter from the same record.
- **Disabled features** (AUD-08): stopping or cancelling a work, withdrawing consent, protecting a home, rolling back,
  claiming refunds, revoking charters and the dynasty's cleanup decisions (withdrawing a claim, resigning or revoking
  a title) stay available while their feature is off; only new activity is refused, with the reason.

### Development records

- **Merges and kingdom changes** (AUD-06): works, assets and goods follow the surviving settlement, and authority comes
  from the settlement's current kingdom. Merged goods beyond the cap are kept as overflow, never discarded.
- **Assets and retention** (AUD-07): what each completed work produces and earned is kept as a productive asset, apart
  from the history of works, so pruning history or removing a template changes no output or points. Development
  requests are issued by the server with their issue time; once an old receipt is dropped, a request issued before it
  is refused as expired instead of being applied again. A full works register now says so instead of reporting a save
  failure.
- The store moves to schema 2; a schema 1 file is read as it is and written back as schema 2 at its next change.

### Discovery, bounds and reloads

- **Discovery** (AUD-11): a village bed, bell or workstation placed or broken schedules a rescan of its chunk, so a
  settlement built in loaded chunks is recognized without reloading them. Players are swept in turn, and *Look for a
  settlement around me* asks for the loaded area now, at most once every 30 seconds. The queue is bounded (16,384
  chunks), deduplicated and fair between dimensions; requested scans go first.
- **Bounds** (AUD-12): settlement bounds are limited to 16,384 blocks a side before anything is allocated. A saved record
  beyond that is kept for repair and reported, not indexed by position; very large settlements are found without
  per-chunk index entries.
- **Townstead mappings** (AUD-13) are staged during a reload and published only when the reload succeeds; a failed
  reload keeps the previous mappings.

### Interaction

- **One capability model** (AUD-14): task availability, start-view features and summaries come from the same checks,
  and a check that cannot be answered shows as *unknown* with its reason instead of available or unavailable.
- **Reviews** (AUD-10): a review is stale only when a part it shows changed, and names that part; unrelated activity on
  the server no longer invalidates it. *Check this action* reads the live state of a waiting operation.
- **Townstead tasks** (AUD-15): village life, work and news are listed under Places, government and services under
  Government, and *Check a Townstead career* under Guilds. The career check offers Townstead's professions and skills by
  name, asks for a tier only for a profession, and says it cannot check right now, not "not qualified", when Townstead's
  answer is unavailable.
- **Pinned task** (AUD-16): a pinned task's status is cleared on disconnect, so another server never shows it.
- **First session** (UX-01): inside a settlement, the start view's second action follows what the server offers: its
  War Room where conflict is on, otherwise its village life when Townstead reads it, otherwise how it is developing.
  Outside one, it offers *Why not here?* and *Look for a settlement around me*, and says when a look at the area is
  already on its way. *Where you are* now comes before the introduction, so it shows without scrolling at large GUI
  scales.

### Documentation and testing

- Capacity, configuration, durability, upgrade, political usage, README and compatibility pages corrected to the
  implemented behaviour (AUD-17), with the matching Book and task text in English, Spanish and Chinese.
- `tools/test/run_gametests.py` uses the run directory Gradle actually uses, starts each run in a fresh directory with
  a pinned seed, and judges the result from that run's own log (AUD-18).

## 0.3.0 — unreleased

Reliability, recovery and documentation repairs from the 27 October 2026 review, plus two approved additions: verified
player residence registration, and optional political notices with office badges. Clients and servers must update
together: the main network channel is now protocol 7. Upgrade, downgrade and recovery steps are in
[Upgrade and recovery](docs/PACK_AUTHORS.md#upgrading-and-clean-removal). Historical finding dispositions were logged in
`docs/Completion-Ledger.md`.

### Dynasty, heraldry, MCA Capitals and development (audit handoff)

Everything here is off or inert on upgraded worlds until a leader, official or operator chooses it; see
[Upgrading](docs/PACK_AUTHORS.md#upgrading-and-clean-removal) and historical `docs/audit-implementation-status.md`.

- **Laws of succession** (new Succession tab on the Kingdom page, *Adopt a law of succession*). Every government
  starts with **Manual only**, the 0.2.0 behaviour. The other laws: the named heir, then children, grandchildren and
  siblings from MCA's family tree; equal primogeniture; council confirmation of the heir; elective monarchy, which
  leaves the throne to an election; or a data-pack law. A vacancy
  opens one succession that survives restarts. Adult NPC heirs are seated, player heirs accept or decline the crown, and
  minor heirs wait under a regency until their adulthood is verified. An elected ruler or elected successor is never
  replaced by lineage, and evidence that cannot be verified waits for review instead of being guessed.
- **The court**: ceremonial ranks that each kingdom names in its own style; claims to contest the order, be
  recognized in the ruling house or be restored after renouncing, decided by an official and kept; an explainable
  legitimacy reading that changes no authority; memorials, and a day of mourning shown on pages and darkened banners.
- **Physical heraldry**: kingdom banners, heraldic shields and court noticeboards that stand for the kingdom where they
  are placed; a seal press and kingdom charters. A charter is official only while the ledger holds what it proves,
  and reads as historical, revoked or unverified otherwise. It never grants authority by itself.
- **MCA Capitals**: each kingdom whose village is a governing Capitals capital has its crown governed by Capitals;
  its civic offices, agreements, guilds and honors continue here, and other kingdoms are unaffected. Capitals is only
  read. Operators review mappings with `/kingdoms capitals report|accept|release`.
- **Settlement development** (`development.mode`, **off** by default): public works funded with real deliveries,
  taken once and refunded if a work is cancelled; small works built block by block on a surveyed plot in settlements
  that allow it, never over protected land, beds, storage, doors, redstone or workstations, never loading a chunk, and
  with rollback; an optional abstract goods ledger with capped abstract trade that never creates or moves a real item.
  A Development tab, eleven Kingdom Tasks, and `/kingdoms development` and `/kingdoms economy` commands.
- **Book and screens**: six diagrams with localized descriptions; history filters by kind, date and visibility; pin one
  task to the top of the screen (with a key you can bind); the Ledger shows a known place's direction and a sketch of
  the known places around you. On a short screen the Kingdom page's nine tabs become one Section picker, so the record
  keeps its room.
- **Data packs**: succession laws, court ranks and development templates; `heraldry_secondary` and `heraldry_motto`
  kingdom metadata; `/kingdoms definitions diagnose|validate|explain`. The example pack shows each.
- **Stabilization**: the R3 siege fixture no longer rewrites config mid-run (20 consecutive packaged runs); a Recruits
  transfer's durability check now saves only the unit's chunk and Recruits' own files (p99 21 ms for 100 units, from
  hundreds of milliseconds); a provider matrix is logged at every start; every store uses one atomic save policy.

### Recruits: Living Villages integration

Optional, and active only with Recruits 1.15.2 and the audited Recruits: Living Villages 1.1.0 jar (checked by SHA-256).
Without it, or with another build, nothing changes and saved bridge records stay read-only. See
[Living Villages integration](docs/COMPATIBILITY.md#recruits--recruits-living-villages).

- **One settlement per village**: existing worlds are imported in bounded, resumable batches. A village inside an
  existing settlement is that settlement, keeping its id, name, kingdom and history; two possible settlements wait for an
  operator; nothing is matched by name. A player faction whose Ledger is not placed is a realm only.
- **Realms**: each Living Villages faction is a realm that keeps its id when its capital falls. Control and the
  recognized government are recorded separately, so a conquered village is occupied, not renamed or reassigned.
- **Wars**: Living Villages still fights them. Before it declares, besieges, starts a battle or lets its AI choose a
  target, one preflight applies MCA: Kingdoms' warfare switches, agreements, truces and protected capitals. A refused
  target is passed over. Each war is one durable conflict; conquest is acknowledged after the save that wrote it, and a
  war Living Villages forgets at a restart continues as an abstract siege.
- **Agreements between realms**: peace, ceasefire, alliance and cession, spoken for by a player-led realm's leader, a
  kingdom's ratifying officials through an explicit operator association, or an AI realm by a recorded policy. Living
  Villages' relation step cannot overturn an agreement in force.
- **Residents**: the people of integrated villages stay in the world when players leave, workers are promoted in place,
  and the people Living Villages would trim, turn away as strays or clean up are kept. With MCA Reborn, new residents are
  MCA people.
- **Construction**: Living Villages does not found a natural village or place a new building on another settlement's
  ground, a protected home or someone's standing bed, chest, furnace or other block entity (`protectExternalBuildings`).
- With MCA Reborn 7.7.x, new residents of integrated villages are MCA people too: MCA's villager factory is looked up
  under MCA 7.7's new package as well as 7.6's (before, they fell back to the provider's own villagers).
- Ordinary villages can be placed under Living Villages management deliberately, with construction held; supply
  deliveries; 23 Kingdom Tasks, a War Room section, a Ledger link, a Book chapter, and `/kingdoms livingvillages`.
- Server health and the provider matrix (`/kingdoms integrations`, the start-up log) report the integration. The Kingdom
  Tasks index now sends each distinct unavailability reason once, which keeps the larger catalogue well inside its
  payload budget.

### Townstead 0.8.0 integration

Optional. Townstead 0.8.0 is read through its public `api.v1`; Townstead 0.7.6 keeps working through its older facade,
and nothing changes without Townstead. Townstead is never written. See
[Townstead integration](docs/COMPATIBILITY.md#townstead-076-080-081).

- **One backend per session**, chosen at start (`v1`, `legacy`, `mca` or `none`), with every capability probed member by
  member and reported with its state and reason (`/kingdoms compat townstead status`, Server health). A capability
  whose Townstead system the world switched off reads `DISABLED` and recovers live when it is switched back on.
- **Buildings with completion**: Townstead's effective types, families and tiers, and MCA's own completion record. A
  new recognition or guild chapter needs a complete building, and the Development page names unfinished buildings
  without counting them; a recognized building that becomes incomplete suspends its institution
  (`BUILDING_INCOMPLETE`) and keeps its charter and history. Unloaded or unreadable
  villages mean "wait", never "removed", and nothing is rebound on its own. Townstead's change events refresh a
  settlement promptly; the bounded fair poll catches the rest.
- **Village life, Village work, Village news and Government and services** pages (Kingdom Tasks and the Village
  Ledger): residents and coverage, needs read honestly (switched-off needs left out, heat and cold both distress),
  spirit, culture, worksites and advisory storage counts, Townstead's village digest, and who governs each part of a
  settlement. Optional civic-aid suggestions point at existing tasks. The Blueprint header shows the local-government
  answer and links to Kingdom Tasks.
- **Who governs what**: one resolver per settlement and domain (crown, local government, guilds, names, arms). MCA
  Capitals' crown policy applies unchanged. Where both mods keep a local government, the conflict is reported and
  nothing is merged; operators preview and then adopt, release, clear or acknowledge with
  `/kingdoms compat townstead authority`. Decisions and restored-backup baselines live in
  `mcakingdoms_townstead.dat`. Political delegation is unavailable: Townstead 0.8.0 accepts no external government.
- **Careers**: data packs can make guild services require a Townstead profession at a tier, one of several professions,
  or a learned skill; *Check a Townstead career* explains a requirement. Qualification reads only.
- **Where a guild contact is**: with no contact in reach, a guild's requirements and page name this settlement's own
  contact, their distance, and what Townstead's hangouts or schedule say they are doing. Nobody is moved or woken.
- **Village news**: an institution recognized, an agreement concluded and a public work completed are told to Townstead's
  Chronicles once each, only with a player present, and never read back into rewards (`chronicleProjection`).
  `PublicWorkCompletedEvent` is posted after a public work is committed.
- **Data-driven mappings** under `data/<namespace>/mcakingdoms_townstead/` (institutions, careers, culture hints,
  suggestions, livery, Chronicle triggers, reactions), validated per file and against the installed Townstead after each
  reload. An opt-in heraldry fallback paints only plain guard shields (`heraldryFallback`, off by default).
- One adulthood rule for officeholders, guild contacts and dynasty checks (Townstead's life stage, else MCA's age state,
  else vanilla's baby flag).
- The Townstead civic header channel is protocol 2: clients and servers must update together.
- 14 new `TownsteadCapability` constants (appended), `TownsteadCapabilityState`, building evidence and availability,
  village-life, needs and career views, `systemEnabled`, the detailed `TownsteadBuildingsChangedEvent` states,
  `InstitutionView.Status.BUILDING_INCOMPLETE` and three Townstead `ProgressionPredicate` kinds. The API jar still
  contains no Townstead types; the compile-only Townstead `api.v1` jar is built from Townstead's tagged source, pinned by
  SHA-256 and checked member by member against the published 0.8.0 jar.
- Book of Kingdoms topic **Townstead villages**; 13 Kingdom Tasks; English, Spanish and Simplified Chinese throughout.

### New for players

- **Register my residence** and **Move my residence** in Kingdom Tasks (and `/kingdoms residence status|register|move`).
  The server verifies its own evidence: your respawn point set by sleeping in a bed, in a loaded chunk, inside a
  recognized settlement, while you stand there. Client coordinates, the world spawn, discovery and passing through are
  never proof. The review shows the current record, the evidence, the origin rule and any wait, and names the reason
  and the next step for any condition that is not met. A move waits
  `residenceMoveCooldown` (24,000 ticks of server time by default). Registering the settlement you already have does
  nothing. Residence grants no office, land, NPC home, guild membership or war duty, and an open election is never
  rewritten. A fresh survival player can now register and found their kingdom's first government without an operator.
- **Political notices** (optional, off until each player turns them on under Settings → Politics). Foundings,
  accessions, vacancies and a memorial for a confirmed death come from the committed political record, once each, in
  neutral words that keep each constitution's own titles. Private mandates and proposals are never announced. A local
  office is announced only to players who know its settlement. They appear as a chat line, optionally with a silent
  banner.
- **Office badges**: a small line above public office holders near you, for example "♛ Leader of Serenum", with "+N"
  for further offices. Badges are sent only for entities your client tracks and cleared on dismissal, succession,
  unload, dimension change and disconnect. Names, custom names, skins and equipment are never changed. Person pickers
  and the council list name offices too. Server health notes that Townstead offers no political narrative bridge, so
  notices present this mod's own record.
- Kingdom Tasks results are now truthful. A pending, refused or unconfirmed operation is no longer shown as done, and
  **Check this action** reads the owner's current state without sending the action again (warfare, recruit transfers,
  world events, the evolving world and government).
- Inspect and cancel tasks stay reachable when the feature that creates those records is switched off. Native verify and
  restore tasks need only their provider.
- A recruit transfer offer that nobody acts on now expires after its deadline. Both players are told, nothing native
  changes, and the recruit is free to be offered again.
- The Book's kingdom gallery stops after three attempts and offers **Try again** instead of retrying on every frame. It
  refreshes once when the server reports a change: your own discovery, or a definition reload.
- Election, regency, transition and civic results arrive as translation keys and show in your language.
- A task without questions (such as Register my residence) no longer shows an empty "Your choices" heading or an
  "Edit an answer" hint on its review.
- New Book topics: *Register your residence*, *Political notices and office badges*, and, for operators, *Capacity and
  record maintenance*. Existing topics on residence, transfers, server health and saves were updated in all three
  languages.
- The Chinese text uses one term each for guilds (行会), settlements (聚居地), opportunities (机会), recruits (新兵) and
  transfers (移交) throughout the Book and the interface.

### Saves and recovery

- A player's civic identity survives death and returning from the End (`PlayerEvent.Clone`). Only Kingdoms' own key is
  copied.
- The settlement store is validated as a whole: records, ids, bounds, redirects (cycles, dangling targets, live
  sources) and external references. A file this version cannot read completely is refused and the server stops, with
  the file left exactly as it was. Previously such a load could start over and overwrite the save.
- A failed Ultima Kingdoms carry-over now stops the world before any store exists, instead of starting that store
  empty. Successful copies are kept and resumed. `world/data/mcakingdoms_migration_report.txt` lists each step.
- Evolving-world announcements are sent only after the opportunity is saved.

### Fairness and scale

- Political deadlines (agreements, petitions, elections and regencies) are maintained per domain, ordered by deadline
  and bounded per pass. One busy domain can no longer starve the others.
- Evolving-world activity is credited from players' actual presence, not from consecutive samples, so eight populated
  regions all advance under a budget of four. Digests go oldest first.
- Settlement pages reuse one sorted snapshot per change: 25,000 settlements page in about 35 ms instead of about 10 s.
  Ledger search totals count every match you can see.
- Political and civic reviews are voided only by changes to the records, governments, definitions and authority they
  name.

### Operators

- **Capacity**: Server health and `/kingdoms maintenance capacity` show how full every bounded record collection is,
  with what relieves it. Finished recruit transfers and opportunities can be archived to
  `<world>/mcakingdoms_archive/` with `/kingdoms maintenance compact transfers|opportunities`, a dry run until
  `apply`. Archives are written before anything leaves the store. Used evidence is never compacted, and nothing is
  deleted automatically. See [Capacity and record maintenance](docs/PACK_AUTHORS.md#capacity--compaction).
- **MCA Quests contract**: Server health reports whether paid workshop jobs can complete: `available`,
  `legacy_consumer_contract`, `foreign_consumer_namespace` or `missing_institutional_methods`. A provider without the
  `mcakingdoms` institutional consumer is refused before any offer, not after payment.
- New settings: `civicIdentity.playerRegistration`, `civicIdentity.residenceMoveCooldown`, `politics.politicalNotices` and
  `politics.officeBadges` (common); `politics.notices`, `politics.officeBadges` and `politics.officeBadgeDistance` (client).
  See the [configuration reference](docs/CONFIGURATION.md).

### Compatibility and tooling

- The README's compatibility table separates the metadata range, the validated jar and the public source.
  `tools/test/companions.json` records the exact companion jars used for acceptance, by SHA-256, and
  `tools/test/verify_companions.py --pack` checks an instance against it. The public MCA Quests 1.7.1 source does not
  carry the institutional consumer that paid workshop jobs need; the validated pack jar was built from unreleased work.
- Acceptance and client scripts read their prerequisites from `MCAKINGDOMS_*` environment variables or an ignored
  `tools/test/local-environment.json` (`python3 tools/test/environment.py` reports them). They no longer use paths from
  the maintainer's machine. Historical provider-patch verification moved to `tools/history/`.
- The R3 acceptance fixture sets `militaryActions = false` before launch and asserts the native siege flag at once,
  instead of toggling the setting mid-run.
- `tools/test/companions.json` lists Recruits: Living Villages 1.1.0 by SHA-256, and `verify_companions.py` reads a
  `modId` followed by a TOML comment. The packaged `lv` phases of `tools/test/integration_runtime.py` cover the
  integration, its restart, removal, reinstallation, a future-schema store and the refusal of an unaudited jar.
- `companions.json` records Townstead 0.8.0 and MCA 7.7.1-beta.5 by SHA-256 and certifies the Townstead 0.8.0 tuple. The
  packaged `townstead` phase covers the 0.8.0 tuple (live switches, completion, authority, one Chronicle story, the
  example data pack), its restart, a boot without Townstead and the restored install, and runs on 0.7.6, MCA alone and
  no companion. Townstead 0.8.0 beside MCA 7.6.26 is refused by Forge, as Townstead's own metadata requires.
- The pack phases also pass on MCA Reborn 7.7.1-beta.5 with Townstead 0.8.0, and MCA Capitals 1.3.7 (which needs MCA
  7.7.1) passes the packaged `capitals` phase there; it was checked by class inspection only before. Acceptance fixtures
  find MCA's package under 7.6 or 7.7, give recognized buildings the blocks MCA's completion counts, and define the
  `workshop` building type, which no MCA or Townstead release defines.

### Documentation

- New: historical `docs/Completion-Ledger.md`, [capacity and record maintenance](docs/PACK_AUTHORS.md#capacity--compaction),
  and the [upgrade and recovery guide](docs/PACK_AUTHORS.md#upgrading-and-clean-removal).
- New: [Living Villages integration](docs/COMPATIBILITY.md#recruits--recruits-living-villages), and the `[livingVillages]` settings in the
  configuration reference.
- New: [Townstead integration](docs/COMPATIBILITY.md#townstead-076-080-081) (ownership, tested tuples, operator recovery,
  API limits) and the Townstead settings and mapping formats in [Configuration](docs/CONFIGURATION.md) and [Pack Authors](docs/PACK_AUTHORS.md).
- README, CurseForge text, configuration reference, compatibility table and MODMAP updated together. Historical reviews
  and audits are labelled as such.

### Known limitations

- Collections other than transfers and opportunities still refuse new records at their bound. Their offline procedure
  is documented; reference-aware compaction is future work.
- Old-name runtime aliases remain until the companion contract is published and tested.
- MCA Capitals is read only: delegating crown actions to Capitals waits for a public mutation API.
- Townstead: political delegation, a shared rename, a heraldry provider, actorless or idempotent Chronicle events, and
  procurement, storage or career-reward transactions all wait for Townstead contracts (see the
  upstream Townstead contracts). Until then conflicts are resolved by operator decisions
  on the MCA: Kingdoms side, names are shown side by side, and no reward or payment comes from Townstead data.
- Living Villages: Overworld only, as the provider. Its live battle does not survive a restart (the war continues as an
  abstract siege). Resident protection needs the production runtime. Living Villages 1.1.0 has no adoption API and no
  food shortage, so adoption creates the provider record directly and supplies are its currency and materials. Its own
  map markers still go to every player, and road grading between its own buildings is not checked.
- Not included: a JEI recipe hand-off, a Map Atlases link, physical caravans, inter-house mediation and the optional
  funeral contract (recorded historically in `docs/audit-implementation-status.md`).

## 0.2.0 — unreleased

Usability, navigation, localization and GUI improvements across the Book of Kingdoms, Village Ledger, Kingdom Tasks,
Guilds, government pages and War Room, including both usability implementation passes and the manuscript book overhaul.

### GUI and accessibility

- War Room, Guilds, every kingdom-management tab and Settings now use the same bounded manuscript folios, ivory paper,
  dark ink, leather controls, white labels, selected states and gilt focus cues as the books and Kingdom Tasks. Settings
  sliders, cycle controls and history-clear confirmation match too. The embedded Blueprint header, heraldry frames and
  settlement arrival banner use compact parchment plaques; arrival positioning and fade timing are preserved.
- Compact kingdom records keep mouse-wheel scrolling inside the detail pane when the pointer is over it, so reading
  a long record does not accidentally page the record list.
- Book, Ledger and Tasks gain quieter ivory parchment, distinct crimson/green/walnut bindings, high-contrast leather
  controls with white text, recessed inputs, clear selected/disabled/focus states and visible scrollbar grips. Each has
  its own framed illustration: the royal landscape, a riverside settlement or a guild workshop courtyard. Clipped button
  labels retain full tooltips; the Book banner preserves the illustration's proportions.
- The Ledger kingdom picker pages through every known kingdom at compact GUI sizes, and its settlement index shows
  where the visible rows sit within the current server page.
- Kingdom Tasks shares the Book and Ledger's parchment, leather binding, gilt dividers, ink headings and white controls.
  Its start page separates suggestions from favourite/recent tasks on wide screens and uses one scrollable column in
  compact windows. The catalogue, categories, record choices, text forms, edits, reviews, results, errors and Getting started
  use the same theme. Ctrl+F focuses search or the current input; long hints are clipped with an ellipsis and a full tooltip.
- Operational screens use vanilla Minecraft widgets, tooltips, narration, keyboard focus and scrolling. Task and record
  layouts provide labelled fields, contextual Help, clear empty states and controls for content beyond the first page.
  All Kingdoms-owned screens share the reusable manuscript theme while retaining native control and narration behavior.
- Book layouts adapt to GUI scale and resolution without shrinking the Minecraft font. Tab/Shift+Tab reach controls and
  article links, Enter/Space activate them, and mouse scrolling, scrollbar dragging and keyboard navigation remain available.
  Recipes, diagrams, requirements and kingdom heraldry have text equivalents for narration.

### Manuscript books

- The Book of Kingdoms and Village Ledger share textured parchment, leather bindings, page edges, gilt corners,
  ink typography, illustrated openings and original item sprites. Wide layouts show facing leaves; compact layouts
  preserve normal-size Minecraft text on a single leaf.
- The Book adds chapter ribbons, a bookmark ribbon, separate reading-page and topic controls, page-turn sounds,
  Ctrl+F search and Alt+Left history. Following a cross-reference switches to its chapter; Back restores its origin.
- The Ledger keeps its index beside the selected record, with illustrated field notes before a settlement is selected.
- Guild service, government founding, world evolution and military declarations gain localized flow illustrations.
  Live crafting grids remain server-driven, with full recipe narration and less redundant prose on the page.
- Book input text, search placeholders and button labels use white text with Minecraft shadows.
- Both item icons are angled closed books with visible parchment edges: a crimson chronicle with a gold crown and
  red bookmark, and a green ledger with a brass compass and leather strap. The transparent sprites stay at Minecraft's
  native 16-pixel item resolution.
- Shared components, asset provenance and runtime evidence (see `Book-Interface-Design` archive notes).

### Usability

Two usability passes: U1–U11 (2026-10-23/24) and the visual guidebook plan UX-01–UX-12
([MCAKingdoms_Usability_Implementation_Plan.md](docs/history/MCAKingdoms_Usability_Implementation_Plan.md), 2026-10-26). Per-package
record and validation archived in `docs/Usability-Implementation-Record.md`.

**Players: the Book, Kingdom Tasks and the screens (2026-10-26)**

- The Book of Kingdoms draws both crafting recipes as grids from the connected server's current recipes, with
  quantities, the station (inventory grid or crafting table), accepted alternatives and a text version for the
  narrator. A data pack that changes or removes a recipe shows as changed, or as unavailable on this server, once
  `/reload` finishes, even with the Book open.
- Book topics use numbered steps with links, labelled tips, requirements and consequences, comparison columns,
  diagrams of agreement and recruit-transfer stages, and a gallery of the connected server's kingdoms. New topics:
  *Two books, two purposes*, *Craft the Book of Kingdoms*, *Craft the Village Ledger*, *Kingdom Tasks, step by step*
  and *Kingdom, government and control* (70 topics in each bundled language). Text naming the Kingdom Tasks key shows
  the key actually bound.
- The Book has Back (to the same reading position), Home, Previous and Next topic, bookmarks and recent topics under
  Saved, a "Topic N of M" line, search ranked by title, keywords, summary and text, command references folded on
  player topics, links reachable with Tab and Enter, and a Contents / Article switch in narrow windows.
- Kingdom Tasks opens on a start view: where you are, up to three suggested next steps (a consent or signature waiting
  for you, an open vote, the settlement here, a nearby guild contact), favourite and recent tasks, and this server's
  features. **Categories…** groups tasks as Places, Guilds and jobs, Government, Exploration, Conflict, World events
  and Help; goal phrases such as "paid work", "make peace", "become ruler" and "where am I" find their tasks; tasks
  this server has turned off are marked in the list.
- Tasks list their conditions before you start — guild thresholds for members and independents, contact range,
  the responsibility an action needs in a kingdom, a shared transfer destination, each requirement of resident
  founding — as ✓ Ready, ✗ Needed or ? Could not check. The confirm button names the action ("Join Lamplighters",
  "Send agreement proposal", "Confirm troop transfer"); its result says Done, Waiting, Not done (with the reason) or
  Not confirmed, and offers Check this action, the same task again and related tasks. A read-only task simply shows what
  it read, with Read again. Error pages can copy support details to the clipboard.
- The Village Ledger searches known settlements by name or former name, sorts by name or distance, filters by kingdom
  from a heraldry picker, keeps the selected settlement by identity when the list refreshes (and says so when a rename,
  merge or filter removes it), and shows details with links to the settlement's government, guilds, War Room and tasks.
- The Guilds screen shows membership, standing and rank progress, every service with its member and independent
  requirements, the nearest contact, guild jobs and recent service. Joining, leaving and using a service open the
  reviewed Kingdom Tasks steps instead of acting at once.
- Kingdom pages open with the kingdom's state, leader, capital, regency, open elections and your responsibilities;
  records are labelled fields with their own actions (sign, review, revalidate), history rows are dated, and each tab
  has an empty state and a Help topic. The War Room separates control, campaigns, orders and civilian work, and marks
  each action this server cannot run, such as military actions without Recruits, before you open it.
- An **MCA: Kingdoms settings** screen (Kingdom Tasks → Settings, or Mods → Config) sets the entry title with a live
  preview, what the Tasks key opens, the start view introduction and recipe animation, and clears bookmarks and history.
- The welcome message and advancement name the Kingdom Tasks key as bound.

**Players: earlier usability work (U1–U11)**

- Kingdom Tasks has a **Getting started** panel: three read-only first steps (Read this settlement, Your known settlements,
  Read a kingdom), both recipes, what MCA Reborn adds, why guild jobs need MCA Quests content, how reviews work, and a
  Controls shortcut. The Kingdom Tasks key (K by default) has its own MCA: Kingdoms category in Controls.
- The Village Ledger recipe appears in the recipe book once a book or compass is held, like the Book of Kingdoms.
- Search matches every word in any order, ignores case and accents, and knows a few synonyms (village / settlement /
  town, in three languages). The task list is searched in the player's own language, resource packs included. Empty
  results say whether nothing matched the search or nothing is available, and offer Clear; focus and page are kept
  across selections and refreshes.
- Forms show bounds and units before you type (settlement radius 16–512 blocks), number their steps, keep a rejected
  entry for correction, and keep earlier answers when you go Back. Reviews offer **Edit** for each answer; answers
  that depend on an edited one are asked again, and the old review can no longer be applied.
- An unavailable feature says why — turned off, a companion mod missing or unsupported, content missing, a requirement
  not met, changed meanwhile, a participant offline, a result pending, saved data read-only — and what to do.
  **What is available here?** lists the server's features and your own access. Chat notices name the exact task
  that reviews them.
- **Resident founding works**: with `politics.openFounding` on (the default), a player whose recorded civic residence
  is in an ungoverned kingdom can found its first government from Kingdom Tasks or `/kingdoms politics bootstrap`, with
  their residence as capital and themselves as leader. **Check whether you can found a government** explains each case.
- Book links open tasks the reader can use; a topic about an operator task offers a related player task or says it is
  for operators. The entry title waits while a screen or F1 hides it and is dropped after leaving the settlement or
  changing dimension.
- Spanish and Simplified Chinese now cover every task title, help text and field, choice and enum labels, political
  rows and history, War Room lines, notices, capability explanations, and all 70 Book of Kingdoms topics.

**Operators**

- **Server health** (task and `/kingdoms health`): switches, providers and bound capabilities, saved-data writability,
  the last reload, this start's Ultima migration (copied / skipped / failed), and reconciliation work queued and done.
- A definition reload reports each domain as accepted or rejected, names the file, field, found value and expected form,
  and says which domains kept their previous definitions. A rejection is no longer reported as success.
- **Reconcile nearby village records** task; the merge review shows the kept and retired records, locks, what moves and
  what blocks it; assignment evidence shows the structure identity. `/kingdoms help [topic]` prints command syntax.
- `kingdomGating.unknownKingdomPolicy` now applies to MCA: Kingdoms' data pack gates and MCA Quests conditions that omit
  `when_unknown`; it was documented but never read. `cacheBySettlementRevision` and `settlementReassignmentPolicy` are
  documented as reserved and informational. Every config key has a comment; Forge refreshes comment text in existing
  files on the next start, and no value changes.

**Modpack creators, datapack authors and addon developers**

- README: first-session route, guides by audience, one compatibility table, an upgrade runbook. New
  [configuration reference](docs/CONFIGURATION.md) with peaceful and warfare [presets](docs/presets/README.md),
  [datapack reference](docs/PACK_AUTHORS.md) with a tested [example pack](examples/datapack/README.md) and
  invalid variants, [addon API guide](docs/PACK_AUTHORS.md#addon-java-api-mcakingdoms-version-apijar) with an [example](examples/addon/README.md) compiled by
  `check`, and `KingdomsService` contracts in Javadoc.

**Fixed**

- The Book said a village cluster needs three points of interest (five), evolution regions had to be chosen one by one
  (eligible automatically unless paused) and only operators could found governments, and it named tasks that had been
  renamed. The R1 design record gave the contact range as 2–16 blocks (2–32). The CurseForge page gave the MCA range as
  an exact version and omitted the Book recipe and Kingdom Tasks.
- *Browse paid workshop jobs* said MCA: Crime was optional; the service requires its legality check and MCA Quests.
- Text answers prefilled by another screen were dropped, and Back erased the previous answer.
- Joining or leaving a guild in Kingdom Tasks was refused as "changed since your review" whenever any other player
  joined or left a guild in the meantime; the review now depends only on your own memberships and the guilds defined.
- Synonyms no longer match inside other words ("job" found "Request neutral resource access" through "quest").
- Guild commission refusals shared one message for several causes; each cause now has its own.
- More than 300 task strings, most of them political, had no language entries; agreement clauses, guild progress, campaign,
  accord and deployment choices, and the evolving-world digest were English-only.

**Compatibility**

- Network protocols: main channel 6, `interactions` 4, `civic` 4, `politics` 4, `war_room` 4. Client and server must
  run this build. The `civic` channel is read-only; guild actions go through Kingdom Tasks.
- Book of Kingdoms resource packs in the old format (schema 1, `body` paragraphs) still load. Schema 2 adds typed
  blocks; the [pack author reference](docs/PACK_AUTHORS.md#resource-pack-customization-assets) documents both.
- `mcakingdoms-client.toml` gains `onboarding.showIntro`, `tasks.openTo` and `guide.reducedMotion`; bookmarks,
  favourites and recent topics and tasks are kept in `config/mcakingdoms-client-state.json` on each client.
- Saves, data pack schema 1, server config keys and values, and public API signatures are unchanged (the API gained
  Javadoc).

## 0.1.1

Implementation of findings from historical audit notes (`MCAKingdoms-Audit`), and of the
2026-10-01 review ([REVIEW.md](docs/history/REVIEW.md), historical remediation plan).

### Renamed

- Ultima Kingdoms is now **MCA: Kingdoms**: mod id `mcakingdoms`, package `dev.otectus.mcakingdoms`,
  commands under `/kingdoms`, config files `mcakingdoms-*.toml`, saved data `mcakingdoms_*`.
- A world and configuration from Ultima Kingdoms carry over automatically (README, "Upgrading from Ultima
  Kingdoms"): saved-data files are copied with their `ultima_kingdoms:` ids rewritten, config files are
  copied to their new names, a villager's civic identity moves to its new key when first observed, the
  welcome flag is honoured, Book of Kingdoms and Village Ledger items are remapped, and old slugs still
  resolve. Old files are never changed or deleted. Advancement, recipe-book and statistics progress under
  the old namespace is not migrated. A user-written explanation that happens to contain `ultima_kingdoms:`
  inside saved data is rewritten too.
- The companions bind the new id from MCA: Quests 1.7.1, MCA: Reputation 0.6.1, MCA: Conversations 1.8.0
  and MCA: Crime 0.7.5, and recognise the old Ultima Kingdoms jar for one release. Older companion builds
  cannot see this mod: their Kingdoms integrations stay off without errors.
- The completion-receipt consumer is the one MCA: Quests names (`McaQuestsApi.institutionalCompletionConsumer()`,
  `mcakingdoms:regional_civic_network`), so the two mods cannot disagree on it again; MCA: Quests migrates
  receipts addressed to the pre-rename id.

### Changed

- Kingdoms menus now use Minecraft's native scrolling text fields and standard 20-pixel task
  buttons, with full task descriptions in vanilla tooltips and narration. The ledger has a
  standard Done button and scrollable settlement details; political Previous/Next controls
  also reach records that do not fit on the current screen. The entry banner uses the vanilla
  advancement-toast texture and unscaled text, retaining heraldry, timing, position and visit rules.
  Existing actions, translations and server protocols are preserved. See the
  [Kingdom Tasks, Books, and Blocks](docs/KINGDOM_TASKS_AND_BOOKS.md) and historical GUI audit notes.

- The optional companion ranges in `gradle.properties` are lower bounds only: `mcaquests [1.6.5,)`,
  `mcacrime [0.7.5,)`, `mcareputation [0.6.0,)`, and Townstead `[0.7.6,0.9)` to match MCA: Quests
  (0.8 adds `api.v1`; 0.9 has not been seen). Forge enforces an optional range when the mod is
  present, so the old upper bounds would have refused to launch with the next Crime, Reputation or
  Townstead release even though every one of those bridges already fails closed on API drift.
  Recruits is `[1.15.2,)` on the same grounds: the integration is audited for exactly 1.15.2, and that is
  enforced at runtime rather than by refusing to launch. `RecruitsMixinPlugin` applies the Recruits
  mixins only to 1.15.2 and every Recruits adapter refuses any other version, so a newer Recruits now
  launches with the integration off and one warning naming the installed version.
  `ModsTomlRangesTest` fails the build if an optional dependency is pinned to one exact version.

### Fixed

- Only villagers and entities tagged `mcakingdoms:civic_residents` receive automatic civic residence; hostile mobs and livestock no longer become residents.
- Recruit transfer confirmation flushes entity and overworld data instead of saving every dimension, and repeated verification is throttled.
- Political request receipts expire after a game day and are pruned during deadline maintenance, so the receipt store no longer fills permanently.
- Kingdom Tasks results name people and places instead of printing identifiers, and the protocol no longer rewrites result text by pattern matching.
- An elected successor or leader cannot be displaced by appointment authority; election winners are recorded as elected mandates.
- Evolving-world scenarios find institutions beyond the first page; withdrawing a non-receipt contribution allows contributing again.
- Campaign declaration and accord signature report a pending native application instead of an error after the record was committed; withdrawal restores the relation that stood before the declaration.
- The ledger and settlement selectors explain when settlement discovery is read-only; an unwritable discovery file no longer stops the server.
- Village point-of-interest clusters are grouped by proximity, but that alone did not stop a large village, or one on
  high ground, from registering as several settlements with their own names and kingdoms. The village identity
  changes below do.
- The legacy government screen channel is read-only; all mutations go through reviewed Kingdom Tasks. Its
  query no longer carries a request at all (politics channel protocol 2).
- Townstead is optional for the civic network: building evidence falls back to MCA's own village buildings
  when Townstead is absent, so chapters, workshop contacts and institution recognition work with MCA alone.
- Political NPC evidence and institution recognition no longer require exactly Townstead 0.7.6: they need
  the Townstead capabilities they read, probed member by member, so a Townstead release inside
  `[0.7.6,0.9)` that keeps those members works. Start-up warns when the installed Townstead is not the
  validated one.
- Organization lifecycle results, progression reasons, scoped-contract refusals, the evolving contract kinds
  and the MCA: Quests condition description have English text instead of raw keys. `LangCoverageTest`
  fails the build when a named key has none.
- Honor petitions grant the honor the kingdom definition names (`petition_honor` metadata) instead of a
  fixed table, so datapack kingdoms award their own.
- The commission petition, which every submission refused, is removed; paid commissions are reached through
  recognized workshops. The overview page reports the providers' actual status instead of a fixed line.
- Guild and contract contacts share one distance, `contactRange` (now up to 32 blocks): Kingdom Tasks lists
  only contacts within it, and contract offers, acceptance and turn-in check the same value.
- Kingdom Tasks explains a mistyped number or a stale choice in words, and an unexpected failure no longer
  shows Java exception text.
- World evolution no longer writes its save on every evaluation when only the schedule moved.
- Development runs apply the mixin config (`-mixin.config`), which Forge 47 otherwise reads only from the
  packaged jar's manifest.

### Changed

- The settlement-entry title appears only the first time a player enters each settlement. Setting the client option `entryOverlay.firstVisitOnly` (default `true`) to `false` shows it on every entry again, and `entryOverlay.enabled` still turns it off. The server records each player's visits in `mcakingdoms_knowledge.dat`, apart from discovery, so being introduced to a settlement does not use up its title; a world from an earlier build shows each title once more. The main channel is version 5.
- Kingdom Tasks text is translatable (`task.mcakingdoms.*`, `interaction.mcakingdoms.*` keys with English fallbacks); the interactions protocol is version 2.
- Non-consequential tasks run as soon as their fields are complete; opening screens prefill the settlement they show; list rows show two lines; results offer "Same task again" and "Related tasks".
- Constitutional transition rules may choose a council-only or council-plus-residents electorate.
- Declaring a campaign, signing an accord and fulfilling or refusing a protectorate obligation adjust the actor's standing with the affected kingdom.
- Counterparts receive a chat notice when a campaign, accord, election, transfer, drama or protectorate awaits them, and new opportunities are announced to the government.
- A kingdom's own government may map and bind its native claims; a capital resident may found the first government (`politics.openFounding`); governed settlements are evolution regions by default (`autoEligibleRegions`).
- Every `/kingdoms-<domain>` command root is also available as `/kingdoms <domain>`.
- First login shows a welcome line and the Book of Kingdoms opens the task each topic describes.

### Village identity

- One generated village is one settlement. Every detector resolves to the village's structure start: a
  point-of-interest cluster, an MCA village or a manual registration inside a village's footprint (its structure box
  plus `structureMergeMargin`, default 48 blocks) belongs to that village, whichever is found first. Neighbouring
  villages stay distinct by their starts.
- Settlement records an earlier build split from one village are merged into it: as their chunks are scanned, once at
  server start (`reconcileOnStartup`, reading at most `reconcileStartupChunkBudget` unloaded chunks), and with
  `/kingdoms village reconcile [radiusChunks]`. The record holding the structure start survives, else the highest
  detection rank, else the oldest. A locked name or kingdom on a merged record carries over to an unlocked survivor;
  otherwise the survivor keeps its own and the other names stay searchable as aliases. Old ids resolve to the survivor.
  A merge that politics or warfare refuses is logged once, with the command to run once the conflict is resolved, and
  not retried until the server restarts. The start-up pass and the command each log one summary line; a scan logs one
  only when it merges or meets a new refusal.
- A merged fragment's residents now belong to the survivor's kingdom, which is the point of one village, one kingdom.
  Their recorded origin kingdom and any faction standing are not rewritten.
- Discovery and first-visit records of merged fragments fold into the survivor, so nobody sees a second first-visit
  title for one village. Campaigns, accords, sovereign decisions (where both had one, the survivor's stands), civilian
  contracts, notices, binding history, evolution regions, scenarios and cooldowns, protectorate pacts and obligations,
  dramas, civic chapter sites, appointments, introductions and route ends move to the survivor, and settlement ids
  saved before the merge resolve to it through the redirects. Townstead binding ids are recomputed for the survivor; a
  binding saved before the merge still resolves.
- A merge now takes the union of both settlements' bounds, up to eight times `defaultSettlementRadius` across.
- Point-of-interest detection measures distance horizontally, reads only points in loaded chunks, and gives a cluster
  bounds that follow its extent (16 blocks beyond its outermost points, at least 32 from its centre) instead of a fixed
  square. A cluster is considered only with `poiMinimumCount` points (default now 5), a bed or bell among them
  (`poiRequireHomeOrMeeting`) and a mean height no more than 24 blocks below the surface (`poiSurfaceOnly`). An
  existing config file keeps the value it already holds (the Ultima pack's holds 3); set 5 to apply the new default.
  Underground point-of-interest settlements recorded by earlier builds are not removed.
- New settlement discovery keys: `villageIdentity` (`SPATIAL` restores distance and overlap matching without merging,
  for troubleshooting), `structureMergeMargin`, `autoReconcile`, `reconcileOnStartup`, `reconcileStartupChunkBudget`,
  `reconcileChunkReadsPerTick`, `villageStructureTags`, `poiLinkDistance`, `poiRequireHomeOrMeeting`, `poiSurfaceOnly`
  and `candidateOverlapFraction` (0.5; it was a fixed 0.65).
- API: `KingdomsService.resolveSettlementId` and `registerVillageFootprintSource`, with `VillageFootprint` and
  `VillageFootprintSource`, for structure mods to describe their villages. `BoundCivicBuilding.forSettlement` and
  `TownsteadBindingPersistence.load(tag, resolver)` carry a binding over to a merged settlement.
- `/kingdoms village debug` shows the structure identity and the village footprint at the anchor. Registering a
  settlement inside a recognised village joins that village, and the command and Kingdom Tasks say so.
- The settlements file stays at schema 1 with one optional root key, `Reconciled`, so an earlier 0.1.1 build still
  opens it.

### Compatibility

- Checked against the current companion trees. MCA Quests 1.7.0 and MCA Conversations 1.8.0 ship their R1–R3 provider halves natively. After the rename, every reflective binding in both directions matches again with the companion versions named under "Renamed". The old private provider patches were archived from `pack/r1`–`r3/providers` under `docs/history/provider-patches`.
- MCA Crime 0.7.5 now ships the workshop-legality (`InstitutionalServiceApi`) and jurisdiction (`JurisdictionPolicyApi`) providers. Without them, workshop commissions and native law enforcement stayed unavailable.
- MCA: Quests 1.7.1 compares an accepted quest's settlement through `resolveSettlementId` when this mod provides it, so
  a merge that retires the quest giver's settlement no longer fails a kingdom-bound quest on its own.
- Live faction synchronization requires MCA Reputation 0.6.1, the first release with the standing journal. With 0.6.0, local standing is read-only.
- Faction synchronization recovers on its own when MCA Reputation's standing journal lapses this server's cursor (`GAP`), which happens when synchronization was off, stalled or uninstalled for longer than the journal's retention bound (`standingJournalMaxEntries`). The skipped changes cannot be replayed: the cursor moves durably to where the journal's kept entries begin, one warning names how many were skipped, and the faction status line counts them (`source_gaps`, `source_skipped`). Until now a `GAP` stopped synchronization for good. Faction standing is deliberately not re-derived from MCA Reputation's standing baselines at that point, because a baseline already includes every change applied before the gap and importing it would count them twice.
- The Book of Kingdoms names these provider versions; "Check installed integrations" also lists MCA Conversations.

## 0.1.0

Initial release for Minecraft 1.20.1 and Forge.

### Added

- Persistent, server-authoritative settlement records with stable UUIDs, names, slugs, kingdom assignments, territory bounds, aliases, locks, and discovery provenance.
- Automatic village recognition from tagged village structures and configurable village-POI clusters, plus manual creation, discovery, merge, rename, locking, and reclassification commands.
- Six data-driven kingdoms: Serenum, Lunari, Madera, Anemosia, Shimaguni, and Yew, with biome rules, structure-style rules, name pools, heraldry, and Serenum as the default fallback.
- Schema 1 datapack definitions with validation and reload support.
- Village Ledger item and server-synchronized settlement browser with kingdom filtering and detail views.
- Configurable settlement-entry overlay with kingdom heraldry.
- Persistent NPC origin and residence identity, administrative citizen commands, dialogue-context values, and lifecycle events.
- Optional, exact-version MCA Reborn `7.6.26+1.20.1` integration for MCA village discovery and villager home evidence, isolated from MCA personal and family data.
- Public server API for settlement and civic queries, mutations, extension registrations, and Forge lifecycle events.
- Separate API and sources artifacts alongside the main mod jar.

### Compatibility

- Minecraft `1.20.1`
- Forge `47.x`; built with `47.4.23`
- Java `17`
- Optional MCA setup tested with MCA Reborn `7.6.26+1.20.1` and Architectury API `9.2.14`
