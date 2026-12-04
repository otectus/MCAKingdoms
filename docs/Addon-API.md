# Addon API guide

MCA: Kingdoms publishes a classes-only API jar, `mcakingdoms-<version>-api.jar`, for addons. Compile against it and run with the main `mcakingdoms-<version>.jar` installed; never put the API jar in a game's `mods` folder. The API contains only `dev.otectus.mcakingdoms.api` classes and no MCA, Townstead, Recruits or other provider types (`./gradlew check` verifies this). The Javadoc in that package is authoritative for signatures and per-method contracts; this guide explains how the pieces fit.

A [compile-checked example](../examples/addon/README.md) shows everything below; `./gradlew check` compiles it against the API jar alone.

## Setting up

In the addon's `build.gradle` (ForgeGradle 6, Forge 47.x, Java 17):

```groovy
dependencies {
    minecraft "net.minecraftforge:forge:1.20.1-<forge version>"
    compileOnly files("libs/mcakingdoms-<version>-api.jar")
}
```

Use the Forge version and MCA: Kingdoms version you target (this build's are `forge_version` and `mod_version` in its `gradle.properties`), and the API jar from the same build as the main jar.

For development runs, put the main `mcakingdoms-<version>.jar` in `run/mods`. Declare the dependency in your `mods.toml` (`mandatory = false` if your addon also works without MCA: Kingdoms), and keep every class that mentions an MCA: Kingdoms type out of code paths that run when the mod is absent — the example registers its listener only after `ModList.get().isLoaded("mcakingdoms")`.

## Lifetime and threading

- `McaKingdomsApi.get(server)` returns the server's `KingdomsService`. MCA: Kingdoms attaches it while the server starts; it is ready from `ServerStartedEvent` (handlers of `ServerStartingEvent` may run before it is attached) and is detached after the server stops. Before then, or for a server it never attached to, `get` throws `IllegalStateException`. Do not keep a service past its server.
- Call every service method on that server's thread. Forge runs server events there; from any other thread, hand the work back with `server.execute(...)`. Off-thread calls throw `IllegalStateException`.
- `registerSettlementDetector`, `registerKingdomResolver`, `registerCivicEvidenceProvider` and `registerVillageFootprintSource` return a `Registration`. Close it (on the server thread) when your addon is done, at the latest in `ServerStoppingEvent`. One owner id may hold one registration of each kind; registrations do not survive a restart.

The other services follow the same pattern: `KingdomsPoliticsApi.get`, `KingdomsFactionsApi.get`, `OrganizationApi.get` and `KingdomsTownsteadApi.get` return services attached at server start, while `WarfareApi.get` and `WorldContextApi.get` return `Optional` providers that may be absent. `KingdomGateApi` evaluates kingdom gates for quest and conversation integrations.

## Reading

- Views (`SettlementView`, `KingdomView`, `CivicIdentityView`, …) are immutable snapshots of the moment you asked. `revision()` grows whenever settlement records or definitions change; compare it to know when a cached view is stale.
- `getKingdom` and `getKingdoms` include kingdoms that saved settlements still reference after their definition was removed; those report `defined()` false.
- `getSettlementPage(kingdom, offset, limit)` takes a limit from 1 to 64 in a stable order. `getSettlements(kingdom)` is unbounded; prefer pages for listings.
- `findSettlement` accepts a UUID, slug, display name or historical alias, ignoring case and spacing, and refuses an ambiguous name.
- `getSettlementAt` uses saved bounds and loads nothing; `discover` examines only loaded chunks (0 to 32 chunks around a point).
- `CivicIdentityView.source()` says how the current record was made: `AUTOMATIC`, `MCA`, `ADDON`, `COMMAND`, `MIGRATION`, or, since 0.3.0, `REGISTERED` (declared by the player and verified by the server). Keep a default branch for values a later version may add; builds before 0.3.0 read a saved `REGISTERED` as `MIGRATION`.

- **Recruits: Living Villages** (0.3.0): the settlement of a bound village carries the external reference
  `recruitsvillages:village` with the Living Villages village UUID (`getSettlementByExternalRef`). Its faction is a
  *realm*, not a kingdom: `api/politics/PoliticalPartyRef` names a side of an agreement as `Kingdom(id)` or `Realm(uuid)`,
  written by `format()` as `kingdom:<id>` or `realm:<uuid>` and read back by `parse`. Same-culture realms are separate
  parties; the government API stays keyed by kingdom id, and a kingdom represents a realm only through an operator
  association. For an entity with a civic identity that stands in an integrated village, `getContext` adds
  `mcakingdoms.realm`, `mcakingdoms.realm_recognized`, `mcakingdoms.realm_occupied`, `mcakingdoms.realm_war` and, during a
  war, `mcakingdoms.realm_enemy`.

**Stored ids and merges.** A merge retires the merged record's id: from then on it resolves to the surviving record. If you store settlement ids, pass them through `resolveSettlementId` before comparing or looking them up, and update stored copies on `SettlementMergedEvent`. A stored id can also stop resolving at all; treat an empty lookup as normal.

**Visibility.** The service is a trusted server API and returns every record, including settlements a given player has not discovered and other players' civic data. It is not a player-filtered UI API: before showing anything to a player, filter it by what that player may know. MCA: Kingdoms' own screens, tasks and commands do that for their players.

## Changing

- Settlement mutations (`rename`, `setKingdom`, `reclassify`, `setLocks`, `merge`) and civic mutations (`setOrigin`, `setResidence`) apply immediately and return the new view. Repeating a call with the current values changes nothing. A refusal throws `IllegalArgumentException` and leaves the records unchanged: an unknown record, a locked name or kingdom, a name in use, a bound out of range, or a provider preflight.
- Other mods can refuse settlement changes through `SettlementMutationPreflightEvent` (it is cancelable, and runs on the server thread). A listener must only decide; mutating settlements during a preflight throws.
- Since 0.3.1, a new settlement (`registerCandidate`), `merge` and `setKingdom` are written to disk before the call returns and before any event is posted. If that write fails, the call throws `IllegalStateException`, the records are unchanged and nothing is announced. Other stores then follow the merge or kingdom change through a durable outbox; read a store's records, not the event, to learn whether it has caught up.
- `registerCandidate` returns the existing settlement when the candidate belongs to one, so it is safe to repeat.
- **Bounds** (0.3.1): a settlement spans at most `SettlementBounds.MAX_SPAN` (16,384) blocks on each axis. `SettlementCandidate` refuses a larger radius or wider bounds with `IllegalArgumentException` naming the measured span; `SettlementBounds.supported()` and `requireSupported()` let you check first, and `spanX()`, `spanZ()` and `chunkCount()` never overflow. `SettlementBounds.around` refuses a radius that would leave the integer coordinate range instead of wrapping. Report a settlement's real extent, not a whole region.
- A `CivicEvidenceProvider` hint whose `residenceSettlement()` names a settlement for a **player** is used by Register my residence (0.3.0) as that player's home evidence, ahead of the bed check. The player must still be standing in that settlement, and only their explicit request records it: providers never move a player's residence by themselves. A provider that throws counts as no evidence.
- **Political requests** (`PoliticalService.execute`) carry a request id and the political revision you read. Keep the same request id when retrying: the same request returns the original result instead of applying twice, a reused id with different content is refused, and a stale revision is refused with "Political state changed; refresh before retrying". The actor is the authenticated player making the request, and their current permissions are checked again when it runs.

## Events are notifications

The Forge events under `dev.otectus.mcakingdoms.api.event` (settlement created, discovered, renamed, kingdom changed, merged; residents joined and left; civic identity changed; definitions reloaded) and `PoliticalCommittedEvent` and `OrganizationCommittedEvent` report changes after they are made; since 0.3.1 the created, merged and kingdom-changed events come only after the change is on disk, and a listener that throws is logged without undoing or repeating the change. They are not durable receipts: an event does not prove that a save completed, that a quest reward was delivered, that a troop handoff happened, or that another listener succeeded. When your addon needs proof, read the owning record (or the provider's own receipt) instead.

## Townstead

`KingdomsTownsteadApi.get(server)` returns a `TownsteadService` that answers whether Townstead is installed or not; it
never exposes a Townstead type. Additions in 0.3.0 (all default methods, so existing implementations still compile):

- `backend()`: `v1` (Townstead's public `api.v1`, Townstead 0.8.0), `legacy` (0.7.x), `mca` (MCA only) or `none`.
- `capabilityStates()`: every `TownsteadCapability` with a `TownsteadCapabilityState` (`ABSENT`, `DISABLED`,
  `UNSUPPORTED`, `READY`, `DEGRADED`, `STALE`, `RECOVERY_REQUIRED`, plus its source and reason), in declaration order.
  `DISABLED` means bound but switched off by the world's Townstead settings; it can become usable again without a
  restart. `TownsteadCapability` gained 14 appended constants; keep a default branch, since later versions may append
  more. `POLITICAL_DELEGATION` is never bound by this release. `systemEnabled(id)` reports one Townstead system switch,
  empty when unknown.
- `buildingEvidence(level, settlement)` and `buildingEvidenceAt(level, pos)`: each building with `Completion`
  (`COMPLETE`, `INCOMPLETE`, `UNKNOWN`) and `Source` (`TOWNSTEAD_V1`, `TOWNSTEAD_LEGACY`, `MCA_DIRECT`).
  `verifiedComplete()` is true only for MCA's own complete record; `acceptsNewUse()` also accepts `UNKNOWN`, the
  pre-0.3.0 rule, which must not be called verified.
- `availability(level, binding)`: `CURRENT`, `STALE`, `UNLOADED`, `UNKNOWN`, `PROVIDER_UNAVAILABLE` or
  `CONFIRMED_REMOVED`. Only `CONFIRMED_REMOVED` is evidence that a building is gone; every other non-current answer means
  wait, never rebind or destroy. `replacementCandidates(level, binding, minimumTier)` lists complete buildings of the
  same family for an explicit choice; nothing is rebound.
- `villages(settlement)`, `villageLife(settlement)`, `villagerNeeds(entity)` and `career(entity)`: read-only views.
  `TownsteadVillageLifeView` is a shared, cached summary of live and last-known readings, not an offline simulation:
  `coverage()` and `coverageFraction()` say how much of the roll it describes (capped at 1, with `inconsistentCounts()`
  when Townstead still files a resident under a village it left), and each need's `Simulation` separates
  `NOT_SIMULATED` from `NO_SAMPLES`.
- `TownsteadBuildingsChangedEvent` keeps its 0.2.x `previous()`/`current()` fingerprints and adds
  `previousStates()`/`currentStates()` (`TownsteadBuildingState`: family, tier, completion and geometry), so a completion
  or shape change with the same type and size is posted too; the legacy lists are then equal.
- `InstitutionView.Status.BUILDING_INCOMPLETE` (appended): a recognized building MCA records as no longer complete.
- `ProgressionPredicate.Kind` gained `TOWNSTEAD_PROFESSION_TIER`, `TOWNSTEAD_SKILL` and `TOWNSTEAD_PROFESSION_ANY`, which
  read the player's own Townstead career. A Townstead tier is not a vanilla trade level or a guild rank.
- `PublicWorkCompletedEvent` (in `api.event`) is posted once after a public work's completion is saved. `project()`
  identifies the completion for at-most-once handling; like the other events it is a notification, not a receipt.

## Capabilities and optional providers

Missing provider, unsupported provider, disabled feature, missing content and a negative answer are different results; the typed result objects (for example `ProgressionResult.Status`, `TownsteadCapability`, `FactionStandingResult`) keep them apart, so do not collapse them into true or false. A display lookup should never load distant chunks or entities, and dedicated servers must not load client classes: keep client-only code in client-only classes.

## Other mods' settlements (0.4.0, `api.external`)

`ExternalSettlementsApi` answers *which settlement is here?* across MCA: Kingdoms and every registered
`ExternalSettlementProvider`; waystone names, the Village Ledger, the arrival banner and map markers all use it, so one
provider for another settlement mod works for all of them. MCA: Kingdoms registers providers for Millénaire and
MineColonies when they are installed ([Other mods' settlements](Other-Mods-Settlements.md)).

- `register(provider)` adds a provider for the life of the game; the returned `Registration` removes it. A second
  provider with the same id is refused.
- `resolve(level, pos)` returns a `ResolvedSettlement`: MCA: Kingdoms' own settlement where one exists (by its overlap
  rule), otherwise the first available provider's, in priority order (higher first, then id). Exactly one of
  `nativeView()` and `external()` is present. `at`, `all`, `get` and `provider` read the external layer alone.
- An `ExternalSettlement` carries the provider and its own key, a stable UUID (`stableId(provider, key)`, name-based),
  the provider's name as written, dimension, centre, horizontal bounds, an optional kingdom with how it was decided
  (`Affiliation`), the provider's culture or type and its label, up to eight leader names, and `autonomous`.
- `autonomous` settlements are left to their mod: MCA: Kingdoms recognizes no settlement of its own inside them
  automatically and refuses development plots there.
- A provider is read-only and must be cheap: `at` is asked for every online player several times a second. Keep a
  bounded snapshot (MCA: Kingdoms' own providers read at most once every 100 ticks per level), load no chunk, and call
  nothing off the server thread. `reputation` and `reputationLabel` are optional; a label may be a translation key the
  client resolves.

```java
var registration = ExternalSettlementsApi.register(new ExternalSettlementProvider() {
    @Override public ResourceLocation id() { return new ResourceLocation("myaddon", "camps"); }
    @Override public boolean available() { return true; }
    @Override public Optional<ExternalSettlement> at(ServerLevel level, BlockPos pos) {
        return all(level).stream().filter(s -> s.containsHorizontally(pos)).findFirst();
    }
    @Override public List<ExternalSettlement> all(ServerLevel level) { return MyCamps.snapshot(level); }
});
```

## Living Realms (0.4.0, `api.realms`, version 1)

`KingdomsRealmsApi.get(server)` returns `LivingRealms` once the server has started. It provides realm snapshots
(`realms`, `realm`, `realmOfSettlement`), `event` and `waitingEvents`, `operation(id)` (a safe-to-repeat status lookup:
`COMMITTED`, `PENDING_ACKNOWLEDGEMENT`, `BLOCKED`, `REJECTED`, `RECOVERY_REQUIRED` or `UNKNOWN`), and
`petition(player, realm, kind, text)`, which returns a `RequestResult` with an operation id, a state and a reason key.
`RealmNewsEvent` is posted once per committed public news entry, after it is on disk. Call everything on the server
thread. The views are trusted server data, so filter them before showing them to a player. `PoliticalPartyRef.Polity`
(`polity:<uuid>`) names a Living Realms polity and is never equal to a kingdom or a Living Villages realm.
`examples/addon/.../RealmsBridge.java` shows an observer, a request, a pending lookup and refusal handling.

`RealmConversationApi` (version 1) is the contract for dialogue mods, map-shaped so it can be called by reflection
without linking any Kingdoms type. `context(viewer, speaker)` returns what this viewer may know talking to this speaker:
the realm, the speaker's role, residence, outlaw status, favours, open petitions, the actions open now, and evidence the
viewer was told or the realm may share with its residents (never a secret). `act(viewer, speaker, action, operation)`
runs `audience`, `petition:<kind>`, `redeem_favor:<kind>` or `accept_job` under the same checks as Kingdom Tasks; a
repeated operation returns its first answer with `duplicate=true`. `commitment(server, reference)` answers `PENDING`,
`KEPT`, `BROKEN`, `VOID` or `UNKNOWN` for `petition:<id>` and `job:<id>`. Call it on the server thread. The
companion-mod contracts Kingdoms consumes are described in [companion contracts](Living-Realms-Companion-Contracts.md).

