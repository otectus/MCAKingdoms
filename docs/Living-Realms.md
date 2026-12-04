# Living Realms (0.4.0)

Living Realms turns recognized settlements into realms with rulers, officials, people, stores, a treasury, taxes, laws,
armies and diplomacy. This page describes how each system behaves, the settings and datapack families, the API, and the
known limits. The requirement-by-requirement record is in [Testing 0.4.0](testing/0.4.0/README.md). The record of
outside inspirations is in [Provenance](Living-Realms-Provenance.md).

## Model and durability

- All Living Realms state is one store, `world/data/mcakingdoms_realms.dat` (schema 1). The model is written as JSON in
  NBT parts. That keeps the simulation clock, period cursors, custody, fiscal records, obligations and events in a single
  atomic write (`RealmStore.commit`): a change is applied, validated and written, or rolled back whole. A refused domain
  change also rolls back. Saves use the 0.3.1 atomic writer: staged write, atomic replace, a last-loadable backup per
  session, and retry while dirty. A newer schema, or a file that cannot be read, is kept read-only and unchanged, and the
  simulation then stops starting new work. Server health lists the store, and Capacity lists its bounded collections.
- **Clock.** The simulation clock advances once per server tick (`RealmStore.tickClock`) and is saved together with
  everything else. One simulation day is 24,000 ticks. Daylight, sleeping and `/time set` do not change it. A stopped
  server adds nothing. Because every period cursor is saved in the same file as the clock, a restored backup can never
  hold a bill newer than its clock.
- **Scheduler.** Every `budgets.schedulerInterval` ticks one pass runs the subsystems in a fixed order inside one
  commit: sightings, travel, world edits, settlement accounting (round-robin), production, trade, diplomacy, fiscal,
  justice, jobs, construction, war, missions, the event gate and one ruler. The pass is written only when it changed
  something. A subsystem that throws rolls the pass back and is paused for five minutes; the pause and its cause are
  shown in `/kingdoms realm status`.
- **Identity.** Settlement merges reach Living Realms through the durable identity outbox (consumer `realms`). Each
  record that names the old settlement (sovereignty, stores, people, sites, orders, projects, caravans, taxpayers, cells,
  custody, jobs, armies, occupations and uprisings) moves to the surviving settlement once.

## Realms, rulers and authority

- **Enrollment** is automatic, resumable and bounded (`startup.enrollmentBatch` per pass). A settlement whose kingdom
  already has a 0.3.x government joins that kingdom's realm (origin `LEGACY_KINGDOM`), and the government stays its only
  authority. No second court is created. A settlement named by a datapack realm seed joins the seeded realm (origin
  `SEEDED`). Every other settlement becomes its own independent realm (origin `NATIVE`), so two towns of one culture are
  two polities. `startup.politicalStart = LEGACY_KINGDOMS` instead groups each culture into one realm. Enrolling twice
  never creates a second realm, store or treasury.
- **Courts.** A native realm's ruler is an adult resident. Succession follows MCA family records: an adult child living
  in the realm, then the spouse, then a senior official, then the longest-known adult. A captive ruler keeps the crown
  while a regent (the heir) acts. The ruler fills core offices (steward, collector, marshal, quartermaster, magistrate,
  master builder, envoy, spymaster, warden) from free adult residents.
- **Powers.** Roles grant distinct powers with spending limits (`realm/model/Authority`, replaceable by datapack
  `official_roles`). Legacy office definitions map to roles: leader → ruler, chancellor and local steward → steward,
  keeper of records and herald → clerk, envoy → envoy. A player acts only through powers the realm's authority grants
  them. NPC decisions act in the ruler's name and are never attributed to an online player.
