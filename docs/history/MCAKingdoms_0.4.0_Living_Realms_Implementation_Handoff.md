# MCA: Kingdoms 0.4.0 — Living Realms

## Complete implementation handoff

**Prepared:** 17 November 2026.  
**Target:** Minecraft 1.20.1, Forge 47.x, Java 17.  
**Primary repository:** [otectus/MCAKingdoms](https://github.com/otectus/MCAKingdoms).  
**Reviewed baseline:** [`204d8ce31dad04bbc6bf8717f81e38b4970e23f5`](https://github.com/otectus/MCAKingdoms/commit/204d8ce31dad04bbc6bf8717f81e38b4970e23f5), version 0.3.1.  
**Inspiration:** [War N Taxes, Forge 1.20.1 branch](https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/tree/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21), inspected at `c1760b05a99e79d5acd18a04ee59ea4c0d9ced21`.

Implement the entire specification below as version **0.4.0**. This combines the previously approved *Living Settlements and Kingdoms* expansion with the user's new decisions about taxation, vassalage, enforcement, and covert operations. Implementation phases are sequencing, not permission to defer core systems to a later release. This document is self-contained; the November 3 handoff remains useful historical context, but this document resolves the updated requirements.

This is a source-grounded design and implementation specification. No Minecraft build, packaged integration test, performance benchmark, or gameplay session was run while preparing it. Findings about current code are distinguished from proposed behavior. Proposed component, API, schema, command, and configuration names are design recommendations, not claims that those surfaces already exist. Reconcile the current checkout and exact dependency artifacts before editing; preserve work newer than these pins.

## 1. The intended experience

A village should feel like a place whose people make a living. Food is grown, timber is cut, buildings are supplied, soldiers are equipped, taxes are collected, and someone can explain where the money went. A ruler can lower taxes after a disastrous harvest, negotiate grain imports, accept a protective vassal agreement, or begin an unpopular war. Officials carry out those decisions through real workers and resources.

Players can rule, serve, trade, build, investigate, fight, rescue prisoners, or influence events through relationships. A player who owns a registered workshop can receive a bill, appeal it, pay from a designated purse, conceal taxable activity through an actual supported crime, or face a lawful collection process. Defeated kingdoms can survive with their own ruler under negotiated obligations. Damaged settlements need workers, materials, and relief to recover.

The economy and politics should create playable situations, not just statistics. Examples:

- The crown promises a bridge in return for a temporary levy. Builders need timber; a convoy is delayed; a resident petitions for the levy to expire on schedule.
- A vassal supplies grain while its overlord promises military protection. Failed protection becomes evidence in a renegotiation or independence movement.
- A quartermaster discovers that a missing ammunition shipment was stolen rather than consumed. Recovering the manifest identifies a real suspect and opens a recovery quest.
- A captured marshal knows a supply route. A rescue frees the same person, returns surviving equipment, and restores the army's command capacity.
- An assassination removes a ruler only if the operation actually succeeds; the existing family, election, and succession systems decide what follows.

## 2. Binding requirements and precedence

Later answers take precedence over older plans. In particular, vassalage was not selected in the November plan but **is required now**. The older roadmap's statement that periodic taxation was not approved is superseded by this request.

### 2.1 Full living-settlements requirements retained

| ID | Required outcome |
| --- | --- |
| R01 | NPC rulers make their own governing, diplomatic, economic, and military decisions; players can influence them. |
| R02 | The ruler has executive authority; officials execute mandates. Preserve existing constitutions and elections, without imposing a new universal council veto. |
| R03 | Influence uses trust, friendship, family/marriage, verified service, office, secrets, threats, and favors. Donations help the economy but do not automatically purchase political influence. |
| R04 | Political quests and commitments integrate with required MCA: Quests and optional MCA: Conversations; equivalent core actions remain available without Conversations. |
| R05 | NPCs recruit, train, equip, supply, command, move, and recover real armies. Players may participate without managing every unit. |
| R06 | Deliver occupation, annexation, independence movements, rebellions, claimant civil wars, limited wars, alliances, and functioning peace. |
| R07 | Civilian and military production uses actual people, items, workplaces, storage, consumption, and delivery. Completed buildings never mint goods by themselves. |
| R08 | Settlement stockpiles centrally support residents, work, and armies. A complete private NPC household/business ownership economy is not required. Private player property remains separate. |
| R09 | Use a supported configured currency provider, preferably Custom Trade Currency, with emeralds as the fallback. |
| R10 | Routine production and trade continue in the background while the simulation server ticks. No progression during stopped-server downtime. |
| R11 | Each new major battle or political upheaval requires a nearby online player affiliated with an involved polity. An unrelated spectator does not qualify. |
| R12 | Once admitted, that bounded event continues after the qualifying player leaves or disconnects. Every subsequent major event needs its own admission. |
| R13 | NPCs plan and execute material-backed expansion, upgrades, and new settlement founding. |
| R14 | Valid warfare can kill combatants, damage military and civilian buildings, seize supplies, displace/capture/kill civilians, and affect player homes and possessions. |
| R15 | The complete experience requires MCA Reborn, MCA: Quests, Villager Recruits, and Villager Workers. |
| R16 | Townstead is optional with a complete internal simulation equivalent for its relevant contributions. Crime, Reputation, Capitals, Conversations, Living Villages, and Mob Compatibility remain optional. |
| R17 | Population grows through real births, migration, and limited generated immigration. Preserve existing person and family identities. |
| R18 | Deprivation causes hunger, reduced production, unrest, emigration, or desertion, **never deprivation deaths or silent deletion of people**. Combat remains consequential. |
| R19 | Design and measure primarily for 5–15 active settlements and a few players; additional saved settlements must remain intact and receive fair scheduling. |
| R20 | Support independent-settlement starts and established kingdoms supplied by datapacks. |
| R21 | Enroll recognized settlements in existing saves automatically and resumably, preserving governments, private ownership, people, and history. |
| R22 | In-world interactions and management screens expose the same authorized operations, with clear reasons, costs, and results. |

### 2.2 Decisions confirmed for this update

| ID | Required outcome |
| --- | --- |
| N01 | The full R01–R22 scope ships in 0.4.0, together with these additions. |
| N02 | Tax NPC settlement production and trade, and registered player residents and businesses. Visiting merchants were not selected as a separately taxable population. |
| N03 | Negotiated and militarily imposed vassalage retain a local ruler/government while imposing explicit obligations. |
| N04 | After warnings and a grace period, unpaid player taxes may lead to fines, seizure, arrest, and outlaw status. Implement the whole progression. |
| N05 | All applicable taxes continue normally while the server runs, including when the taxpayer is offline. Do not add an inactivity suspension or debt cap that negates this decision. |
| N06 | Deliver prison infiltration and captive rescue, military-supply sabotage and cargo theft, kidnapping, and assassination of political or military targets. |
| N07 | Scouting, secrets, evidence, favors, and existing political influence remain included. A separate recruitable informant/double-agent network was not selected and is not a release requirement. |
| N08 | Use War N Taxes as conceptual inspiration with an independent implementation and original content. |

All numerical values below are **proposed, configurable starting defaults**, not additional user answers or measured balance claims. Document final defaults and test their interactions.

## 3. Inspiration and original adaptation

Use the reference to identify problems worth solving, then design solutions around Kingdoms' existing identity and the requirements above.

| Reference concept | MCA: Kingdoms adaptation |
| --- | --- |
| Tax pressure and morale [W-tax] | Published fiscal ordinances, item-backed assessments, service delivery, grievances, and appeals. |
| Army costs and war funding [W-overview] | A military appropriation reserves actual supplies and currency; shortages change feasible orders. |
| War exhaustion and recovery [W-exhaustion] | Explainable weariness from casualties, service disruption, prolonged mobilization, and broken promises. |
| Occupation and tribute [W-occupation] | Separate military control, sovereignty, private ownership, and a reciprocal vassal charter. |
| Intelligence missions [W-spies] | Named operatives, dated evidence, bounded knowledge, real objectives, and extraction. |
| Investments [W-investments] | Paid construction, training, staffing, and maintenance that produce observable capabilities. |
| Raids and sieges [W-war] | Limited objectives against actual stores, routes, defenses, and command positions. |

Do not copy source, algorithms line-for-line, assets, UI layouts, localization text, mission prose, data files, balancing tables, packet structures, or database layouts from War N Taxes. Do not decompile it to reconstruct an implementation. Keep a short provenance record identifying the high-level inspirations and the original Kingdoms designs. Implement against Kingdoms and documented companion contracts; neither War N Taxes nor MineColonies becomes a dependency.

Do not import unrelated reference features just to increase the feature count. PvP arenas, competitive leaderboards, owner-inactivity colony confiscation, fixed-life war matches, automatic map restoration, and flat building-generated money are outside this release. The user's chosen living society and lasting consequences take priority.

## 4. Verified baseline and consequences for implementation

| Current evidence | Implementation consequence |
| --- | --- |
| 0.3.1 has stable settlement identity, redirects, civic residence, governments, offices, treaties, elections, dynasty/court, development, manuscript interfaces, and optional adapters. [K-readme] | Extend these systems and their IDs. Do not replace the political database or discard the existing UI. |
| `DevelopmentService` explicitly describes its economy as abstract goods/trade without real money or taxation. [K-development] | Physical stockpiles, treasury, production, taxes, and caravans are substantial new work. Existing abstract goods cannot become withdrawable resources. |
| `DevelopmentTemplate` caps small works at 64 blocks and excludes functional homes/workplaces/storage. [K-template] | Introduce staged functional-building definitions; merely increasing a constant is insufficient. |
| Most government and campaign actions accept `ServerPlayer`; some lawful succession paths already differ. [K-government], [K-campaign] | Introduce server-validated actor authority and reuse proven lawful transitions. Do not impersonate an online player for NPC decisions. |
| Evolution currently credits opportunities through player presence and can pause regional progress. [K-evolution] | Implement a distinct start-only major-event admission gate; routine simulation must not depend on regional spectators. |
| `PoliticalPartyRef` already distinguishes civic kingdom governments from Living Villages realms. [K-party] | Preserve this distinction and migrate to stable native polities without conflating culture, realm, or provider faction. |
| Current target protections and native military checks are narrower than the requested destructive simulation. [K-target] | Add scoped event policies and preserve operator choices; avoid a global protection bypass. |
| 0.3.1 adds a durable identity outbox, player-save-confirmed item operations, and construction reconciliation. [K-durability], [K-inventory] | Build upon these newer protocols. Older handoff suggestions must not regress them. |
| Current Townstead integration is chiefly observational; its documented government/storage transaction gaps remain. [K-townstead-proposal] | Implement audited cooperation or coordinated public contracts, not imaginary write APIs. |
| Historical acceptance used exact jars, including local companion builds. [K-companions] | Prior test results do not certify the new complete simulation or publicly available jars with similar version strings. |

### 4.1 Companion findings that change the old plan

| Provider and inspected source | What is actually available / required action |
| --- | --- |
| Recruits `0acc0187…`, metadata **1.16.0** | Governor module/context APIs and simulated travel now exist. `IGovernorModule` still marks unloaded-claim callbacks as not called. Treasury methods operate on loaded containers; the reported treasury count is cached. These are useful candidates, not a complete background economy or durable cross-mod transaction API. Certify an adapter for the actual jar; current Kingdoms' exact 1.15.2 military gate cannot simply be relaxed. [R-module], [R-context], [R-travel], [R-metadata] |
| Workers `7f36c7d4…`, metadata **2.1.0** | Worker entities now expose governor-claim/work-area assignments. Audit the actual release artifact, native task ownership, production support, and inheritance before binding. Preserve worker-specific interaction. [V-worker], [V-metadata] |
| MCA Quests `784f5d5b…` | The inspected default branch still has the legacy institutional consumer and a payment contract constrained to a single emerald reward. Add or reconcile namespaced consumer migration and treasury-backed replay-safe rewards. Do not remove the guard without replacing its protection. [Q-api], [Q-payment] |
| MCA: Crime `719fc401…` | Public API v2 supplies legal/custody views, events, jurisdiction evidence, currency registration, and named clemency operations. It is not a general external warrant/arrest/seizure mutation API. Add a scoped public transaction contract for this update. [C-api], [C-custody], [C-events] |
| MCA Conversations `184f8095…` | Generic `EVENT_OBSERVED` commitment handling remains unavailable in the inspected resolver. Provide a versioned political commitment bridge rather than assuming generic observation works. [D-commitment] |
| Custom Trade Currency `28841f41…` | The documented public boundary handles merchant conversion and profiles, not government banking. Add a physical currency-description contract or certify a narrow adapter; avoid depending casually on internal managers. [M-currency] |
| Townstead `c0c1634c…` | Forge source pins MCA 7.7.1-beta.5. WorkApi exposes reads; unloaded VillagerRecord values are last-seen state. Snapshot access alone cannot drive live background work. [T-build], [T-work], [T-record] |

These are source observations, not certification that any source-head version is published or that its jar matches. Keep **accepted metadata**, **inspected source**, **artifact ABI/hash**, and **runtime-tested tuple** as separate manifest fields.

## 5. Architecture and authoritative ownership

Implement server-scoped services behind the existing Kingdoms service boundary. All world/provider mutations run on the logical server thread. Expensive pure planning may use immutable snapshots off-thread, but every proposed action revalidates permissions, revisions, resources, and provider epochs before committing.

### 5.1 Responsibilities

| Proposed responsibility | Canonical ownership |
| --- | --- |
| Society coordinator | Simulation clock, bounded scheduling, feature status, due queues, executor leases. |
| Settlement service + polity registry | Stable settlement IDs, realm IDs, membership, culture references, redirects, enrollment. |
| Existing political services + actor policy | Offices, lawful authority, succession, mandates, treaties, decisions and public history. |
| Ruler planner + official dispatcher | Goals, proposals, reasoned choices, delegated plans and their progress. |
| Population/workforce service | Person references, residency, availability, employment, migration, custody transitions. |
| Stockpile/transaction service | Exact stack custody, inventory identity, reservations, escrow, durable transfer outcomes. |
| Production/trade/development services | Work orders, supply chains, quotes, shipments, construction stages and completion evidence. |
| Fiscal service | Ordinances, taxpayer enrollment, assessments, payments, appropriations, arrears and collection cases. |
| Existing warfare + conflict service | Campaigns, bounded battles, goals, logistics, occupation, peace and consequences. |
| Major-event gate | Start eligibility and durable admission; never a player's approval of an NPC decision. |
| Intelligence/mission service | Authorized knowledge, evidence, operatives, covert plans and objective outcomes. |
| Selected companion adapters | Native behavior and provider-owned state, through explicit capability and ownership contracts. |

One fact has one writer. In particular, prohibit double hunger drain, duplicate wages, duplicated taxation, competing harvest executors, two custody owners, or two governments appointing the same crown.

### 5.2 Culture, polity, residence, and property

Separate cultural definitions from political realms. Serenum, Lunari, Madera, Anemosia, Yew, Shimaguni, and datapack cultures remain available as names/architecture/heraldry/customs; two independent towns of the same culture must still have different governments, diplomacy, and treasuries.

Use stable realm identities and an explicit crosswalk from legacy kingdom keys, existing `PoliticalPartyRef` values, and provider factions. Existing established realms remain established during migration; an empty throne does not dissolve them. An existing world does not split merely because new-world independent starts are enabled. Bind settlement sovereignty separately from occupation and vassal obligations.

Generalize political-party references deliberately: a native polity and a Living Villages-backed realm require explicit origin/mapping, not accidental UUID equivalence. Update offices, dynasty, standing, treaties, quests, taxes and provider bindings together. Legacy APIs that accept only a cultural kingdom key must resolve through the preserved legacy association or report ambiguity; they must never choose the first of several independent same-culture realms.

Residence, registered taxable property, public property, native unit ownership, employment, and military allegiance are distinct. Registering residence does not authorize confiscating every chest in that village. Enrollment does not transfer privately owned Workers/Recruits to the state. Land access remains subject to existing claim/protection integrations.

For new worlds, default to independent settlements, with a selectable datapack-established mode. Realm seeds have stable IDs, explicit settlement selectors, conflict diagnostics, finite starting resources, and one-time application receipts. Reload never respawns the founding treasury or ruler.

### 5.3 Actors and permissions

Introduce a proposed `ActorRef` family for authenticated players, canonical NPC persons, and narrowly scoped system maintenance. A client cannot submit an arbitrary NPC identity or claim system authority. NPC action tokens derive from the current office/mandate, alive/custody state, polity, permitted action, and revision; neither an unloaded actor nor an offline player is automatically dead or deposed.

Extend existing authorization policies instead of bypassing them. Preserve existing player API entry points with adapters where possible. Give fiscal, military, diplomatic, intelligence, and legal roles distinct powers and budget limits. A clerk may prepare an assessment but cannot invent taxes; a marshal cannot spend the relief reserve; a spy handler cannot pardon a crime.

Respect Capitals-owned crowns and Living Villages-owned military state. If the installed provider cannot delegate a necessary action, implement a coordinated contract or expose a scoped unresolved integration state. Do not silently create a competing native crown. Complete-release certification must resolve required contracts for each advertised tuple.

### 5.4 Record conventions

Every operation needs a stable ID, owning realm/settlement, schema version, revision, causal operation/event, timestamp on the simulation clock, actor/authority evidence, and status. Sensitive records also require a disclosure policy.

| Record | Additional minimum fields / invariants |
| --- | --- |
| Person binding | Canonical person UUID, native-body binding/epoch, family reference, alive status, employer, assignment, whereabouts; no duplicate active body. |
| Inventory identity | Dimension, provider, owner, persistent store/entity ID, lifecycle generation, capacity and lease epoch; replacing a chest does not inherit old custody automatically. |
| Economic operation | Exact stacks and money profile, source/destination, reservations, save evidence, outcome receipt and recovery status. |
| Tax ordinance | Jurisdiction, liable classes, basis, rate, exemptions, effective period, review/expiry, authority and published version. |
| Assessment | Taxpayer and period, frozen ordinance, basis receipts, fractional remainder, principal, fine schedule, credits and collected amount. |
| Collection case | Assessment IDs, notices, deadlines, appeal/installment terms, warrant, permitted assets, custody provider and resolution. |
| Vassal charter | Both realms, frozen clauses, obligations, protection promises, term/review/breach rules, admission and history. |
| Campaign/battle | Goals, parties, roster/cargo, admission, seed, objectives, damage/casualty/custody receipts and terminal result. |
| Covert mission | Sponsor, handler, operatives, target snapshot, mandate, objective, route, equipment, known facts, admission and extraction. |
| Evidence/knowledge | Underlying fact or contested claim, provenance, observation time, discoverers, confidence, disclosure grants and expiry. |

## 6. Shared time, scheduling, and persistence

Use a persisted monotonic simulation clock advanced by actual server ticks. One proposed simulation day is **24,000 ticks**. Calendar time remains a separate presentation input. Sleeping, daylight changes, `/time set`, clock corrections, reconnects, and restarts must not duplicate or skip tax periods. A stopped server or genuinely paused simulation accumulates no elapsed simulation time.

All applicable fixed taxes, deadlines, and policy periods advance while the server ticks, whether a taxpayer or ruler is online. Production/trade taxes depend on actual activity; no sales means no sales tax, which is not an offline exemption. Catch up overdue scheduler work in bounded batches without forgiving periods or issuing duplicate bills.

Checkpoint the clock epoch together with durable period cursors or a verifiable ordering contract. If a restored clock is older than committed assessments/events, reconcile the inconsistency before admitting new effects; do not reset their deadlines or issue old periods again. Long quiet spans may be aggregated analytically only when the frozen rate and interval semantics prove the same liability.

Preserve 0.3.1's durable store implementation: staged writes, atomic replacement without unsafe fallback, last-known-loadable backup, refusal on corrupt/future schemas, and truthful health reporting. Settlement identity outbox consumers must be extended for fiscal, polity, population, custody, cargo, and mission references.

Atomic replacement of one SavedData file does not make an inventory/entity/chunk transaction atomic. Retain player-inventory markers saved with inventory, including the single-player owner's `level.dat` path. Unconfirmed deposits cannot fund irreversible work. Extend operation-specific protocols for containers, entities, shipments, taxes, warrants, and provider state; verify each persisted boundary.

Represent economic operations as durable intent, reservation, custody transfer, application, and committed outcome, with explicit cancelled, blocked, and recovery-required branches. At every boundary, identify exactly who owns every stack. On uncertain delivery, inspect/read back the existing operation; do not send another payment or refund speculatively.

Keep a durable outbox for committed external effects and per-consumer inbox/deduplication records. Acknowledge a companion receipt only after local effects are durable. Reference-aware retention must keep IDs still used by taxes, quests, custody, treaties, missions, and recovery. Pruning history cannot make old effects replayable.

## 7. A physical civilian and military economy

### 7.1 Stores, reservations, and custody

Provide registered stores for food, materials, workshop inputs, tools, military equipment, treasury funds, and relief supplies. A settlement may use several locations; their position, capacity, permissions, and access matter. Public designation requires actual ownership or a verified delegation. Existing private containers are not automatically enrolled.

Use exact ItemStack identity, count, NBT, damage, enchantments, maximum stack size, and container remainders. Planning categories such as grain or timber group alternatives but do not replace the actual stacks. Count double chests and overlapping storage areas once. Monitor hoppers, pipes, manual extraction, container destruction, replacement at the same position, claim changes, and locked access.

Show separately: present stock, reserved stock, unconfirmed deposits, cargo in transit, escrow, available stock, and forecast output. A promise of future production is not spendable stock. Do not count a shipment in both towns. Reservation validation is mandatory immediately before extraction and consumption.

Supply a Kingdoms-owned transactional stockpile implementation suitable for loaded and background execution. Ordinary third-party containers may join only through a certified safe ownership/transfer contract; otherwise use them while loaded or move goods into mediated custody first. Do not maintain a writable cache of an arbitrary unloaded chest.

For transfers, reconcile the exact multiset across source, carrier/escrow, destination, legitimate drops, and destruction. For production, reconcile declared ingredients, fuel, tool damage, remainders, outputs, and waste. Minecraft world sources, player imports, loot, approved mint recipes, and finite immigrant starting possessions remain explicit sources; the economy is not falsely described as a mathematically closed system.

Destination-full, inaccessible store, broken path, invalid recipe, and uncertain provider-save outcomes produce waiting/recovery states with specific reasons. Cancellation refunds only unconsumed, verifiably owned stock. A destroyed store yields one accountable outcome, not both replacement items and native drops.

### 7.2 Currency and financial meaning

Use checked integer amounts and a stable currency descriptor: provider ID, profile ID, semantic revision, accepted stack matcher, denominations, and physical backing. Default resolution is explicit operator choice, otherwise supported enabled Custom Trade Currency, otherwise an explicitly supported configured provider, otherwise emeralds. Diagnose competing providers deterministically.

The treasury balance is a view of actual money in verified custody. Budget allocations reserve money but do not create it. A receivable, tax bill, fine, promised subsidy, or expected tribute is not an asset that can be spent as coins.

Add an additive CTC public snapshot/notification API if required; do not assume merchant conversion is a government wallet. Support nondecimal denominations and exact change. Fractional tax liabilities may be recorded rationally, but physical settlement uses representable currency amounts; carry fractions rather than rounding every transaction in a profitable direction.

Frozen obligations retain their currency meaning if a provider or profile changes. Pause the affected settlement/payment path for explicit reconciliation; never turn one old coin into one emerald merely because the provider disappeared. Currency conversions require published rates, actual consideration, and receipts. Handle coin containers through provider-supported semantics rather than arbitrary recursive NBT edits.

Separate taxes, transfers, payroll, trade, gifts, fines, compensation, and refunds in the ledger. NPC wages, where used, come from the employer's funds and enter an actual person/payroll custody account; consumption and stockpile provisioning need not require a private household economy. Do not invent a second wage or upkeep loop beside native Recruits/Workers behavior.

Finite initial liquidity is allowed only through an explicit one-time new-world seed or legitimate existing source. Existing saves gain no coins from abstract development totals. Unfunded contracts remain unfunded; rewards are never minted to make a demonstration appear functional.

### 7.3 Required production chains

Ship playable data and actual execution for every row; interfaces alone are insufficient.

| Chain | Required work and inputs | Observable outputs and constraints |
| --- | --- | --- |
| Food | Real cultivation, fishing/gathering or livestock activity; seed/stock, tools, suitable sites, cooking fuel and vessels. | Meals, seed reserves, food stock, army rations; incomplete work does not generate food. |
| Water | Valid collection/access, containers or supported supply infrastructure, transport and consumption. | Population/work needs with a tested internal fallback; no duplicate Townstead consumption. |
| Timber | Surveyed trees, tools, felling, collection, replanting and processing. | Logs, boards, fuel and construction inputs; no endless output from a decorative sawmill. |
| Stone and metals | Finite surveyed deposits, excavation, hauling, smelting and fuel. | Blocks, ore, ingots and depleted sites that need replacement. |
| Tools and equipment | Valid recipes, actual workstations, ingredients, labor, tools/fuel and repair costs. | Civilian tools, armor, weapons and ammunition; recruitment does not conjure equipment. |
| Civilian services | Actual staffed facilities, supplied meals/rest/service capacity and maintenance. | Better functioning villages, training and recovery, with explainable shortages. |
| Construction and repair | Reserved materials, builders, safe plots, staged placements and final validation. | Functional buildings and repaired damage, not a completed-progress bar beside an unchanged ruin. |
| Military logistics | Muster stores, real equipment/ammunition, ration delivery, transport and recovery. | Army readiness, resupply limits, retreat and demobilization. |

Implement audited crafting/smelting/repair executors for the supported baseline. Respect catalysts, recipe remainders, fuel remainder items, damaged/NBT ingredients, tag alternatives, byproducts, and recipe reloads. An arbitrary modded machine or hands-on minigame is not automatically automatable just because its recipe exposes a result.

Each person has one active execution lease. Children, captives, wounded people, migrants, resting workers, and soldiers on assignment are not spare labor. Use work shifts, travel, training, skill, workplace capacity, and rest. Award progression for verified work/practice, not every planning tick.

Prioritize emergency food, food-production tools, replacement labor, and repair of essential infrastructure. Keep a configurable civilian workforce floor during mobilization. A planner must not conscript every farmer and then treat the resulting shortage as an unavoidable external disaster.

### 7.4 Trade and caravans

Trade compares genuine surplus and demand after local reserve commitments. Quotes specify exact goods, currency, quantity, expiry, route, transport capacity, delivery terms, loss allocation, and price bounds. Prevent self-trading loops, wash transactions that inflate taxable revenue, duplicate orders, and unlimited shortage markups.

Default settlement flow: reserve buyer funds and seller goods; commit the contract; place the real cargo under a carrier's custody; travel; verify delivery; release payment once. Authored prepayment or split-delivery contracts can extend this through explicit terms. Loss produces the contracted liability or recovery work, not automatic replacement goods.

Use actual Workers couriers/merchants where supported. Every caravan has a manifest, person roster, cargo, route, travel state, and capacity. It may wait, reroute, shelter, turn back, or request an escort. A stalled bridge or damaged road must affect a real route. Travel is not teleportation between containers.

Provide local market actions for players and NPC procurement through the same transactional path. An unregistered visitor may buy from a taxable registered business; the business's proceeds can be taxed without making that visitor a taxpayer or charging an unselected visitor toll.

### 7.5 Loaded and background execution

Use the same canonical people, jobs, inventories, cargo, and clock in both modes. Background operation is required, but force-loading every town is not the implementation.

Handover sequence:

1. Stop admitting work for the affected person/site/store and freeze its current lease.
2. Finish or journal in-flight native mutations; capture authoritative inventory, health, equipment, progress, orders, and whereabouts.
3. Persist the new custody/execution epoch and provider acknowledgement.
4. Enable the background executor only for prerequisites under its verified authority.
5. On reload, reconcile committed work and retire the background lease before native AI or containers become usable.

Background manufacturing can consume reserved real inputs at validated workplaces with available labor. Harvesting also needs a finite resource-site model, exclusive resource reservations, and a world-reconciliation journal. Farming needs real plot/seed/replant state and growth constraints. Unsurveyed terrain cannot generate resources.

If an external loader materializes the area, reconcile before its entities/blocks run. Detect stale snapshots and player edits; do not overwrite a new house with an old mining plan. Where authority cannot be established, that particular job waits while other work proceeds. The delivered default chains must nevertheless have functioning background paths; pausing every important chain is not R10.

Evaluate Recruits' new simulated travel as a possible native implementation, but certify its packing, persistent identity, entity-NBT custody, materialization, and crash behavior before using it. Its existence does not establish a battle or production simulation. Prevent the Kingdoms executor and native travel manager from simultaneously owning the same units.

## 8. Population, relationships, and Townstead parity

### 8.1 Preserve each person

Use MCA's canonical person/family evidence. Preserve names, appearance/genetics, relationships, profession, XP, equipment, memories, ownership, obligations, and civic history through promotion, worker assignment, recruitment, migration, capture, and release.

If native worker/recruit execution requires another entity type, implement an audited person-to-body binding and a journaled one-to-one transition. Do not create a worker while leaving a second version of the same MCA person alive. Do not require optional Mob Compatibility to supply core identity preservation. Maintain family/social continuity through a supported bridge or coordinated provider change.

MCA remains the owner of marriage, pregnancy, and birth evidence. Never run a second birth counter alongside it. A background birth requires an audited commit producing one real child and the correct family links. Unload, travel packing, entity discard for handover, and a missing snapshot are not death.

Migration moves actual people/households with their surviving belongings, contracts, and debts. Decisions consider housing, food, safety, relatives, employment, and travel feasibility. Generated immigrants must have limited budgets, provenance, valid arrival, finite possessions, and capacity checks. A devastated town cannot instantly refill its population.

### 8.2 Nonlethal deprivation

Supply shortages can reduce work, create grievances, encourage emigration, cause resignations/desertion, and support unrest. They cannot kill or silently delete an enrolled person. Protect against provider starvation/dehydration damage and unpaid-unit despawn only for the managed deprivation paths. Do not cancel ordinary combat or unrelated environmental damage.

Test adverse provider settings, including Townstead lethal-needs configuration and Recruits starvation behavior. If a supported provider cannot express the required policy, implement and certify the adapter/companion change before release. A default config that happens to avoid starvation is not proof of enforcement.

### 8.3 Full internal equivalent when Townstead is absent

Select one owner per concern. The internal provider must deliver equivalent gameplay outcomes for the Townstead contributions used by this expansion, using original code and content.

| Concern | Required behavior with either provider arrangement |
| --- | --- |
| Food and water | Actual acquisition/consumption, shortages, readable needs, and nonlethal consequences. |
| Rest, shelter, energy | Beds/home capacity, work/rest routines, recovery and interruptions. |
| Schedules | Persistent work, meals, meetings and free time with workable travel. |
| Work and production | Real worker execution and stock transactions, rather than read-only orders displayed as completed work. |
| Skills and training | Supported progression from verified practice, prerequisites and capacity. |
| Building services | Valid completed buildings, staffing, access, supplies and damaged-service state. |
| Community wellbeing | Separate service satisfaction, personal morale, political grievance and legitimacy. |
| Social context | Family ties, meetings, relationship evidence, recent experiences and influence inputs. |
| Calendar/customs | Effective schedules and authored observances needed for village life. |
| History and news | Committed facts, filtered narrative signals, deduplication and clear provenance. |
| Life stages | The same MCA-backed birth/age/family identities and eligibility checks. |
| Government coordination | One political authority for each realm; no competing shadow government. |

Townstead WorkApi reads and last-seen records do not authorize external orders, storage withdrawal, or unloaded progress. Extend the public API where necessary, including idempotent order/consumption transactions, execution leases, political ownership, and correlated event delivery. Use the current Kingdoms upstream proposal as a starting point, not proof those contracts have shipped.

Respect explicitly disabled provider mechanics. Townstead absent selects the full internal provider; Townstead present with a mechanic intentionally disabled is not permission to secretly run a duplicate replacement ticker.

Provider add/remove/upgrade requires quiesce, snapshot, reconcile, epoch switch, and resumption. Keep dormant provider-specific state for reinstall. Test no double meals, wages, output, XP, births, taxes, or appointments.

## 9. Native work, construction, and expansion

### 9.1 Native control

Classify Workers before generic Recruits: inheritance must not turn a civilian worker into a military recruit or open the wrong interface. Keep owner commands, work-area tools, native menus, and held-item/sneak interactions accessible. Add civic interaction through a clear additional action rather than overriding every click.

Government employment is an explicit lease distinct from native player ownership. A ruler does not inherit the player's private followers. Implement realm-authorized work and team/area access without granting blanket operator permissions or using an uncontrolled fake-player identity. An authorized player's direct order can temporarily override an assignment with an explicit resume/cancel policy.

Audit native upkeep, payroll, governor taxation, hiring, free recruitment equipment, and chunk loading. Select one executor/payment owner and scope changes to managed units. Recruits governor budget reservations do not themselves remove money, and its loaded-container operations are not durable acknowledgements. Avoid treating cached balances as authority to spend.

### 9.2 Functional construction

Add a versioned staged building format alongside legacy civic works. Define footprint, entrance, connections, orientation, terrain/foundation policy, exact bill of materials, stages, work positions, functional blocks, service capacity, validation, and repair information.

Ship original culture-aware variants for at least housing, food stores, farms, water access, basic processing/crafting facilities, barracks, public administration, military stores, detention space, defenses, and roads. Use existing cultural palettes and provide a functional generic fallback for added cultures. Architecture must not replace the user's existing buildings.

Work lifecycle: choose a demonstrated need; survey a bounded safe site; reserve materials/labor; assign a real builder; execute foundation/frame/enclosure/fittings stages; verify world state and saves; register function. A blueprint preview shows blocked areas, required materials, expected services, and the responsible office.

Handle beds/doors and other multiblocks, orientation, support, neighbor updates, POI registration, safe empty container initialization, and block-entity lifecycle deliberately. No pasted schematic inventories, commands, entities, or free items. If a provider's paid-building path bypasses materials, do not use that shortcut for simulation construction.

Extend the 0.3.1 block journal with operation-specific state fingerprints and acknowledged material consumption. A block that looks similar by registry ID may differ in orientation, contents, damage state, or ownership. Completion requires actual functional evidence; a native completion event alone is insufficient.

Preserve existing construction journals, donations, refunds, permissions, and blocked-project explanations. Cancellation refunds only unused material; repairing a destroyed building consumes new supplies. Routine expansion must respect private builds and claims; wartime destruction has its own explicit authorization.

### 9.3 Founding and growth

Rulers forecast housing, work, services, land, and supply pressure. Improvements should solve those needs before arbitrary prestige projects. Expansion requires suitable surveyed terrain, workforce, tools, transport, and capacity to maintain the resulting settlement.

A founding expedition takes actual migrants, food, equipment, and materials to a valid site. A camp becomes a settlement only after real recognition criteria are met. Persist a founding operation and feed evidence through canonical settlement discovery so repeated chunk events cannot create duplicates.

A new settlement receives a stable polity relationship, appointments under the applicable law, a real initial stock ledger, and discoverable history. It does not receive copied citizens, treasury, or military rosters from its parent. Abandoned or failed projects remain recoverable world outcomes rather than silently disappearing.

## 10. Taxation, public finance, and collection

### 10.1 Taxable parties and bases

Implement a taxpayer register with residency/business/property IDs, liable person or organization, jurisdiction, start/end periods, published terms, and payment preferences.

| Basis | Required implementation |
| --- | --- |
| NPC production | Assess a published share of verified net eligible output after recipe inputs/remainders and protected seed/subsistence reserves. Collect actual goods or the explicitly contracted equivalent, never currency conjured from building count. |
| NPC trade | Assess recorded realized transaction proceeds using a frozen rule; exclude internal transfers, refunds, transit custody and circular self-trades. |
| Registered player residence | Periodic civic dues under local law, continuing while the player is offline. Registration and jurisdiction are explicit records. |
| Registered player business | Tax actual supported business receipts/production and any separately published fixed license due. No guessed income from scanning arbitrary inventory changes. |
| Registered taxable assets | Identify property eligible for a published levy or collection warrant. Residence alone is not proof of title to every block/container nearby. |

Do not add a visitor tax, road toll, or tariff on an unregistered visiting merchant by default. Governed businesses still owe their own tax on valid sales. Sales outside a supported taxable business channel are not automatically discoverable; document observability instead of pretending universal income tracking exists.

For centrally managed NPC production, distinguish work/resident supply allocations from polity fiscal reserves. An internal allocation is an earmark or transfer of existing goods, not new wealth and not a second sale. Taxing a public farm must never duplicate its harvest. Private NPC household accounts are optional extensions, not prerequisites.

Avoid unintended repeated taxation along a single production chain. Give each output/transaction a basis receipt, choose the taxable stage, and track credits/exempt internal transfers. A pack can deliberately author multiple taxes, but the breakdown must show them separately. Currency income and in-kind revenue use separate columns.

### 10.2 Ordinances and policy changes

A fiscal ordinance defines jurisdiction, liable classes, rates/bases, reserve protections, rounding, exemptions, collection periods, grace, fines, appeal rules, authorized collectors, and sunset/review conditions. Show its effective date and estimated burden before a player registers or a ruler adopts it.

Changes apply prospectively at a specified simulation period; do not retroactively reprice an issued bill. A wartime emergency levy has a stated purpose, expiry/review, and maximum authorized duration unless lawfully renewed. Preserve every effective version needed to explain historical assessments.

Support granular settings with original policy presets such as Relief, Civic Works, and Mobilization. Presets configure actual rates, budgets, and service priorities; they do not multiply tax revenue out of nothing. Rulers may modify individual values within law, mandates, and server bounds.

Citizens respond to burden, fairness, visible services, hardship, corruption evidence, and fulfilled promises. Higher taxes need not cause an immediate universal morale penalty if a town receives valued protection and food. Conversely, low tax does not magically solve missing housing. Keep service satisfaction, grievance, treasury health, and ruler legitimacy separate.

### 10.3 Assessment and offline progression

Use deterministic unique keys such as taxpayer + jurisdiction + ordinance epoch + period + basis type. Aggregate taxable source receipts once; persist a period cursor and fractional remainder. Split transactions, reconnects, and repeated chunk loads cannot reduce or multiply liability.

Example: at a 5% business rate, twenty sales of one emerald and one sale of twenty emeralds ultimately owe the same one emerald. Carry fractions between assessments until an exact physical payment can be made; do not round each small sale down forever.

All applicable fixed dues, accumulated activity taxes, notices, grace deadlines, and collection eligibility continue on the simulation clock while a player is offline. There is **no default inactivity cap, offline exemption, or reconnect reset**. Do not create fictional sales for an inactive business, but continue its published fixed dues.

A notice is served through a durable civic inbox plus available in-world/posting presentation. Record issue/service ticks, delivery channel and content version; an offline recipient receives a digest on return. The deadline does not wait for the next login or require clicking an acknowledgement. Existing residents receive a prospective migration notice and initial grace interval; never levy pre-0.4.0 periods.

Changing residence or closing a business stops future applicable dues at a defined boundary, without erasing existing assessments. Do not backdate a closure or let a player deregister/re-register to duplicate grace or shed debt. Preserve debts through name changes, player death/respawn, capture, leadership changes, and settlement redirects.

An enrollment conflict or unavailable currency/provider produces a clearly identified blocked operation, not silently lost liability. Where the base can still be determined safely, record assessment separately from collection. Unknown income must remain unknown, not estimated as a punitive windfall.

### 10.4 Payment, public use, and explanation

Players can inspect a complete bill, pay in person or through Kingdom Tasks, make partial payments, prepay, designate a bounded autopay purse, request installments, appeal, or perform an approved public-work commutation. Payment requires real funds/items; employment quests must deliver actual value before debt is credited.

Autopay draws only from expressly registered, technically supported custody. It can operate offline for that registered store/account. Do not edit an offline player's arbitrary inventory file or seize an ender chest as a shortcut. An available balance shown to a client is never an authorization to withdraw.

Every payment links to assessments and a transaction receipt. Default allocation is oldest enforceable debt first, with an explicit player allocation choice where allowed. Apply accepted installment terms and hardship relief prospectively, preserve the audit trail, and prevent a payment plan from silently erasing principal.

Expose revenue use: food reserve, essential maintenance, civilian payroll, public works, military appropriation, relief, and treaty obligations. A budget reserves existing funds and can explain a blocked expense. An army with an empty cash allocation is not automatically defeated if it still has food, equipment, and loyal unpaid troops; the ruler must respond to the actual problem.

If a paid delivery/reward is later compensated, reverse or credit the associated tax basis idempotently. Do not create a refund greater than money actually collected. Public reimbursements, returned escrow, donations, and loans are not automatically taxable business revenue.

### 10.5 Graduated enforcement

Deliver the user's selected consequences through an explicit case lifecycle:

| Stage | Required behavior |
| --- | --- |
| Issued | Explain legal basis, amount, period, due date, payment route and appeal. |
| Due / grace | Notify once at meaningful milestones; allow payment, approved installments and correction. |
| Delinquent | Add the published fine once per defined installment/period; document why and how to cure it. |
| Collection authorized | Validate current official authority, jurisdiction, notice/grace history, appeal status and outstanding balance. |
| Seizure | Execute a warrant against enumerated eligible registered assets; record custody, valuation and debt credit. |
| Arrest eligible | A valid persistent warrant permits lawful detention under the configured policy and real custody capability. |
| Outlaw status | Escalate through a recorded local legal decision after the defined persistent default/evasion conditions. |
| Resolved / corrected | Revoke satisfied warrants, return remaining escrow, restore affected service access and append correction facts. |

Use noncompounding, explicitly bounded fine increments as the starting policy; principal and new periodic dues still accrue without an inactivity cap. Never silently multiply the entire old balance every tick. Public service restrictions may accompany the sequence but must not make payment or appeal impossible.

Seizure requires a warrant with an amount ceiling, eligible assets, ownership evidence, territorial scope, and expiry/review rules. A chest at a debtor's approximate location is not proof of ownership. Respect third-party claims and permissions through supported integrations.

Move seized items into real accountable escrow. If debt is credited in kind, freeze the agreed valuation and count the credit once; later sale is asset conversion, not another tax payment. If credit depends on sale proceeds, retain the asset claim until a real buyer pays. Return surplus proceeds and unused seized property; do not mint change from an appraisal. For indivisible assets far exceeding debt, prefer another asset, an approved sale, or review rather than silently confiscating the excess.

Registered asset collection can proceed while the debtor is offline when ownership, access, and durable custody are verifiable. Do not force-load an unlimited area to search for assets. Never spawn a fake offline player for arrest, kill them in absentia, or teleport a returning player into prison merely because they logged in. The warrant persists; responders act on the real player within valid jurisdiction.

Outlaw status must be scoped, explained, reversible on lawful resolution, and distinguished from every realm universally attacking the player. Default fiscal enforcement seeks surrender/detention; debt alone is not an automatic execution sentence. Combat resistance and unrelated crimes remain separate cases. Keep routes to paying, surrendering, appealing, negotiating, and clearing status.

Provide ordinary collection exemptions and exemptions granted by law as explicit records, not hardcoded hidden forgiveness. A ruler may forgive debt or grant relief within their authority; every such action records the fiscal cost and political consequence.

### 10.6 Crime integration and core legal capability

Crime remains optional. With it installed, use it as the physical/legal custody owner where certified. Its existing read views, public events and jurisdiction policy are valuable; they do not authorize setting wanted state, adding arbitrary debt crimes, or mutating internal NBT.

Add a versioned fiscal-enforcement/custody contract with operation IDs, authoritative jurisdiction and warrants, request validation, result status, durable receipt lookup, cancellation/release, payment/clemency correlation, and actor permissions. Scope it to supported cases instead of exposing unrestricted state setters. Consume committed/resolved events with deduplication.

Without Crime, implement a limited native civil-justice provider sufficient for fiscal warrants, fines, registered-asset seizure, surrender/arrest, real detention, escape/release, and local outlaw status. It must also support the captivity and rescue operations required by warfare. Do not market a read-only wanted icon as enforcement.

Detention needs a real valid place, custody records, belongings escrow, sentence/review limits, bail or payment terms where applicable, and reachable release mechanisms. Missing jail capacity blocks detention and produces another lawful response; it does not delete the person or place them inside arbitrary blocks.

Ordinary assessment and nonviolent lawful collection are not major battles and do not require a player witness. An armed seizure that becomes a staged battle, a mass uprising, or a politically consequential overthrow uses the central major-event gate. This distinction preserves both offline tax progression and the existing event-presence rule.

## 11. Autonomous rulers, officials, and civic life

Use persistent ruler traits and needs-driven planning: ambition, caution, generosity, commitment to promises, martial preference, family ties, public legitimacy, and personal trust. Consider food runway, housing, employment, treasury, burden of debt, border access, casualties, rivals, obligations, and credible grievances.

A planner evaluates legal feasible options against expected benefit, resource cost, risk, and relationship consequences. Publish the dominant reason in understandable terms: “grain lasts two days; importing is cheaper than mobilizing.” Use persistent seeds, cooldowns, hysteresis, minimum plan duration, and failure memory. Save/reload must not reroll personality or instantly reverse every policy.

NPC rulers decide without player approval. Officials organize procurement, appointments within mandate, tax collection, building, provisioning, diplomacy, intelligence, and recovery. Authority-sensitive work revalidates after death, capture, dismissal or succession; committed payments and completed deliveries remain valid.

Choose trade, lower mobilization, relief, repair, and negotiation when they solve a problem. A shortage is not automatically a war trigger. Rulers should understand that taxing the seed reserve can destroy next season's output and that a vassal without enough food is a poor source of tribute.

Players can request audiences, petition for projects or exemptions, propose officials, argue against a war, present evidence, offer service, call in favors, threaten disclosure, negotiate a grievance, or request protection. Success is a server decision based on context, not the text of a dialogue choice. A refusal gives a meaningful permitted reason without exposing secrets.

Use existing offices and cultural titles, extending rather than duplicating stewards, marshals, envoys, record keepers and court ranks. Keep family influence distinct from office authority. Donation alone grants neither a favor nor access to the treasury.

Make civic life visible: collectors make rounds, clerks work in offices, guards escort lawful detainees, quartermasters meet caravans, residents attend hearings, and damaged services change routines. These behaviors must be tied to real scheduled tasks. Provide short ambient reactions, public notices and village-news entries with sensible limits and no mandatory cutscenes.

Grievances arise from actual shortages, unequal burdens, corruption evidence, ignored petitions, failed protection, wartime losses, and broken promises. Responses include reform, relief, resignations, emigration, organized opposition, rebellion, or peaceful negotiated change. A festival spends actual supplies; a public promise creates an obligation that can later be judged.

## 12. Diplomacy, vassalage, and reciprocal obligations

### 12.1 General agreements

Extend existing proposal/counterproposal/acceptance/rejection/expiry flows. Freeze terms, validate each signatory's current authority, record obligations and breach evidence, and deliver effects once. Peace, alliance, safe conduct, access, resource agreements and commercial terms must have actual bounded effects.

Membership in an alliance is not ownership of another realm's troops, chests, citizens or private player assets. A treaty cannot silently grant permissions beyond its clauses. Revalidate pending orders and access when clauses expire or are revoked.

### 12.2 Vassal charters

A vassal retains its realm ID, local ruler/government, culture, people, treasury, debts and history. The overlord gains only the rights granted by the charter. Use a sealed in-world charter backed by the existing authoritative document system; a copied item is evidence, not a second treaty.

Support voluntary negotiation and terms imposed through a valid victorious conflict. The admitted battle/peace outcome must authorize the resulting subordination. Do not turn every defeated settlement into a vassal automatically if the war goal was a limited raid.

Required configurable clauses:

- Tribute: a fixed amount, a bounded share of eligible collected revenue, specified supply deliveries, or an explicit combination.
- Military aid: a bounded force/supply commitment and conditions for responding to a lawful call to aid.
- Protection: the overlord's reciprocal defense/relief promise, response expectations and breach remedies.
- Local autonomy: taxation, office appointments, internal law and succession remain local unless a specific permitted clause limits them.
- Access: precisely scoped troop transit, garrison or store-use rights; no general confiscation permission.
- Diplomacy: specified restrictions or consultation duties, with explicit existing-treaty precedence.
- Duration/review, renegotiation, release, breach, dispute, and independence terms.

Use an acyclic liege graph, one direct liege per realm, and a configurable bounded depth. Start with maximum depth three. Prevent self-vassalage, cycles, invalid cross-realm IDs, and simultaneous conflicting charters. A direct treaty does not automatically authorize every ancestor to levy the same resources or command the same troops.

### 12.3 Tribute accounting

For revenue-share tribute, default the base to eligible **collected** local fiscal receipts, excluding borrowed money, gifts, refunded payments, inventory conversions and tribute received from another vassal. A bill is not collected revenue. Freeze a receipt's contribution once; repeated transfers through treasury chests do not multiply tribute.

Do not double pledge the same supplies to local upkeep, tribute, and another trade. Distinguish assessed, reserved, shipped, received, late and disputed obligations. The vassal owes actual deliveries and the overlord spends only what has arrived. Interrupted convoys and partial payments use the same physical transaction system.

Example: a vassal collects 40 currency units locally and owes 15% qualifying revenue tribute. Six units become payable. Moving those coins between the vassal's stores adds no revenue. Receiving ten units from its own subordinate does not enlarge this default base. A later tax refund creates a prospective credit rather than silently rewriting a completed shipment.

Subsistence guarantees, maximum extraction, emergency relief and military exemptions are explicit charter terms with observable consequences. They are not unlimited free resources. An overlord can be harsh, but the resulting shortages, legitimacy loss and resistance must be real.

### 12.4 Failure, succession, and independence

Late tribute opens notices and negotiation, not instant annexation. Record material inability separately from refusal or proven diversion. Protection failures can support an appeal, reduced obligations, renegotiation, or an independence claim. Evaluate responsibility using committed events and the charter, not omniscient assumptions.

Vassal succession preserves the charter unless a legitimate clause terminates/reviews it. Overlord death, conquest, civil-war split, realm dissolution, and provider removal require explicit obligation reassignment or suspension. Never clone both the treasury and debt into successor realms.

Calls to arms ask for the contracted feasible contribution. Troops remain identifiable units with a recorded command lease and return conditions; the player's private units are not included without lawful enrollment. Nonperformance can breach a treaty but does not spawn substitute soldiers.

Voluntary release, renegotiation, independence wars, and restoration of local sovereignty must all work. Territorial or sovereign changes classified as major political events use admission even if reached through a treaty endpoint. A simple routine payment or ordinary alliance renewal does not.

## 13. Major events: admission, continuation, and boundaries

### 13.1 Central classification

Implement one consequence classifier and admission service shared by native simulation, optional integrations, commands, tasks, quests, and covert missions. A separate entry point must not evade the same rule.

Routine production, taxation, ordinary legal processing, procurement, planning, scouting, negotiation, appointments, and existing obligation payments can continue without a nearby player. New battles, destructive sieges, armed raids, major uprisings, forced sovereign transitions, and consequential hostile covert actions require admission.

For this release, classify the physical hostile execution of kidnapping, assassination, military sabotage, cargo seizure, and armed prisoner rescue as major mission events. Preparation, observation, negotiation and non-destructive infiltration can proceed beforehand. Do not use a starving blockade, damage-over-time sabotage, proxy bandits, or premature prisoner transfer to achieve a withheld objective before admission.

### 13.2 Eligibility

Recommended default: an alive, connected, nonspectating player in the same dimension within **192 blocks** of the event footprint, with server-verified residence, office, or explicit enlisted/service affiliation to a participating polity. An accepted mission or military service contract may grant a clearly disclosed service affiliation. A recorded participating ally can qualify; merely being friendly to a participant cannot.

Presence is not command authority and does not require a confirmation dialog. The NPC has already made its decision. A neutral spectator, an unaffiliated passerby, a remote ruler, or a client-supplied coordinate/affiliation does not qualify.

With no eligible affiliated player nearby, NPC-versus-NPC major events remain pending by design. Display this fact to authorized viewers. Keep preparations and ordinary society moving; do not invent a neutral-player fallback.

### 13.3 Durable lifecycle

```mermaid
flowchart TD
    P["Plan and prepare"] --> R["Ready"]
    R --> G{"Feasible and eligible player nearby?"}
    G -->|No| W["Wait or revise"]
    W --> R
    G -->|Yes| A["Commit admission"]
    A --> X["Execute bounded event"]
    X --> O["Commit outcome"]
    O --> H["Recovery and history"]
    O --> N["Prepare next event"]
    N --> R
```

Admission persists event ID, class, actor/parties, objective, footprint, roster/cargo/custody snapshot, seed, evidence of eligibility, resource commitments, allowed effects, consequence envelope, and stop conditions **before** irreversible effects begin.

Once admitted, do not continually require player proximity. The event continues when the player leaves, disconnects, changes dimension, or its chunks unload. Server restart resumes that same admitted event; it does not trigger stopped-server catch-up.

An event is one bounded battle/siege objective, covert operation, or political resolution, not an entire campaign or indefinite uprising. Set reinforcement limits and retreat/stalemate/timeout outcomes. A captured second settlement, new assassination target, new front, or later independent annexation decision requires another event.

Freeze permitted political consequences at admission. Applying the already authorized occupation or vassal settlement is part of completing that event and does not require the witness to return. Expanding the objective after admission requires new authorization/admission. Replaying a committed outcome is recovery, not a new political decision.

Pending events can be revised or cancelled as grievances, supplies, targets, and treaties change. Death, lawful verified succession bookkeeping, and reconciliation of an already committed result must not be artificially withheld to keep a nonexistent ruler alive.

### 13.4 Background continuation

An admitted event that unloads uses its actual persistent roster, health, equipment, ammunition, supply, route/terrain constraints, fortifications, custody and objective state. Persist the seed and bounded resolution steps. Reconcile actual casualties, native death/loot/family effects, surviving inventories, prisoners and damage before materialization.

Do not replace a battle with a fresh random victory roll, spawn replacement survivors, or let the native and background executors fight independently. Returning players resume the committed state. If a required adapter cannot prove safe handover/recovery, it is a release blocker for the advertised complete tuple, not a reason to report simulated casualties as real.

Ordinary defense against live vanilla mobs remains ordinary native behavior. Deliberately orchestrated raids or assaults cannot be relabeled as ambient mobs to bypass admission.

## 14. Armies, sieges, war exhaustion, and recovery

### 14.1 Forces and command

An army is a persistent roster of actual soldiers with commanders, roles, health, equipment, progression, allegiance, orders, supplies, and employment. Troops do not spawn from a strength rating. Recruitment/training requires eligible people, actual gear, wages where applicable, facilities, and time.

Respect adult eligibility, custody, private ownership, essential civilian labor and existing commitments. A military loan or vassal levy grants a bounded command lease, preserving the original owner and return conditions. Maintain existing Recruits transfer snapshots, vetoes and durable verification.

Use Recruits' native combat, formations and supported equipment behavior. Kingdoms directs strategic objectives, rally/muster routes, supply priorities, defensive positions, scouting, retreat and recovery. Certify any new doctrines against actual provider capabilities. Do not treat an existing escort or defend command as a complete autonomous war planner.

Readiness should explain actual blockers: missing food, ammunition, tools, armor, carriers, a commander, route access or funds. Give a forecast with confidence rather than a guaranteed victory percentage. No strategic teleportation, infinite ammunition, cloned equipment, or automatic replacement soldiers.

### 14.2 Campaigns and objectives

Campaigns contain explicit grievances/claims, declared parties, war goals, known targets, mobilization, negotiation status, admitted events, and settlement terms. Support defend, escort, intercept, limited supply raid, field battle, siege, relief, withdrawal and demobilization.

Sieges need understandable physical objectives: breach a defended access point, control a supplied command position, open a route, relieve a trapped force, or secure a specific strategic store. Holding a banner can help represent control, but an unattended object alone must not conquer a fully functioning defended realm.

Resolve objectives against defenders, control, supply, access and surrender conditions. Add routes for negotiated passage, evacuation, surrender, relief forces and retreat. A siege cannot run forever with unlimited reinforcements. Protect against spawn trapping and repeated immediate re-admission against the same defeated people.

### 14.3 Targeting and lasting consequences

For the full simulation profile, valid admitted conflicts support capture of capitals and the selected civilian/player-property consequences. Preserve explicit legacy operator restrictions during upgrade and explain their effective limits. Server/claim restrictions remain authoritative; use documented integration policies rather than blanket permission spoofing.

Every hostile effect needs causal event, actor/unit, parties, target relation, location, current truce/safe-conduct/custody state, permitted effect type, and a still-valid execution lease. Enemy team membership alone is insufficient to attack every civilian anywhere.

Implement:

- Real combat casualties and normal player death/respawn; native equipment drops and family consequences occur once.
- Captured supplies and loot as actual custody transfers.
- Bounded damage to defenses, military/civilian buildings, and eligible player property.
- Refugee flight, civilian capture, imprisonment, release/escape, and return with identity preserved.
- Accountable fire/explosion/breach effects with a damage journal, drops, and interruption recovery.
- Loss of building services, beds, production and route access until actual repair restores them.

Doctrine determines how an army uses these capabilities. Restrained rulers can spare civilians and prioritize surrender; brutal rulers may create different grievances and resistance. Do not make indiscriminate killing the default behavior of every soldier merely because civilian harm is supported.

Ceasefires, surrendered status, safe conduct, changed allegiance and new custody must invalidate stale attack goals at a defined committed boundary. Prevent friendly fire loops and repeated promotion of neutral family members into targets by association.

### 14.4 Weariness, morale, and war funding

Model distinct concerns:

| Concern | Evidence | Consequence |
| --- | --- | --- |
| Supply readiness | Actual rations, ammunition, equipment, transport and repair stock. | Limits feasible orders and duration. |
| Unit morale | Leadership, recent fights, fatigue, treatment, pay and cohesion. | Retreat, surrender, desertion and effectiveness. |
| Public war weariness | Casualties, disrupted work, displacement, taxes and campaign duration. | Grievances, petitions, recruitment resistance and political pressure. |
| Legitimacy | Lawful authority, fulfilled promises, perceived justice and credible outcomes. | Cooperation, claim strength and stability. |
| Financial position | Collected funds, reservations, wages and outstanding obligations. | Affordable procurement and contracts. |

Do not collapse these into one happiness meter or impose a duplicate output penalty for damage already disabling the workplace. A military appropriation reserves funds and supplies; it is not a reference-style abstract meter whose zero value instantly decides every war.

Rulers respond to exhaustion with peace talks, rotation, relief, tax changes, shorter objectives or demobilization. Recovery comes from peace, rest, rebuilt services, reunited people and fulfilled obligations. Use the simulation clock and actual repair/service evidence, not a real-world timer that erases every consequence overnight.

### 14.5 Occupation, annexation, rebellion, and civil war

Military occupation does not immediately rewrite culture, legitimate sovereignty, property titles, or every official. Maintain separate control, civilian administration, supply obligations and resistance. Occupiers need real support and capacity; a flag cannot sustain an unlimited army.

Annexation and fragmentation are explicit transitions preserving/reassigning institutions, offices, charters, courts, residence, routes, debts, contracts, quests and dynasty references. A conquered capital does not delete the entire realm. Incompatible authority becomes visibly invalid or enters reconciliation rather than silently erasing records.

Rebellions need people, organization, equipment, supplies, grievances and leadership. Civil wars need a plausible claimant/legitimacy dispute and actual allegiance splits. No random unlimited rebel army. Peaceful concessions, negotiated secession and reforms are valid outcomes. Starting a major uprising or sovereignty change follows the event gate.

Reconstruction consumes materials and labor. Generate relief, repair, resettlement, prisoner exchange, escort and recovery quests from actual need. Do not restore a pristine template, refill stores, or respawn dead residents for free.

## 15. Intelligence and covert operations

### 15.1 Knowledge, evidence, and mission authority

Separate world truth, NPC belief, player knowledge and disclosure permission. Reports contain observation time, source/provenance, confidence, known scope and staleness. Scouting can reveal approximate strength, visible stores, routes or defenses without exposing exact current inventories or hidden coordinates.

Secrets derive from actual simulated or explicitly authored facts: diverted supplies, a broken protection promise, unlawful orders, concealed preparations, or a witnessed conspiracy. Rumors remain contested; repeating one does not make it proven. Do not randomly assign crimes to existing villagers merely to populate intrigue content.

A mission requires a sponsor with valid authority, a lawful internal mandate or explicitly recorded clandestine authorization, a verified eligible target, real operatives/equipment, a bounded objective, and an outcome policy. Sponsor authorization does not make the act lawful in the target's jurisdiction or grant universal attack permissions.

Available targets include eligible NPC or player political/military figures and specifically identified military supplies/captivity objectives. Do not enumerate unknown people or secret prisons in a normal target picker. Default eligibility excludes minors and unrelated civilians as deliberate assassination/kidnapping targets; ordinary wartime consequences remain governed by section 14.

### 15.2 Mission execution

Proposed lifecycle: planned → resources reserved → traveling → observing/infiltrating → awaiting admission → executing → extracting → resolved, with abort, captured, failed and recovery-required branches. A target moving, dying, losing office, being released, or becoming protected must be handled explicitly.

Use real routes, access, proximity, line of sight where relevant, guard activity and operatives' limited knowledge. Native movement/combat executes visible missions. Store progress and seed so save/reload cannot reroll success. Background continuation is allowed only under the same admission and custody guarantees as warfare.

There is no instant “kill ruler” button or remote inventory deletion. Provide forecasts and risk explanations without revealing undiscovered defenses. A mission can be observed, interrupted, resisted, negotiated, aborted or escaped; extraction matters.

| Mission | Physical objective | Success evidence and consequences |
| --- | --- | --- |
| Prison infiltration / rescue | Reach the real holding location, overcome access/guards, release or transfer the named captive, and escort to a valid safe destination. | Captivity transitions once, original belongings are handled by custody records, captor/beneficiary responses and quest receipts reference the same person. |
| Supply sabotage | Reach a designated military supply/work/transport target and perform a bounded disabling action. | Consume operative equipment, alter actual stock/equipment/building/route state, record repair needs and evidence. A modifier alone cannot destroy nonexistent ammunition. |
| Cargo theft | Locate/intercept a real shipment and take what the operative can actually carry. | Transfer surviving exact stacks from the manifest; do not award full cargo to each participant or also let it arrive intact. |
| Kidnapping | Locate an eligible person, overcome resistance, establish custody, transport and maintain detention. | The same person becomes captive with their relationships/office status intact; ransom, exchange, escape, rescue and release remain possible. |
| Assassination | Reach and attack an eligible political/military target through a bounded encounter. | Confirm genuine death through the owning provider; trigger native drops, mourning, succession and investigations once. Failure can injure, expose or capture the operative. |

For a player target, an offline absence is not a body that can be killed, abducted or looted. Wait for a valid encounter and current knowledge. Normal player respawn remains in effect; death does not automatically erase citizenship, tax debt, political history or the polity.

Detection should arise from witnesses, access violations, suspicious behavior, guard searches, breached stores and physical evidence. Defense investments mean trained/staffed patrols, access controls, fortified storage, watch posts and investigative work; they do not grant omniscient knowledge of every mission.

A separate recruitment system for informants and double agents is not required. Existing witnesses, public contacts, relationship-based information and evidence gathering remain usable.

### 15.3 Custody, ransom, rescue, and succession

Use one custody ID and owner across war prisoners, kidnapped subjects, ordinary detention and provider handovers, while retaining the distinct legal reasons. Avoid two mods both restraining, transporting, releasing or paying ransom for the same person.

Captives remain persistent people. Record holding location, captor, responsible officer, physical restraints, belongings, health, legal basis, offers and release conditions. Captivity does not automatically transfer a crown, unit ownership or family ties. Existing regency/law can provide interim administration.

Ransom/exchange terms reserve actual money, items or reciprocal captives and complete through durable correlated transactions. Paying while transport/release is uncertain must not charge twice. Recovery cannot both retain the prisoner and report a successful exchange.

Do not let deprivation kill prisoners. Provide workable escape, rescue, negotiated release, pardon or exchange paths. A destroyed prison revalidates custody and triggers a real escape/transfer outcome instead of stranding invisible entities.

Assassination evidence is separate from the true perpetrator. Witnesses may know an operative without knowing the sponsor. Investigations, retaliation and Crime consequences use legitimately known evidence; server truth is not broadcast to every faction.

### 15.4 Privacy and presentation

Filter all projections on the server before paging, counting or formatting: screens, maps, dialogue options, labels, tooltips, notices, errors and ordinary debug output. A disabled “assassinate this secret ruler” option still leaks information. Operators can access an explicit privileged diagnostic path.

News can announce a death or rescue without exposing a hidden perpetrator. Detailed mission reports go only to entitled participants. Discovery/disclosure is its own durable action and may create betrayal consequences.

## 16. Quests, conversation, favors, and playable content

### 16.1 Correlated world contracts

Bind every dynamic job to a concrete domain instance: shipment, damaged building, tax case, captive, treaty obligation, investigation, founding expedition, or mission. Freeze issuer, beneficiary, authority, destination, target identity, accepted goods/currency, evidence requirements, and reward source.

The required completion flow is: inspect committed provider receipt; validate the accepted contract and target; durably apply each Kingdoms effect once; acknowledge the provider receipt. Use provider epoch + receipt ID + effect namespace as a deduplication key. A generic historical quest completion does not satisfy a newly created operation.

Physical delivery objectives must transfer the items actually consumed by the quest into the destination's custody once. Do not make a fresh copy from the completion notification. Rewards reserve treasury funds before offering a payable contract and record per-reward delivery progress. Full player inventory, death during payment, lost response, provider save failure, and reload must all preserve one outcome.

Coordinate Quests changes for the modern consumer name and legacy migration, capability negotiation, per-reward progress, custom currency, physical delivery receipts, and correlated domain objectives. Keep old accepted emerald-only commissions completable under their original frozen terms. Never change the reward JSON to custom coins and assume the legacy guard has become unnecessary.

Core jobs must work without Crime. Replace any accidental legacy dependency on Crime's paid-work legality with a proper native policy and optional integration, rather than treating every action as lawful or making Crime mandatory.

### 16.2 Influence and conversation

Conversations presents audiences, reactions, dialogue and remembered interactions; Kingdoms owns authoritative political facts, decisions, tax cases and favors. Add a versioned action/evidence/commitment bridge, using the existing keyed resolver approach rather than overwriting unrelated dialogue handlers.

Favor records need debtor/creditor, originating service, allowable obligations, limits, expiry/review, and one redemption result. A favor can obtain an audience, consideration, lawful concession, or bounded commitment; it cannot bypass resource, office, custody or treaty authority.

Keep rumor, evidence, genuine commitment and aspiration distinct. A ruler promising a bridge creates a trackable project obligation only when the promise is formally accepted by the relevant service. Do not parse prose into authoritative state or mark a commitment fulfilled merely because its line was spoken.

Without Conversations, provide the same actions through native official interactions, Kingdom Tasks and Quests, with concise contextual text. Without Reputation, preserve internal standing/influence. With it installed, synchronize relevant committed events once and respect its journal migration/cursor semantics.

### 16.3 Minimum original content set

Deliver functional data, localization, dialogue/action links and end-to-end tests for at least these scenarios:

| Scenario | Required playable loop |
| --- | --- |
| The first public budget | A ruler publishes a levy, funds an actual service, and residents can inspect the result. |
| The disputed bill | A player presents valid records, wins or loses an appeal for a stated reason, and pays or receives a correct adjustment. |
| Work in lieu of payment | Approved real repair/supply work credits one tax case without also granting duplicate cash. |
| A village short of grain | Officials arrange real imports and a player can deliver/escort them. |
| A charter of protection | Two realms negotiate tribute and reciprocal defense, represented by a sealed document. |
| The unpaid obligation | A vassal's failed delivery produces investigation/renegotiation rather than unexplained conquest. |
| The broken promise | A failed protection duty becomes evidence for reform or independence. |
| A founding expedition | Real migrants and supplies establish a functional settlement. |
| The damaged crossing | Repair changes an actual route used by caravans or troops. |
| The missing shipment | Cargo theft creates a real recovery trail and surviving manifest. |
| A prison rescue | Free and escort a named captive; the same person returns to ordinary life. |
| The captured official | Abduction affects administration, offers a ransom/exchange, and can end in rescue or escape. |
| An attack on command | An assassination attempt can fail, expose its operative, or cause genuine succession. |
| The depleted army | Shortages drive resupply, retreat, negotiation, or demobilization. |
| A town after war | Repair, relief and resettlement restore actual services with surviving people. |
| A contested crown | Existing law, family evidence and claimant support drive a gated civil conflict or settlement. |

These are original scenario briefs, not mandatory English quest titles. Build reusable templates with real instance bindings, not sixteen unrelated scripted demonstrations. Include ordinary peaceful tasks so the update is enjoyable without the player seeking assassination or war.

## 17. Player interface and presentation

Extend Kingdom Tasks, the Book of Kingdoms, Village Ledger, government pages, Guilds, and War Room in their existing manuscript style. Preserve search, favorites, keyboard navigation, narration, compact layouts, translations, named choices, reviewed player mutations, and result/recovery states.

| Player need | Required presentation |
| --- | --- |
| Understand a settlement | Population, housing, urgent needs, current work, public services, ruler/officials and a few actionable priorities. |
| Understand the economy | Present/reserved/in-transit stock, bottlenecks, treasury, currency, budgets and shipment status. |
| Understand personal taxes | Registered obligations, current ordinance, itemized bills, offline accrual rule, next deadline, autopay limits, payment/appeal and case state. |
| Govern fiscal policy | Burden estimates, actual revenue, funded services, proposed change/effective date, exemptions, appropriations and collectors' mandates. |
| Negotiate vassalage | Both sides' rights/duties, due obligations, protection history, aid requests, disputes and exit conditions. |
| Plan a campaign | War aims, known forces, readiness, current/pending battle, waiting reason, prisoners, casualties and recovery. |
| Direct a mission | Known target, actual operatives/costs, stage, risks, admission status, extraction and authorized report. |
| Seek justice | Notice, legal basis, available evidence, debt/payment options, hearing/appeal, surrender and release. |
| Influence a ruler | Known concerns, relationship context, petitions, evidence and favors, with a reasoned response. |
| Inspect construction | Safe blueprint, material/labor commitments, stage, blocker and service completion. |

Use an integrated map/sketch for discovered routes, supply sites, active contracts and authorized missions. Existing Quests external map-point capability can project appropriate objectives. Do not reveal hidden settlements, private troop positions, prison locations or tax debt to unauthorized viewers. Marker expiry must follow domain state.

New-player guidance must explain registration, taxation while offline, payment methods, major-event presence, and how to opt into service. Existing taxpayers receive the migration notice described earlier. A local ruler or clerk provides the same explanation in-world; commands are optional administrative conveniences.

Show action-specific results: proposed, awaiting another party, waiting for resources/presence, in progress, completed, refused, and recovery required. A missing network response offers “check this action” using the existing operation ID; it does not silently resend a second payment or mission.

Player-authored consequential actions show exact terms and costs on the existing review page. NPC decisions remain autonomous. Avoid exposing implementation jargon, ABI names or raw UUIDs in ordinary player flows; put technical details in Server health.

Use visible world cues tied to records: heraldic documents, public notices, managed stockpiles, staffed offices, convoy equipment, repairs in progress, and guards performing real assignments. Keep ambient notifications configurable and throttled. A waiting battle must not announce itself every tick.

Maintain language parity with the repository's shipped locales, including English, Spanish and Chinese. Use localization keys and readable units. Test GUI scale, narrow windows, scrolling, focus order, narration, color-independent states, long names, long translations, and reduced-motion/announcement preferences.

## 18. Companion contracts and implementation boundaries

The following are **proposed contract requirements**. Implement or reconcile them with current provider APIs; do not write calls to these names as if they already existed.

| Contract area | Minimum capability |
| --- | --- |
| Actor/realm mapping | Authenticated server actor, native owner/faction crosswalk, mandate scope, revocation and current revision. |
| Worker execution | Assign/cancel/query a real job, worker/work-area identity, input/output custody, progress and durable completion correlation. |
| Managed inventory | Reserve/extract/insert, operation lookup, revision/epoch, save acknowledgement and reconciliation or a certified mediated store. |
| Native governor | Explicitly select who plans, taxes, pays, hires and controls units; suppress duplicate behavior only for managed realms. |
| Background handover | Quiesce, authoritative snapshot, custody epoch, exclusive lease, reconcile-before-tick and rollback/recovery status. |
| Birth/person transition | Exactly identified birth/body transition and canonical family/person preservation. |
| Military effects | Authorized orders, per-event target policy, casualty/capture/damage evidence, ceasefire/withdrawal and durable outcome. |
| Legal enforcement | Fiscal warrant request/lookup/cancel, seizure scope, custody transition, release/clemency and committed receipts. |
| Currency | Physical descriptors, denominations, stable revisions, matchers and configuration-change notification. |
| Quests | Instance-bound objectives, physical delivery, treasury-backed reward progress, durable completion/acknowledgement and consumer migration. |
| Conversation | Context filtered by viewer, authorized actions, evidence disclosure, commitment/favor correlation and completion observer. |
| Townstead | One-owner needs/work/schedules, transactional cooperation, unloaded transition and government ownership. |

Each mutation result distinguishes committed, rejected, pending acknowledgement, blocked, and recovery required. Queries are safe to retry; side effects are keyed by operation ID. Publish versioned provider-neutral DTOs through the existing API artifact without leaking native MCA/Workers/Recruits classes.

Preserve the compile-checked addon example and extend it with an observer, an authorized request, pending-result lookup, and refusal handling. Document thread/lifetime constraints and compatibility/versioning policy.

Required companions must be declared for the **complete 0.4.0 distribution**, with exact tested ranges and transitive requirements. A matching version string is not enough for invasive hooks. Prefer public APIs, isolate any necessary exact-ABI bridge, and verify mixin application in a packaged production runtime. A development run passing is insufficient.

Respect dimensional capability limits. Recruits' inspected governor access describes its claims as Overworld-only. [R-access] Core references and event checks remain dimension-qualified; an unsupported native claim must not be silently looked up in the Overworld or assigned another settlement's authority. Advertise and test the dimensional coverage of each adapter, and implement additional support before claiming that coverage.

Prepare coordinated source changes where contracts are absent, with focused tests and independently reviewable patches. The handback must identify companion changes and their tested artifacts. Do not claim full implementation while a required bridge is still a stub or a nonexistent upstream API.

Retain optional Living Villages integration through an explicit ownership mode: either it remains the native village/battle executor under a certified policy bridge, or a supported handover delegates particular concerns. Never run two independent conquest decisions, taxes, population engines or troops for one realm. Its exact old-jar hooks must be recertified against any newer Recruits pairing.

Preserve Capitals crown ownership, Waystones naming behavior, reputation receipts, Crime jurisdiction policy, and native MCA family state. Missing optional providers select the specified native equivalent or preserve dormant externally owned records; they do not silently change political ownership.

## 19. Data, configuration, and initial balance

### 19.1 Datapacks

Extend existing loaders and diagnostics with new versioned definition families. Proposed locations are beneath `data/<namespace>/mcakingdoms/`; names can be adjusted coherently during implementation:

| Family | Required contents |
| --- | --- |
| `realm_seeds`, `ruler_doctrines`, `official_roles` | One-time initialization, motives, legal responsibilities and budgets. |
| `production_chains`, `resource_sites`, `building_plans` | Actual recipes/site constraints, staged materials, work/service validation. |
| `tax_ordinances`, `fiscal_presets` | Bases, rates, exclusions, deadlines, fine/enforcement and published policy. |
| `vassal_charters`, `treaty_terms` | Reciprocal obligations, scope, breach and exit rules. |
| `military_doctrines`, `war_objectives` | Loadouts, target permissions, logistics, objective and outcome limits. |
| `covert_missions`, `evidence_types`, `favor_types` | Eligibility, physical stages, knowledge/disclosure and one-time effects. |
| `population_rules`, `local_customs` | Capacity, migration, finite generated immigration and supported routines. |
| `domain_quest_templates` | Instance binding, requirements, delivery/payment owner, outcomes and localization. |

Validate references, numeric ranges/overflow, cycles, currency semantics, inaccessible work stages, missing recipes/items, selector conflicts, custody requirements, unbounded growth and unsafe construction content before swapping a coherent definition set. Report precise actionable errors.

Freeze accepted contracts/assessments or retain their referenced definition version. Reload cannot reprice a bill, reroll a mission, change a caravan's cargo, reset a treaty, or spawn new seed resources. Removed definitions leave existing operations inspectable, safely finishable under frozen terms, or explicitly cancellable.

Ship a working example datapack demonstrating independent towns, a seeded realm, original construction/production content, taxation, a vassal charter and a mission. Add schemas and documentation for every field, units, defaults, limits and reload behavior.

### 19.2 Server and client controls

Group controls by startup/enrollment, economy/currency, production, population, fiscal policy, law/custody, diplomacy, warfare, missions, event admission, providers, budgets/history, and presentation. Display effective values and inherited legacy restrictions.

Turning a system down stops new dependent work but must still allow reconciliation, payment, refunds, surrender, release, return of leased troops, and completion/cancellation of existing operations. No toggle should trap people or delete cargo.

Proposed starting defaults:

| Setting | Initial value / rationale |
| --- | --- |
| New-world simulation profile | Enable the complete living society. Existing explicit operator restrictions remain effective and visible during upgrade; enrollment itself remains automatic. |
| New-world political start | Independent settlements; a realm-seed pack selects established realms. |
| NPC accounting | One simulation day, with transaction receipts processed in bounded batches. |
| NPC production levy | 10% of eligible surplus output; exclude seed/remainder/internal transfers and protect essential reserves by published law. |
| Registered business transaction tax | 5% of eligible realized proceeds, fractional carry; fixed license due starts at zero. |
| Player residence due | One emerald per 24 simulation days in the emerald profile; custom-currency amounts require an explicit profile rule, not guessed conversion. |
| Player tax grace | Two personal-dues intervals after the bill's due boundary; deadlines advance offline. |
| Fine | One published 5% increment per missed enforcement interval, noncompounding, with a configurable per-assessment fine ceiling; principal and new dues are not capped for inactivity. |
| Enforcement spacing | At least one additional published interval between seizure notice, arrest eligibility and outlaw review; no immediate chain of penalties on first login. |
| Essential food planning reserve | Two simulation days, separately configurable from emergency war policy. |
| Major-event radius | 192 blocks; verified affiliation and same dimension. |
| Vassal depth | Three; no cycles, no automatic transitive rights. |
| Off-server progression | None. |
| Offline player taxation | Continues normally. |
| Deprivation death | Disabled for managed deprivation, independent of provider defaults. |

Specify exact due-boundary and interval semantics in the implementation; use automated arithmetic tests. The above are balance starting points, not permission to add an inactivity exemption. Review them in multi-day server-running scenarios before release and publish final values.

For personal fiscal enforcement, if several deadlines elapsed offline, record the correct accrued state and notices without spawning an instantaneous sequence of guard actions on login. The player can already be delinquent or wanted; physical action still follows current jurisdiction, real responders, and the appropriate encounter rules. Existing published deadlines are not secretly restarted.

### 19.3 Diagnostics

Provide operator tasks and command equivalents for simulation status/why, provider authority, person/body binding, stock accounting, transaction inspection, fiscal assessment explanation, collection history, treaty obligations, event admission, mission recovery, and migration.

Show queue age, saved-state health, outstanding acknowledgements, owned chunk tickets, unsupported capabilities and blocked operations. Privileged recovery requires a preview, operation-specific checks and a recorded correction receipt. No generic repair command may regenerate items, delete disputed people or erase all debts.

## 20. Upgrade, migration, and recovery

### 20.1 0.3.1 world upgrade

Implement versioned, resumable migration with dry-run diagnostics and world-copy tests. Preserve names, aliases, heraldry, structure identities, redirects, existing rulers, offices, elections, regency, families, civic residence, private ownership, organizations, standing, treaties, tasks, quests and history.

Run enrollment after canonical settlement reconciliation, in bounded batches. Record enrollment version, operation ID, phase cursor and provenance. Discovering a settlement twice cannot enroll people or create a treasury twice.

Migrate legacy kingdom-definition associations to stable political realms using an explicit crosswalk. Preserve known realm continuity and external authority; do not repartition existing worlds based solely on the new independent-start default. Conflicts enter scoped reconciliation with original records intact.

Start fiscal liability prospectively. Map already registered residents to the appropriate taxpayer record, publish the new terms/effective tick and initial grace, and record one migration notice. Do not scan pre-upgrade activity for back taxes. Register private business/property only through verified existing equivalent records or explicit new registration.

### 20.2 Existing economic records

Legacy abstract goods remain historical indicators or are archived as such. They do not become items, coins, taxable income, or tribute. Initialize physical stores from verified actual inventories and any deliberately authored finite new-world provision.

Preserve old contributions, refund receipts, funded works and partially placed blocks. Either migrate their exact custody/journal state to the new executor or let the legacy operation finish under its frozen rules. Do not charge for the same block twice or refund material that remains usable in a completed building.

Unconfirmed 0.3.1 player inventory operations remain unconfirmed until their existing save-evidence protocol resolves them. Do not replace this with trust in an in-memory count. Register new identity-outbox consumers and prove replay-safe settlement merge handling across every added domain.

### 20.3 Provider changes and outages

Stop new dependent actions, reconcile in-flight operations, preserve records, change ownership through an epoch transition, then resume only verified capabilities. Required provider absence or incompatible ABI prevents the advertised full simulation from running destructively. Optional absence uses the specified fallback or keeps external ownership dormant.

Currency removal retains money and obligation meaning. Crime removal retains warrants, prisoner identity and belongings for an explicit custody handover. Townstead transitions preserve needs/schedules without double work. Conversations removal preserves favors and obligations. Living Villages/Capitals removal does not seize their crowns or clear their realm identities.

Future-schema or corrupt files never become an empty society. Cross-domain restore must detect mismatched epochs and outstanding external effects. Document stopped-server backups, coordinated restore, read-only recovery, operation inspection and correction; restoring one old store must not replay payments into a newer player inventory.

## 21. Performance and server operation

Measure at 5, 10 and 15 active settlements, initially 20–40 residents each, several production chains, multiple caravans, 2–3 players in separate regions, and two bounded admitted events. These are test workloads, not hard population caps or achieved measurements.

Use fair due-time/round-robin budgets for rulers, job assignment, inventories, site scans, path planning, needs, diplomacy, taxes, notices, serialization and history. Index relationships and due records; avoid scanning every entity/container/realm pair every tick. Do not permanently starve remote settlements.

Keep active physical AI proportional to loaded activity. Audit native chunk tickets, transfer them only with explicit ownership and release them on handover, death, shutdown, cancellation and provider failure. Managed background simulation is not permission to retain thousands of tickets.

Initial engineering goals on a declared reference server: average incremental coordination below 2 ms/tick, p99 below 5 ms/tick, and sustained 20 TPS for the agreed fixture. Measure total provider AI/pathfinding, save I/O, networking and GC as well; do not exclude the expensive work merely because another mod performs it.

Batch where correctness permits, but do not acknowledge committed mutations before their durable boundary. Capacity limits produce backpressure and a visible reason, never discarded debts, regenerated people, or lost cargo. A year's tax history can be compacted into provable summaries while preserving open assessments and replay protection.

Network only authorized paged snapshots/deltas. Bound lengths, counts, quantities and request rates; validate IDs, amounts, authority, revisions, target knowledge, dimension and actual proximity on the server. Client-supplied prices, supply counts, mission outcomes and tax status are untrusted. Never load arbitrary chunks from unchecked packet coordinates.

## 22. Implementation sequence and completion gates

Maintain a requirement-to-code/content/test ledger from the first commit. Divide work into reviewable changes while preserving a runnable branch. The stages below all belong to 0.4.0.

| Stage | Implement | Completion gate |
| --- | --- | --- |
| 0. Baseline and contracts | Reconcile current head, build, exact dependency jars, source/API matrix, old-world fixtures and missing companion contracts. | Reproducible baseline and explicit contract ownership; no assumption that source-head and published jars are interchangeable. |
| 1. Identity and authority | Native polities, culture crosswalk, NPC/player actors, mandates, automatic enrollment and migrations. | Same-culture independent realms remain distinct; existing leaders/owners/families survive restart; NPC decisions work with no online players. |
| 2. Durable physical operations | Stores, reservations, escrow, currency, payroll, operation receipts and recovery. | Fault-injection conservation tests pass before goods can fund later stages. |
| 3. People and workforce | Native assignments, canonical person bindings, needs/schedules, training, births/migration and Townstead parity. | One body/executor per person, no deprivation death, and no duplicate output/consumption. |
| 4. Production and trade | Complete baseline chains, finite sites, caravans, physical markets and loaded/background handover. | Two settlements exchange real surplus and function without continuous player presence. |
| 5. Construction and expansion | Functional staged buildings, repairs, surveys, builders and founding expeditions. | A supplied new town becomes functional; original property and legacy works remain correct. |
| 6. Fiscal society | Taxpayer/asset registers, ordinances, accounting, bills, payment, budgets, appeals and offline accumulation. | Exact arithmetic, prospective migration, real collection and no synthetic revenue. |
| 7. Justice and custody | Fine/seizure/arrest/outlaw progression, native fallback, Crime contract and custody/release. | Online/offline cases, physical seizure and optional-provider transitions preserve people/items and legal receipts. |
| 8. Government and diplomacy | Ruler plans, official execution, influence, agreements, vassal charters, aid/tribute and breach. | Autonomous reciprocal obligations have observable effects and independent local government. |
| 9. Conflict and recovery | Logistics, admission gate, armies, bounded events, persistent continuation, occupation/annexation/rebellion/civil war and repair. | One admitted event finishes after departure; the next waits; all casualties/control/cargo reconcile once. |
| 10. Covert operations | Scouting/evidence, real mission stages, rescue, sabotage, theft, kidnapping and assassination. | Every selected operation has a playable success/failure/abort path and coherent custody/knowledge consequences. |
| 11. Narrative and interface | Correlated Quests/Conversations, favors, original content, manuscript screens, guides and localization. | Ordinary players can complete the loops without commands; private information stays private. |
| 12. Certification and release | Full-stack/absence/upgrade tests, performance, soak, API example, docs and packaged artifacts. | Every R/N requirement has evidence; no core placeholder, untested mandatory contract or undisclosed deferred system. |

Dependency-contract work may run ahead of a consuming stage, but do not build duplicate temporary economies/authorities that later need merging. Prioritize proving custody, clock and actor contracts before adding attractive screens.

## 23. Required verification

Use unit/property tests for pure policies and arithmetic, GameTests for world behavior, and packaged client/server tests for real provider integration. Do not mistake source inspection, mocks, or historical acceptance results for a certified 0.4.0 runtime.

### 23.1 Requirement and regression matrix

| Test group | Required evidence |
| --- | --- |
| Authority and autonomy — R01–R03 | NPC rulers plan and perform ordinary lawful actions with zero online players; forged actor tokens fail; mandates limit officials; existing election/crown owners remain authoritative. Donations do not automatically grant influence or office. |
| Polity identity — R20–R21 | Same-culture towns can be independent. Legacy kingdoms do not split on upgrade or a vacant throne. Seeds apply once; overlapping selectors fail predictably. |
| Existing saves — R21 | Preserve named rulers, offices, elections, regency, residents, families, private units/stores, quests and history across interrupted enrollment and restart. |
| Identity redirects — R21 | Settlement merge/kingdom changes migrate or resolve taxpayer, property, debt, charter, cargo, person and mission references once through durable identity handling. |
| Physical accounting — R07–R09 | Extraction, insertion, hoppers, double chests, overlapping storage, destroyed stores, full destinations, NBT-rich items and modded stack sizes conserve the declared items. |
| Money — R09 | Emerald fallback, configured CTC profiles, multiple/nondecimal denominations, exact change, fractional liabilities, overflow, refunds, provider removal and profile change preserve meaning and physical backing. |
| Production — R07–R08 | Every shipped chain consumes declared ingredients/fuel/tools and handles remainders once. Missing workers, input, recipes, capacity or routes stall with the correct reason. Public buildings cannot mint output. |
| Background handover — R10 | Unload/reload, external force loading, restart and player edits cannot run two executors or harvest one resource twice. Routine default chains progress without forced permanent loading. |
| Native units — R05, R15–R16 | Worker-first dispatch, native menus/commands, ownership, work areas, governor claims, progression and equipment survive assignments and returns. Private units are not automatically conscripted. |
| Population — R17 | Actual birth produces one child/family link; migration preserves identities; generated immigrants obey capacity and finite seed rules; unload/travel is not death. |
| Deprivation — R18 | Test Townstead present/absent and adverse lethal-needs/starvation/unpaid-despawn settings. Managed people become hungry, unhappy, displaced or resigned without dying/disappearing from deprivation; combat still works. |
| Townstead parity — R16 | Run identical food/rest/work/training/service/social/history/migration scenarios with and without Townstead. Installation/removal/reinstallation does not duplicate consumption, output, XP, birth or politics. |
| Building — R13 | Real builder/material flow, multiblock orientation, POIs, empty container initialization, blocked plots, changed world state, legacy journals, cancellation and repairs. A paid-labor path never supplies free blocks. |
| Founding — R13, R20 | Actual expedition and resources create one functional settlement; partial camps stay partial; new realms/towns do not duplicate the parent's people or treasury. |
| Tax scope — N02 | NPC production/trade and registered players/businesses are taxed correctly. Unregistered visitors receive no new visitor liability; the registered seller's legitimate tax still applies. |
| Tax arithmetic — N02, N05 | Split sales equal aggregated sales; refunds/internal transfers/duplicate receipts do not create repeated tax. Rates/effective dates and fractions are deterministic. |
| Offline taxes — N05 | Run several personal-dues periods with a player offline. Fixed dues, valid activity assessments, notices, grace and fine eligibility advance. No inactivity cap. A closed server adds zero periods. |
| Clock resilience — R10, N05 | Sleep, daylight changes, repeated time commands, dimension changes, scheduler delay and restart cannot duplicate/erase periods. Bound backlog processing without forgiveness. |
| Fiscal migration — N02, R21 | Existing registered residents get prospective terms and notice, no historical back taxes, no forced registration ceremony, and no appropriation of unregistered private storage. |
| Collection — N04 | Notices/grace precede enforcement. Partial payment, concurrent autopay/manual payment, installments, appeal, fine limits, warrant revocation and overpayment work once. |
| Seizure — N04 | Correct ownership/scope/cap, inaccessible/offline assets, indivisible valuables, in-kind credit, real sale, surplus return, claim denial and currency change. No duplicate debt credit. |
| Arrest/outlaw — N04 | Real responders and custody, unavailable jail, offline debtor, relog, surrender, escape, payment, appeal, release and scoped outlaw status. No fake offline body or automatic login teleport. |
| Vassalage — N03 | Voluntary and imposed outcomes retain local ruler/government. Cycles/self-links/depth errors fail. Aid and access grant only agreed rights. |
| Tribute — N03 | Only eligible collected receipts enter the share base. Incoming tribute/internal transfers/refunds do not compound it. Delayed/partial/stolen delivery, arrears and credits retain accurate custody. |
| Treaty transitions — R06, N03 | Succession, capital fall, ruler imprisonment, war, annexation, split and dissolution preserve or explicitly reassign obligations; no duplicate treasury/debt or orphaned troops. |
| Presence gate — R11 | Nearby neutral, spectator, far affiliated and wrong-dimension players fail; eligible involved-side service/residence/office succeeds. Native AI, quests and commands cannot bypass classification. |
| Event continuation — R12 | Leave, disconnect, unload and restart during an admitted event: it resumes/completes once. Its frozen political consequence applies. A later event waits independently. |
| Event boundaries — R11–R12 | Reinforcement limits, timeout/retreat, cancelled goal, target death, treaty changes and new objectives cannot stretch one token into endless war. |
| Military consequences — R05–R06, R14 | Real supply constrains actions. Civilian/player-property damage follows event/claim policy, ceasefires stop stale attacks, prisoners/casualties/loot persist, normal player respawn remains. |
| Resistance and recovery — R06, R13–R14 | Actual grievance/support/resources produce a gated uprising or concession. Occupation differs from sovereignty. Repair/relief restores real services without free resets. |
| Rescue and kidnapping — N06 | One custody owner; real release, transport and safe arrival; payment-versus-release races; prison destruction; target relocation; original person/possessions retained. |
| Sabotage and theft — N06 | Actual target/cargo exists, capacity limits theft, damage consumes appropriate resources, duplicate results cannot both deliver and steal the shipment. |
| Assassination — N06 | Valid live target and admission, real resistance, failed/aborted/captured operative paths, NPC death evidence and succession once, no offline player kills. |
| Knowledge — R03–R04, N07 | Dated partial reports, provenance and disclosure. Unauthorized clients receive no secret IDs, names, counts, labels, target coordinates or mission clues through errors/maps. Rumor repetition does not become proof. |
| Favors and quests — R03–R04 | One favor redemption, legitimate service influence, instance-bound objectives, actual delivery/payment, legacy accepted jobs, duplicate receipts and post-install journal behavior. |
| Optional integrations — R16 | No Crime still has fiscal/custody gameplay; no Conversations still has political actions; no Living Villages/Mob Compat still has core society; external Capitals authority remains preserved. |
| Provider drift — R15–R16 | Wrong version, wrong same-version jar, absent callback and partial capability fail clearly. Validate new Recruits/Workers paths in real packaged artifacts rather than widening the old gate. |
| UX — R22 | All key loops through native interactions and screens, including failed/waiting/recovery paths; keyboard, narration, compact sizes, localization and correct “check action” behavior. |
| Scale — R19 | 5/10/15-settlement tests, split players, background towns, multiple caravans/events, bounded queues/tickets, fair scheduling, recorded p95/p99 and total tick cost. |
| Originality — N08 | Provenance register and review confirm original source/content/assets; no War N Taxes/MineColonies dependency or copied implementation. |

### 23.2 Fault-injection matrix

Stop/restart the packaged server at each meaningful save boundary during:

1. Player deposit and withdrawal, including the integrated-server owner's save path.
2. Container extraction, escrow recording, output insertion and acknowledgment.
3. Production consumption/output, harvest-site commitment and chunk materialization.
4. Caravan departure, interception, partial arrival and payment release.
5. Tax assessment, payment, tax credit, fine, autopay and seizure.
6. Prisoner capture, transport, ransom, exchange, release and belongings return.
7. Builder material consumption, block placement, chunk save and function registration.
8. Event admission, casualty, damage, conquest, vassal signing and tribute collection.
9. Provider handover, consumer acknowledgment, identity redirect and migrated-schema checkpoint.

Each recovery must establish one valid outcome or an explicit recoverable uncertainty, never a guessed second copy, silent deletion, invented payment, duplicate death or cleared debt. Also test disk-full/write refusal, damaged stores, future schema, mixed backup generations and retained old provider epochs.

### 23.3 End-to-end acceptance worlds

Use saved reproducible fixtures and run each with documented exact artifacts/configuration:

1. **Three independent towns.** Real people produce food, timber, stone, tools and equipment, exchange cargo, pay actual taxes, construct housing and fund a public service. Repeat with custom currency and with Townstead absent.
2. **A registered player away from the server.** Publish the ordinance, register residence/business/payment store, log out across several cycles, then return. Verify exact bills, notices, deadlines, real business proceeds, no visitor taxes and proper enforcement opportunities.
3. **A disputed collection.** Partial payment, appeal, correction, seizure of an eligible asset, payment-plan completion and release all use one case. Restart at payment/seizure boundaries and verify no extra charge.
4. **A kingdom under protection.** Negotiate or impose vassalage, pay physical tribute, call for aid, fail or fulfill protection, and renegotiate or pursue independence. Retain both local governments through succession.
5. **War over a supply route.** Rulers prepare independently; a battle waits for an affiliated player; it starts, the player leaves, and it finishes with real casualties/cargo/control. The next event waits. Repairs consume real material.
6. **A captive's return.** Kidnap a valid official, transport and detain them, negotiate unsuccessfully, then infiltrate/rescue. Restore the same person and surviving belongings after a save/restart mid-transport.
7. **The attack that changes the crown.** A mission fails in one fixture and succeeds in another; the success uses genuine death evidence and existing lawful succession/regency. Private sponsor knowledge stays private.
8. **Scarcity and revolt.** Supply failures cause hunger, emigration and opposition without deprivation deaths. Addressing grievances can avert an uprising; if not, the uprising waits for admission and produces a coherent successor/recovery outcome.
9. **Old-world upgrade.** Upgrade a 0.3.1 fixture with leaders, private workers, active works/refunds, institutions, quests and external authority. Interrupt migration and restore. Verify no extra person, resource, liability, crown or settlement.

### 23.4 Existing checks and runtime discipline

Run the current repository's `./gradlew check` and `./gradlew build`, API-jar isolation and compiled addon example. Follow the repository environment instructions for `tools/test/run_gametests.py`, packaged integration scripts and `tools/client-test/` scenarios; extend those suites rather than introducing a disconnected test island.

Use fresh worlds where existing fixtures require them and dedicated copies for migration. Record commands, artifact hashes, JVM/OS/hardware, configurations, results, logs and exact skipped coverage. MCA/provider production mixins must be exercised in packaged runtime even when development GameTests are constrained.

Run a multi-hour full-stack soak with restarts and provider transitions, plus accelerated deterministic clock tests for long-running fiscal and population behavior. Accelerated tests must preserve the same period semantics; a daylight time command is not a substitute for elapsed simulation ticks.

## 24. Definition of done and coding-agent handback

0.4.0 is complete only when every R01–R22 and N01–N08 requirement maps to implemented code, usable content, documentation and relevant verification. All five selected covert mission families, full offline taxation/enforcement, vassalage, autonomous society, physical production, background continuity and Townstead fallback are release scope.

An API scaffold, decorative worker, fake economic output, read-only law screen, unrelated sample quest, unresolved mandatory transaction contract or permanently paused background chain is not completion.

Update at least README, CHANGELOG, CURSEFORGE description, MODMAP, Book of Kingdoms topics, configuration/datapack/API references, compatibility certification, migration/recovery instructions and the requirement ledger. Explain the dependency-policy change and prospective taxation in release notes. Bump mod/network/API/schema versions deliberately where compatibility changes; do not indiscriminately renumber every API.

The coding-agent handback must provide:

- Primary and companion commits/patches, exact tested jars and configuration tuples.
- Requirement coverage and links to tests/demonstrations, including absence and migration paths.
- Shipped original content and the player-facing entry points.
- Performance/soak evidence with limits, rather than unmeasured performance claims.
- Upgrade, rollback limitations, backup and operation-recovery instructions.
- Any unsupported combinations or remaining blockers stated plainly. If a mandatory requirement is blocked, continue implementation or report the concrete blocker; do not relabel a partial build as the complete 0.4.0 release.

## 25. Source register and evidence boundaries

Sources below are pinned to inspected revisions wherever possible. They establish the baseline and inspiration; all proposed 0.4.0 behavior is the design in this document, not an assertion that the reference mods already implement it.

The earlier approved requirements were read from [MCAKingdoms_Living_Settlements_and_Kingdoms_Implementation_Handoff.md](https://chatgpt.com/library?file_id=libfile_c3b224ca2b2c819194e026e7405d987c&account_id=personal). Current-session answers override its narrower feature selection and are recorded in section 2. No implementation depends on access to that older file.

### MCA: Kingdoms

- [Current player/dependency overview][K-readme].
- [Development economy and construction service][K-development], [small-template constraints][K-template], and [inventory durability protocol][K-inventory].
- [Government authority][K-government], [campaign actions][K-campaign], [evolution/presence behavior][K-evolution], [political-party identity][K-party], and [target policy][K-target].
- [0.3.1 save durability][K-durability], [exact historical companion manifest][K-companions], and [Townstead contract gaps/proposals][K-townstead-proposal].

### War N Taxes inspiration

- [Feature overview][W-overview], [tax policy documentation][W-tax], [war mechanics][W-war], [occupation][W-occupation], [espionage][W-spies], and [investments][W-investments].
- [War-exhaustion implementation inspected for conceptual behavior][W-exhaustion]. No implementation or balancing values were transplanted.

### Companion boundaries

- Recruits: [governor module hooks][R-module], [context and treasury operations][R-context], [simulated travel][R-travel], [source metadata][R-metadata].
- Recruits: [governor access and dimension limits][R-access].
- Workers: [worker execution/assignment surface][V-worker], [source metadata][V-metadata].
- MCA Quests: [public receipt/API boundary][Q-api], [institutional payment constraints][Q-payment].
- MCA: Crime: [public API and mutation limits][C-api], [custody view][C-custody], [committed legal events][C-events].
- MCA Conversations: [commitment observer limitations][D-commitment].
- Custom Trade Currency: [documented public API scope][M-currency].
- Townstead: [Forge/MCA build tuple][T-build], [WorkApi][T-work], [unloaded record semantics][T-record].

[K-readme]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/README.md
[K-development]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/development/DevelopmentService.java
[K-template]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/development/DevelopmentTemplate.java
[K-inventory]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/development/InventoryOps.java
[K-government]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/politics/GovernmentService.java
[K-campaign]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/warfare/CampaignService.java
[K-evolution]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/evolution/EvolutionService.java
[K-party]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/api/politics/PoliticalPartyRef.java
[K-target]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/src/main/java/dev/otectus/mcakingdoms/warfare/MilitaryTargetPolicy.java
[K-durability]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/docs/Save-Durability.md
[K-companions]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/tools/test/companions.json
[K-townstead-proposal]: https://github.com/otectus/MCAKingdoms/blob/204d8ce31dad04bbc6bf8717f81e38b4970e23f5/docs/Townstead-Upstream-API-Proposal.md
[W-overview]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/MOD_DESCRIPTION.md
[W-tax]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/wiki/Tax_Policies.md
[W-war]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/wiki/War_System.md
[W-occupation]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/wiki/Occupation_System.md
[W-spies]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/wiki/Espionage_System.md
[W-investments]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/wiki/Investments_System.md
[W-exhaustion]: https://github.com/mchivelli/War-N-Taxes-Mod-Minecolonies-Addon/blob/c1760b05a99e79d5acd18a04ee59ea4c0d9ced21/src/main/java/net/machiavelli/minecolonytax/economy/WarExhaustionManager.java
[R-module]: https://github.com/talhanation/recruits/blob/0acc018770f0d154fd471b0f37be9bbcdaa3f062/src/main/java/com/talhanation/recruits/api/governor/IGovernorModule.java
[R-context]: https://github.com/talhanation/recruits/blob/0acc018770f0d154fd471b0f37be9bbcdaa3f062/src/main/java/com/talhanation/recruits/api/governor/GovernorContext.java
[R-travel]: https://github.com/talhanation/recruits/blob/0acc018770f0d154fd471b0f37be9bbcdaa3f062/src/main/java/com/talhanation/recruits/world/SimulatedTravelManager.java
[R-metadata]: https://github.com/talhanation/recruits/blob/0acc018770f0d154fd471b0f37be9bbcdaa3f062/src/main/resources/META-INF/mods.toml
[R-access]: https://github.com/talhanation/recruits/blob/0acc018770f0d154fd471b0f37be9bbcdaa3f062/src/main/java/com/talhanation/recruits/api/governor/GovernorAccess.java
[V-worker]: https://github.com/talhanation/workers/blob/7f36c7d459880277fc429d5c19806b698bc42646/src/main/java/com/talhanation/workers/entities/AbstractWorkerEntity.java
[V-metadata]: https://github.com/talhanation/workers/blob/7f36c7d459880277fc429d5c19806b698bc42646/src/main/resources/META-INF/mods.toml
[Q-api]: https://github.com/otectus/MCAQuests/blob/784f5d5b7061ae3e8c441467204e7e8095379169/src/main/java/dev/otectus/mcaquests/api/McaQuestsApi.java
[Q-payment]: https://github.com/otectus/MCAQuests/blob/784f5d5b7061ae3e8c441467204e7e8095379169/src/main/java/dev/otectus/mcaquests/quest/InstitutionalCommissionBridge.java
[C-api]: https://github.com/otectus/MCACrime/blob/719fc401a57d1b3dd43da7ea64c35318ccbe4770/src/main/java/dev/otectus/mcacrime/api/McaCrimeApi.java
[C-custody]: https://github.com/otectus/MCACrime/blob/719fc401a57d1b3dd43da7ea64c35318ccbe4770/src/main/java/dev/otectus/mcacrime/api/model/CustodyView.java
[C-events]: https://github.com/otectus/MCACrime/blob/719fc401a57d1b3dd43da7ea64c35318ccbe4770/src/main/java/dev/otectus/mcacrime/api/event/CrimeCommittedEvent.java
[D-commitment]: https://github.com/otectus/MCAConversations/blob/184f8095c95019f69e2f24a2aa5f981aed34a8c3/src/main/java/dev/otectus/mcaconversations/history/CommitmentResolver.java
[M-currency]: https://github.com/otectus/CustomTradeCurrency/blob/28841f418a12d6dbb4da2c763eb578f1464c33ad/src/main/java/com/customtradecurrency/api/package-info.java
[T-build]: https://github.com/AetherianArtificer/Townstead/blob/c0c1634c498c0cba192bd1391d1141880c8223fb/build.forge.gradle.kts
[T-work]: https://github.com/AetherianArtificer/Townstead/blob/c0c1634c498c0cba192bd1391d1141880c8223fb/src/main/java/com/aetherianartificer/townstead/api/v1/WorkApi.java
[T-record]: https://github.com/AetherianArtificer/Townstead/blob/c0c1634c498c0cba192bd1391d1141880c8223fb/src/main/java/com/aetherianartificer/townstead/api/v1/model/VillagerRecord.java