- **Rulers decide** (`RulerPlanner`). One realm is considered per pass, at most once every `rulers.thinkInterval`
  ticks per realm, using persistent seeded traits and per-action cooldowns. In order, a ruler: answers protection duties,
  imports food (or posts a funded delivery job) when food runs short, makes concessions to an organizing uprising, builds
  wells, housing, granaries and repairs, changes fiscal presets with hysteresis, ransoms captured officials (or offers a
  rescue reward), brings weary armies home, seeks or offers vassal charters, goes to war only when ambitious, martial,
  legitimate, fed and unwearied, founds settlements when crowded and fed, and holds festivals. Each decision is published
  as news with its reason. Player-ruled realms decide through Kingdom Tasks.
- **Petitions** (`RealmPetitions`) are decided from the records and the petitioner's verified standing: residence,
  completed jobs for the realm, favors owed, and outlaw status. Donations count for nothing. A completed job earns a
  favor, which can be redeemed once. A resident with two completed jobs can be appointed to a free office of a native
  realm.

## Custody, money and the economy

- **Stores** are Kingdoms-owned mediated custody: exact stacks (item, full NBT, count) kept in the model. Every enrolled
  settlement has a general store and a granary, and its capital also holds the realm's treasury. Storehouse blocks add
  more public stores; officials set their use (granary, armoury, materials, relief). A strongbox is a player's purse, and
  a market stall is a player's business store. Breaking a block never drops its contents: they stay in custody (moved to
  the settlement's general store when they fit), and a block placed later starts a new store. Reservations earmark stock
  or money for one operation, and nothing else may take reserved stock.
- **Player moves** use the 0.3.1 evidence protocol. The intent is committed first; in the same tick the inventory
  changes and a marker goes into the player's `PlayerPersisted` data. The move is confirmed by the player's save (or,
  for a single-player world's owner, by the save of `level.dat`) and settled at login from the copy Minecraft loaded. An
  unconfirmed deposit is not stock. A withdrawal whose save never happened returns to custody.
- **Money** is a frozen currency descriptor: the provider, profile, revision and exact denomination items with integer
  values. Payments hand over exact coins, with exact change from the payee when needed. A payment that neither side can
  make exactly is blocked, never rounded. The provider is chosen by `economy.currencyProvider`: an operator choice,
  otherwise Custom Trade Currency (0.8.1 or later, through its `CurrencyDescriptors` contract; see
  [companion contracts](Living-Realms-Companion-Contracts.md)), otherwise Numismatic Overhaul's coins when Numismatic
  Overhaul Reforged or Reforged Again is installed (gold 10000, silver 100, bronze 1, in bronze; its purse and money bags
  are not realm money), otherwise configured denominations, otherwise emeralds (an emerald block is worth 9). A realm keeps the currency it was founded with. A provider whose meaning changes gets a
  new id; old money is never re-valued. A treasury balance is the value of coins actually held. Bills, promises and
  reservations never add to it. Only a new world's new realms receive the finite `economy.newWorldTreasurySeed` once,
  and realm seeds grant their provision once, with a receipt.
- **Production** (`ProductionService`) runs datapack chains. A cycle needs free adult workers of a fitting profession,
  the declared inputs and fuel in the settlement's stores, a tool, a surveyed site with units left, and room for the
  output. Inputs are consumed, tools wear and break, remainders return (a water bucket leaves its bucket), and outputs
  scale with the settlement's productivity. Workers hold one lease at a time and gain skill only from completed cycles.
  Sites (farm, grove, quarry, mine, fishery, pasture, well) are surveyed only in loaded chunks, are finite, and regrow
  farms and groves. A harvest taken while its chunk is unloaded is recorded in a world journal and applied when the
  chunk loads. If a player changed the block meanwhile, the edit is skipped and the site follows the world. The
  in-kind production levy moves its share of eligible output, excluding seed and protected food, into the treasury.
- **Trade and caravans** (`TradeService`). A contract reserves the seller's exact goods and the buyer's money first.
  The goods then travel in a caravan's custody for the distance at about two blocks per second, along a route that
  waits at a damaged crossing. The buyer pays once, for what arrived; under the default term the buyer bears losses
  after departure. The seller's realized proceeds are taxed with an exact carry. Cargo is never counted in two places.
- **Markets.** Anyone may buy from a registered stall. The sale is the owner's taxable business receipt once the buyer's
  save confirms it. Visitors never become taxpayers and pay no toll.
- **Jobs** (`JobService`) are bound to one domain instance: a shortage, a building project, a captive, a stolen cargo or
  a tax case. A job's reward is reserved from the treasury before it is offered, so an unfunded job is never offered.
  Deliveries are counted once, and the reward is paid once (claimed into the inventory, confirmed by the save). Work in
  lieu of tax credits its tax case instead of paying cash.

## People and needs

- The person register follows MCA's resident list for each village (read even while its chunks are unloaded) plus live
  sightings. A child that appears with recorded parents is reported as a birth. MCA owns births; Kingdoms keeps no
  second birth counter.
- When Townstead is absent (and `population.needs` is on), each settlement eats once per simulation day from its
  granary, then its general store: about six nutrition per adult and three per child. Seed stock is never eaten. Water
  comes from a well facility, a surveyed water source or water buckets. Shortage raises hunger and thirst, lowers
  productivity, and adds grievances; after several days of serious hunger, a free adult may emigrate (in travel custody)
  to a settlement with food and beds. With Townstead installed, Townstead keeps its own needs, and Kingdoms consumes
  nothing for them.
- **No deprivation deaths.** `population.deprivationProtection` cancels starvation damage, and damage whose type id
  names thirst, dehydration or starvation, to any managed person, soldier or captive. Players, combat and every other
  damage are untouched.
- **Immigration** is limited: at most `population.immigrantsPerTenDays` generated newcomers per settlement, and only
  with at least three residents, free beds, at least four days of food, no hunger, grievance below 50 and a loaded
  anchor. Provenance is recorded.
- **Travel custody** (`TravelService`). A person leaving on a long journey (emigration, a founding expedition or a march)
  is handed over as their saved entity data. They return as the same entity, with the same UUID, family, name and
  inventory. Every hand-over is journaled before the world changes and confirmed by a world save. An unconfirmed
  hand-over is reconciled at the next start by looking for the entity where it would be, so a person is never in two
  places and never lost.

## Construction and founding

- **Building plans** are staged palette layers (`building_plans`). Shipped original plans: cottage (a generic version
  and six culture variants), well, granary, armoury, lockup, barracks, watchtower, council house, stone crossing and road
  segment. A project surveys a safe plot in loaded land, reserves the exact bill of materials (a two-part bed or door is
  charged once), leases a free resident as builder, and places stage by stage, consuming one reserved item per block.
  While building it holds a bounded chunk ticket on its plot. A plot that changed blocks the project; it never builds
  over someone's work. Completion requires the plan's functional blocks. The facility it then registers is housing, a
  granary or armoury store, a well, cells, a crossing on routes, a defense, or administration. When a loaded facility
  loses a third of its functional blocks it becomes damaged and its service stops. A repair consumes new materials.
- **Founding expeditions.** A crowded, fed realm sends two or three free adults in travel custody, with supplies in a
  caravan, to a site 220–320 blocks away. A camp store and a housing project start there. The camp becomes a settlement
  only when settlement discovery recognizes it. It then joins the founding realm with its own stores and history; it
  copies no citizens or treasury.

## Taxation and collection

- **Ordinances** are versioned and prospective. A preset or official change takes effect at the next day, and an issued
  bill is never repriced. Emergency levies expire, at most 60 days after they take effect. The shipped presets are
  `relief`, `balanced`, `civic_works` and `mobilization`.
- **Taxpayers.** Registering a civic residence in an enrolled realm (or the task *Register my residence for taxes*)
  registers the player as a resident taxpayer, with the terms shown on the review first. A market stall in a realm
  registers its business. Residents recorded before 0.4.0 are registered at their first login with a migration notice;
  their first period begins after `fiscal.migrationGraceDays`, and nothing earlier is ever charged. Closing a
  registration stops future dues. Registering again reopens the same record, so it never restarts grace or sheds debt.
- **Periods.** A taxpayer's period `k` starts at `liableFrom + k × personalPeriod`. Its dues are issued at the start
  and fall due at the end. Grace lasts `graceIntervals` further periods. Then one fine (a share of the unpaid principal,
  never compounding, capped per bill) is added per missed enforcement interval. Everything runs on the simulation clock,
  online or offline. There is no inactivity cap or offline exemption, and a stopped server adds nothing. Backlog is
  caught up in bounded batches; the period cursor and a deterministic assessment key prevent duplicates.
- **Activity taxes** accumulate `amount × rate` in exact basis-point numerators per period. Twenty sales of 1 at 5% owe
  exactly what one sale of 20 owes. A receipt counts once by its id. A reversal lowers the liability but never pays out
  more than was collected.
- **Paying.** Pay from carried coins (oldest bill first, or a chosen one; any surplus becomes prepaid credit), set up
  autopay from your strongbox (capped per period; it works offline and touches nothing else), take two to twelve
  installments (enforcement pauses while you keep up), or appeal. The magistrate decides an appeal from the records:
  a registration closed before the period voids the bill, a duplicated receipt corrects it, and hardship relief depends
  on the ruler's generosity. Every adjustment and exemption is recorded with its cost.
- **Enforcement** advances at most one stage per review, and each stage needs another missed interval: delinquent →
  collection authorized → seizure warrant (money first, then goods at a frozen appraisal credited at 80%, from the debtor's
  registered stores only, even while offline) → arrest warrant → a recorded local outlaw decision. Collection and the
  stages after it wait, with a recorded reason, while the realm has no free collector, magistrate, steward or ruler
  (for a kingdom realm, its leader). Notices are served to
  the civic inbox on the simulation clock. Players read them on their next login as a digest and in *My taxes and
  obligations*. Paying, a successful appeal or serving a term resolves the case, revokes warrants and clears outlaw
  status.
- **Arrest.** Nobody is arrested in absentia or teleported at login. A real guard (an MCA or vanilla guard or archer, a
  village-spawned iron golem, or a realm soldier) near a wanted player inside the realm asks them to surrender. Ignoring
  the demand for a minute while staying is recorded as resistance, and guards attack only with `law.forcefulArrest`.
  *Surrender to a warrant* takes the player into a free valid cell; without one, the warrant stays and paying or
  appealing remains open. Leaving the cell is an escape. Detention is reviewed after `law.detentionMaxDays`.

## Diplomacy and vassalage

- Charters are built from templates (`vassal_charters`). They fix tribute (a fixed sum plus a share of collected
  receipts, capped by a maximum extraction), supplies, military aid, the protection response, local autonomy, access,
  diplomacy limits, term and review. The liege graph is acyclic: one direct liege, at most `diplomacy.vassalDepth`
  levels, no self-vassalage. A charter takes effect once both sides have signed the frozen terms. An imposed charter
  takes effect as the frozen consequence of a won, admitted battle. NPC rulers weigh charters by threat, burden and
  autonomy.
- **Tribute** is computed each period from the vassal's collected taxes and fines only. Transfers, gifts, refunds and
  tribute from its own vassals are excluded, so the 40-coin, 15% example in the handoff owes 6. It travels as real coins
  in a caravan, and the overlord spends only what arrives. When the vassal has fewer than the subsistence days of food,
  tribute is waived. Inability (an empty treasury) is recorded apart from refusal (a ruler who keeps few promises,
  facing a severe grievance). Late tribute is a recorded breach and leads to dispute, never to annexation.
- **Protection.** An admitted event against the vassal opens a duty for the overlord. An army sent toward the vassal,
  or a relief caravan, within the response days fulfils it. Failure is a recorded breach and a grievance in the vassal.
  With a recorded overlord breach the vassal can claim independence peacefully; without one, independence needs a war.
  The overlord can always release the vassal. A charter whose party disappears is suspended, never cloned.

## Major events, war and uprisings

- **The gate** (`EventGate`, rule in `model/Admission`) admits a new battle, siege, raid, uprising, imposed
  sovereignty change or hostile covert act only when an alive, connected, non-spectating player stands within
  `events.admissionRadius` blocks in the same dimension and the server has verified that player's residence, office,
  service (an accepted job or mission, or membership of a native faction team) or recorded alliance with a party.
  Admission is committed with the frozen allowed effects and consequence before anything happens. The event's area is
  then held loaded by a bounded ticket (re-acquired after a restart), so the event continues when the player leaves and
  ends in one committed outcome. Waiting events lapse after 14 days. The Recruits claim-siege hook passes through the
  same gate, so a native Recruits siege also waits for a witness.
- **Armies** (`WarService`) are free adult residents, never more than the civilian floor allows. They are equipped from
  the armoury: the gear moves from custody to the soldier, who takes the guard trade, and returns on demobilization with
  the soldier's former trade. Soldiers march in travel custody to a staging point near the target. There they wait for
  admission, eat rations from home stores, and fight with native AI: attackers target armed defenders and soldiers,
  never civilians. Casualties are real deaths observed from the game. The attacker wins by holding the settlement's
  centre with no defender near it for 30 passes; it retreats when half its soldiers are lost, and the deadline ends the
  battle in withdrawal. A win applies the frozen consequence once: occupation (control without sovereignty), an
  imposed charter, or a bounded raid carried home in a caravan. War weariness and war-loss grievances follow casualties.
- **Uprisings** need sustained grievance, low legitimacy and real supporters behind a leader. A concession can dissolve
  one. Otherwise it becomes a gated event: success makes the settlement an independent realm under its leader (stores
  follow; there is no treasury and no clone of any debt), and failure detains the leader in a free cell.

## Covert operations

- A player runs a mission on a realm's authority: an intelligence office there, residence in a realm with a spymaster,
  or an accepted rescue contract. Targets come only from knowledge the player or their realm holds (*Scout this
  settlement* records the court, approximate guards, an armoury, captives held there and nearby caravans). Children and
  ordinary civilians are never targets. A realm never acts against its own liege or vassal.
- Every act requires reach and the declared equipment, and is admitted by the gate. A **rescue** frees the captive into
  escort to their own realm or the sponsor's. **Sabotage** ruins a quarter of each weapon, armour and arrow stack in the
  armoury. **Cargo theft** takes what fits in the operative's inventory from a caravan's manifest, and the owner gets a
  missing-shipment record and a recovery job. **Kidnapping** puts the official into custody, escorted to the sponsor's
  cell. An **assassination** succeeds only if the target dies by the operative's own hand while the act is admitted.
  Extraction ends a mission once the operative has left the target realm. Witnesses with a line of sight identify the
  operative to the target realm, never the sponsor.

## Settings (`mcakingdoms-realms-common.toml`)

| Group | Key | Default | Meaning |
| --- | --- | --- | --- |
| startup | `enabled` | true | Run Living Realms. Off stops new work; payments, appeals, release and cancellation stay available. |
| startup | `politicalStart` | INDEPENDENT | INDEPENDENT or LEGACY_KINGDOMS for settlements without an existing government. |
| startup | `enrollmentBatch` | 4 | Settlements enrolled per pass. |
| economy | `currencyProvider` | AUTO | AUTO, EMERALDS, CUSTOM_TRADE_CURRENCY, NUMISMATIC_OVERHAUL or CONFIGURED. |
| economy | `configuredDenominations`, `configuredCurrencyId` | [], mcakingdoms:configured | `item_id=value` entries for CONFIGURED money. |
| economy | `newWorldTreasurySeed` | 16 | One-time provision for a new realm in a new world. |
| economy | `storeSlots` | 54 | Slots of a store. |
| production | `enabled`, `cyclesPerPass`, `surveyRadius` | true, 12, 48 | Production chains, budget, survey reach. |
| population | `needs`, `deprivationProtection`, `immigrantsPerTenDays`, `essentialReserveDays`, `civilianFloorPercent` | true, true, 2, 2, 60 | Needs, the no-deprivation-death guard, immigration and reserves. |
| fiscal | `enabled`, `productionLevyBp`, `tradeTaxBp`, `businessTaxBp`, `residenceDue`, `businessLicense`, `personalPeriodDays`, `graceIntervals`, `fineBp`, `fineCeilingBp`, `migrationGraceDays` | true, 1000, 500, 500, 1, 0, 24, 2, 500, 2500, 24 | Default ordinance terms (bp = 1/100 of a percent). |
| law | `seizure`, `arrest`, `outlawry`, `forcefulArrest`, `detentionMaxDays`, `crimeEnforcement`, `questContracts`, `arrestRange` | true, true, true, false, 3, true, true, 16 | Enforcement stages and arrest behavior. `crimeEnforcement`: with MCA: Crime 0.8.2+, Crime's guards execute arrest warrants. `questContracts`: with MCA Quests 1.9.1+, realm jobs with goods go into the quest journal. |
| diplomacy | `vassalDepth` | 3 | Longest liege chain. |
| warfare | `armies`, `civilianCapture`, `propertyDamage`, `battleMinutes`, `maxSoldiers` | true, true, true, 10, 12 | Armies and battle bounds. |
| missions | `enabled` | true | Covert operations. |
| events | `admissionRadius`, `ticketMinutes` | 192, 12 | The gate radius and the continuation ticket bound. |
| rulers | `planner`, `thinkInterval` | true, 6000 | NPC rulers and how often each thinks. |
| budgets | `schedulerInterval`, `settlementsPerPass`, `fiscalPerPass` | 20, 4, 16 | Scheduler cadence and fairness budgets. |
| presentation | `ambientNotices`, `noticeSeconds` | true, 30 | Ambient notices. |

All numbers are configurable starting values, not measured balance.

## Datapack families (`data/<namespace>/mcakingdoms_realms/<family>/*.json`)

Every file carries `"schema": 1`. The families validate as one set: an invalid file rejects the whole Living Realms
reload (domain `REALMS` in the reload report), and the active definitions stay. Accepted operations keep their frozen
terms, so a reload never reprices a bill, changes a caravan's cargo or rerolls a mission.

| Family | Fields |
| --- | --- |
| `production_chains` | `category`, `professions` (profession ids or `any`), `site` (FARM, GROVE, QUARRY, MINE, FISHERY, PASTURE, WELL), `site_units`, `workers`, `cycle_ticks`, `inputs`/`fuel` (`item` or `tag`, `count`), `tools` (`item`/`tag`, `wear`), `outputs` (`item`, `count`, optional `reserve`: seed that is never taxed), `store`, `priority`. A chain with neither a site nor inputs is refused. |
| `building_plans` | `function`, `capacity`, `cultures` (`*` for generic), `palette` (one-character keys to block states; `.` is air, a space is skipped), `layers` (bottom to top, rows of keys), `stages` (`name`, `layers`), `functional` (block ids that must stand for completion), `builders`, `step_ticks`. Unsafe blocks (command, structure, jigsaw blocks, spawners) are refused; at most 24×16×24 and 2,048 blocks. |
| `fiscal_presets` | `purpose`, `production_levy_bp`, `trade_tax_bp`, `business_tax_bp`, `residence_due`, `business_license`, `fine_bp`, `fine_ceiling_bp`, `grace_intervals`, `essential_reserve_days`, `emergency`, `services` (appropriation → bp, at most 100% in total). |
| `realm_seeds` | `name`, `culture`, `settlements` (names), `capital`, `treasury`, `stock`, `preset`, `ruler` (a resident's name). Overlapping selectors are refused. Applied once, with a receipt. |
| `official_roles` | `role`, `powers`, `daily_limit`, `legacy_offices`. |
| `commodity_values` | `values`: item id → emeralds per item (decimals allowed), used for quotes and frozen appraisals. |
| `vassal_charters` | Clause fields as in [Diplomacy](#diplomacy-and-vassalage); validated against the clause bounds. |
| `covert_missions` | `type`, `equipment`, `difficulty`, `detection`, `prepare_ticks`, `deadline_ticks`. |
| `domain_quest_templates` | `kind`, `title`, `detail`, `reward_per_unit`, `deadline_ticks`. |
| `local_customs` | `kind`, `interval_days`, `consumes`, `satisfaction`, `news`. |
| `ruler_doctrines`, `military_doctrines` | `weights`, `spare_civilians`, `capture_civilians`, `damage_buildings`. |
| `evidence_types`, `favor_types`, `population_rules` | Descriptive families, checked for shape. |

The example pack under `examples/datapack/mcakingdoms-example/data/example/mcakingdoms_realms/` seeds *The Harbor League*,
and adds a chain, a culture-specific building, a preset, a charter, a mission, a custom, a role and commodity values.
`examples/datapack/invalid/realm_seed_overlap` shows the refusal of overlapping seeds.

## Commands

`/kingdoms realm here | news | budget | taxes [player] | surrender`, plus, for operators, `status` and `enroll <count>`.
Each has a Kingdom Tasks equivalent; ordinary play needs no command. With the companions installed:
`/kingdoms realm workers assign <chain> [cycles] | list | status <job> | cancel <job>` (Villager Workers) and
`/kingdoms realm recruits lend <army> | recall <army> | hire <army> <count> | fund <claim> <amount> | claims` (Recruits;
`hire` and `fund` need Recruits 1.16).

## API (`dev.otectus.mcakingdoms.api.realms`, version 1)

`KingdomsRealmsApi.get(server)` returns `LivingRealms`, which provides realm snapshots, a realm by settlement, event views
and waiting events, `operation(id)` lookups (committed, pending acknowledgement, blocked, rejected, recovery required,
unknown) that are safe to retry, and `petition(player, realm, kind, text)` with a typed `RequestResult`.
`RealmNewsEvent` is posted once per committed public news entry. `PoliticalPartyRef.Polity` names a Living Realms polity
and is never the same party as a kingdom government or a Living Villages realm. The addon example (`RealmsBridge`) shows
an observer, an authorized request, a pending lookup and refusal handling. `RealmConversationApi` (version 1) serves
dialogue mods: viewer-filtered context and evidence, actions keyed by operation id, and commitment lookups.

## Known limits

- Recruits 1.16.0 is unreleased: the governor module was tested on a build of its source. Recruits does not call its
  unloaded-claim hooks yet; Kingdoms does not depend on them. Recruits claims, and so the module, are Overworld only.
- Villager Workers jobs are assigned through commands; Kingdom Tasks lists no Workers task.
- An NPC realm's covert operations run only through player operatives on its contracts. There is no NPC-against-NPC
  kidnapping or assassination.
- Battles continue after the witness leaves for as long as their chunk ticket holds the area. If the deadline passes,
  the battle ends in withdrawal. Unloaded fighters are never killed on paper.
- Schedules, rest and meetings for the internal needs provider are not simulated. Food, water, housing, productivity,
  skills and emigration are.
- Townstead's own work orders and storage are read-only to Kingdoms: Townstead publishes no API to change them.
- MCA Quests contracts carry item deliveries only, so jobs without goods (rescue, escort) stay in Kingdom Tasks.
