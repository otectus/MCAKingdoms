# MCA: Kingdoms — The Warfare Update

**Implementation brief for the coding agent**  
[otectus/MCAKingdoms](https://github.com/otectus/MCAKingdoms) · Minecraft 1.20.1 · Forge 47.x · Java 17  
Reviewed against [0.4.2 on main, 9a273ab](https://github.com/otectus/MCAKingdoms/tree/9a273ab102b082022cb7cdbecbe120133676d725). Recheck the working branch before changing it.

> Implement the complete update in MCA: Kingdoms. A player must be able to install Kingdoms alone, encounter two independently governed towns in conflict, enlist in either army, earn command, change the outcome of a siege, negotiate a settlement and live through the consequences. The same war must be capable of starting, developing and ending without a player ever joining it.

**The owner's decision is final.** Warfare must work with the built-in **Living Realms disabled or absent**. Preserve its civic features as optional integrations. Require neither **Villager Recruits** nor **Recruits: Living Villages**. MCA Reborn is optional too. Do not move the dependency to another mod, an addon, a pack script, an operator setup step or a renamed copy of the civic simulator.

This is an execution order. Deliver implementation, original assets, production data, tests, migration, guides and rebuilt artifacts. Work through all milestones. An architecture proposal, a command demo, an idle map, an invisible probability roll or a single playable milestone is insufficient. Retain unrelated changes. Never publish a release or mutate a live world as part of this task.

## Contents

1. [What the player should experience](#experience)
2. [Repository findings and design references](#baseline)
3. [Independence, ownership and storage](#ownership)
4. [Polities, service and player command](#command)
5. [Diplomacy, war aims and settlements](#diplomacy)
6. [Forces, people and supply](#forces)
7. [The campaign map and autonomous rulers](#strategy)
8. [Unloaded simulation and live encounters](#simulation)
9. [Field orders, objectives and sieges](#field)
10. [Occupation, recovery and memory](#aftermath)
11. [Screens, content and authoring](#experience-design)
12. [Protection, multiplayer and optional integrations](#compatibility)
13. [Save upgrades, operator controls and performance](#operations)
14. [Delivery sequence, tests and release gates](#delivery)

<a id="experience"></a>
## 1. What the player should experience

### The crossing at Alderford

Use this fictional scenario as the first authored test world and as a design check throughout development. Names are illustrative. Build the underlying rules so ordinary worlds can produce the story without a scenario script.

Alderford and Greybank share a culture but elect different leaders. Highmere has guaranteed Alderford access to a river crossing. Greybank closes it after a disputed toll. A trader brings an old report. The **K → War Room** screen shows the claim, its source, two days until the demand expires and three ways to help. A player can mediate, survey a longer route or sign on with the escort. Acceptable terms reopen the crossing without a battle.

If talks fail, Greybank musters. Highmere debates the guarantee. Its smaller force cannot cover both the road and its own grain depot. A player captain chooses which assignment to take. A second player can serve the other side on a consenting server. A neutral builder can prepare a refuge. A scout's dated report on the ford might be wrong by arrival.

If the road is lost, the town has three days of food. A relief convoy actually extends that time. The besieger can invite surrender, wait or contest the gate. The defender can get supplies through, negotiate evacuation or retake the approach. When a player reaches the scene, they meet the same companies from the map, with their existing losses, supplies and orders. Leaving and coming back never rerolls the fight.

After a ceasefire the road reopens under specified terms. Prisoners return, one company has a vacancy, a veteran remembers being rescued, a family receives news and the ledger credits the escort. The people still call the place Alderford. A disputed road cannot silently become a claim to the entire kingdom.

**Prove all three endings** through normal systems. Deliver a negotiated settlement, an unobserved NPC campaign with a durable outcome, and a player intervention that changes an otherwise identical seeded run. Include the seed, setup, timelines, screenshots and resulting save assertions.

### Design priorities

- **Agency at every rank.** A five-minute supply run, an evening leading a company and a long reign should all have consequential decisions. Players can refuse service or leave by a defined process.
- **Scale through coordination.** Several towns can fund an expedition, defend different fronts and answer a call for aid. Large wars represent finite people and resources. Only nearby participants need live entities.
- **Visible causes.** Every escalation, refusal, route change, retreat, surrender and peace term has a human-readable reason. Show choices before losses occur.
- **A world worth returning to.** Ordinary villages retain their identity. Players can protect homes, rebuild, reconcile, remember casualties and resist an occupation. A peaceful server stays peaceful.
- **One set of rules.** NPCs and players use identical permissions, costs, route restrictions, victory rules and settlement transactions. Difficulty changes judgment, coordination and grace periods. No secret army spawning or perfect enemy information.

All numerical defaults below are initial tuning proposals. Preserve explicit server choices. Validate with recorded playtests and seeded simulations and document adjustments. No particular release number was requested. Follow the repository's release process for a feature update.

<a id="baseline"></a>
## 2. Repository findings and design references

### Start from what ships

The following are source observations at the review commit. Inspect their callers, tests, saves, configuration and UI before replacing a path. Java paths below are relative to [the main package](https://github.com/otectus/MCAKingdoms/tree/9a273ab102b082022cb7cdbecbe120133676d725/src/main/java/dev/otectus/mcakingdoms). Proposed types in later sections are design names.

| Area | Present behavior | Required change |
| --- | --- | --- |
| [Settlement identity](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/README.md) | Stable settlement IDs, aliases, discovery, six cultural kingdoms and optional governments already exist. | Resolve IDs through the core service, participate in merge preflight and keep recognition, culture, sovereignty, military control and private ownership distinct. |
| [CampaignService](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/src/main/java/dev/otectus/mcakingdoms/warfare/CampaignService.java) | Campaign declaration calls Recruits faction authority and relation writes. Accords depend on native acknowledgements. Siege checks also consult Living Villages. | Retain provider-backed recovery for old records. Route new Kingdoms declarations through a standalone service with typed parties. Never invent a Recruits faction. |
| `WarfareRuntime`, `CampaignSavedData`, `ControlSavedData`, `warfare/mobilization` | Explicit claim bindings, provider observations, temporary deployments and original-order restoration already carry obligations. | Keep foreign claim reconciliation isolated. Offer one command surface and one conflict identity per objective. Never let a companion and Kingdoms both award control. |
| [WarService](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/src/main/java/dev/otectus/mcakingdoms/realm/world/WarService.java) | Resident roster, leases, issued items, a fixed staging offset, home-store rations, a center hold counter and raid, charter or occupation consequences. Readiness can advance with partial issue. | Reuse proven invariants. Replace assumptions about loaded mobs, stationary supply and center occupancy. Test actual vanilla behavior. Setting a target or changing profession alone is insufficient proof of combat. |
| [RulerPlanner](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/src/main/java/dev/otectus/mcakingdoms/realm/world/RulerPlanner.java) and `realm/model/Conflict` | A ruler can muster against a weaker neighbor. A plan string influences the consequence. | Have one war planner. Civic rulers can submit proposals. Persist a typed objective and approved effects at declaration. A later personality or plan change cannot change the stakes. |
| [EventGate](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/src/main/java/dev/otectus/mcakingdoms/realm/world/EventGate.java) | Major events normally wait for an affiliated player, with a default radius of 192 blocks, a waiting expiry and ticket management. | Separate permission to resolve a war from the decision to render it live. Preserve admission for unrelated civic events, existing protected conflicts and provider hooks. |
| [RealmRuntime](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/src/main/java/dev/otectus/mcakingdoms/realm/RealmRuntime.java), `RealmStore`, `TravelService` | A separate clock, rollback, confirmed effects and journaled travel protect people. Enrollment and scheduled steps have distinct switches. | Audit every tick, startup, death, save and shutdown path. A disabled flag alone does not prove absence. Extract generic infrastructure where useful. Keep civic storage optional. |
| `interaction/WarfareTasks`, `RealmTasks`, `TaskMeta`, `WarfareNetwork`, `MilitaryTargetPolicy` | Existing war room, task availability, command links, provider targeting and localized results. | Upgrade these surfaces together. Remove obsolete availability checks only for native actions. Preserve civilian recovery, world routes, guides, authored drama consent and provider-specific warnings. |
| [Build](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/build.gradle) and [MODMAP](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/MODMAP.md) | Java 17, Forge 47.4.23 in the reviewed build, API-only jar, separate GameTest sources, compile-only companion verification and packaged scenarios. | Make a genuinely independent build/test path. Keep pinned verification on the adapter builds. Update project maps, regression suites and packaging. |

Also read [Living Realms](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/docs/LIVING_REALMS.md), [compatibility](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/docs/COMPATIBILITY.md), [pack author contracts](https://github.com/otectus/MCAKingdoms/blob/9a273ab102b082022cb7cdbecbe120133676d725/docs/PACK_AUTHORS.md) and the historical 0.4.0 handoff. Treat historical plans as context. The owner's independence decision supersedes old designs that require a provider or an observer for every war.

### What to learn from other mods

Treat these projects as design references only. Do not require them or claim compatibility without testing. Use original code, text, art, sounds and data. The right column is the design for Kingdoms.

| Reference and documented idea | Kingdoms implementation |
| --- | --- |
| [Recruits: Living Villages](https://www.curseforge.com/minecraft/mc-mods/recruits-living-villages) describes persistent village simulation away from players and reinforcement across settlements. | Preserve each company's identity across distance. Let a late reinforcement change the outcome only after completing the journey. |
| [Villager Recruits](https://www.curseforge.com/minecraft/mc-mods/recruits) emphasizes accessible unit management and faction play. | Offer direct orders and persistent command groups without forcing a new player into administration. |
| [MineColonies rallying banner](https://minecolonies.com/wiki/items/rallying_banner/) and [raids](https://minecolonies.com/wiki/systems/raid/) connect localized guard response, warnings and civilian shelter. | Make the village bell, a standard and a safe assembly point meaningful. Show direction, urgency and an accessible civilian response. |
| [Banner, Lords & Craft](https://www.curseforge.com/minecraft/mc-mods/banner-lords-craft) connects order selection, group management, morale, pay and advancement. | Build controller-independent field commands, a service record and visible reasons for morale changes. |
| [Ancient Warfare 2 – M&B](https://www.curseforge.com/minecraft/mc-mods/ancient-warfare-2-m-b) describes finite local manpower and a path from service to political influence. | Introduce expiring commissions, endorsements and proposals to a council. Lost personnel take time to replace. |
| [Warring Nations](https://www.curseforge.com/minecraft/mc-mods/warring-nations) varies objectives under a common war model. | Use one objective engine for relief, access, independence and territorial disputes, with different legal remedies. |
| [Diplomacy for Bannerlord](https://www.nexusmods.com/mountandblade2bannerlord/mods/832) foregrounds exhaustion, factions and civil wars. | Let a victorious but exhausted council seek limited terms. Give dissent peaceful remedies before rebellion. |

<a id="ownership"></a>
## 3. Independence, ownership and storage

### Required runtime matrix

| Installation | What must happen |
| --- | --- |
| Kingdoms core with the civic implementation physically excluded, no companion mods | Fresh village enrollment, native finance and manpower, autonomous leadership, service, all war aims, map, live encounters, offscreen resolution, peace, recovery and administration work. No missing classes or references to absent registries. |
| Normal Kingdoms jar with `mcakingdoms-realms-common.toml → startup.enabled=false` | Same gameplay. No dependency on realm enrollment, appointments, taxes, stores, AI, data files, event tickets or ticks. Previously incurred civic obligations remain safely recoverable. |
| Civic features enabled | Reuse recognized rulers, people, stores, jobs, trade, succession and agreements through adapters. No second ruler, resource stream, occupation or army loop for the same asset. |
| Recruits, Living Villages, MCA or other companions present | Add only validated abilities. Their presence must never become the global switch for native warfare. |
| Warfare off | Stop new military work and hostile effects safely. Preserve unrelated civic features and allow inspection, refunds, recall, release, repair, reconciliation and export. |

**Architecture decision.** Keep the current public mod ID and a convenient full jar. Introduce separable source sets or modules for core warfare, optional civic implementation and integrations. Produce and test an installable standalone variant of the same mod, or an equivalent distribution where the civic module is physically removable. Do not require two Kingdoms jars in one instance. Keep the regular artifact backward compatible. Label artifact incompatibilities clearly.

1. Audit `McaKingdoms` registrations, static initialization, imports, signatures, mixin plugins, data listeners, task metadata, client screens, service discovery, registry remaps and packet type references. Move optional registration behind isolated entry points. Search more broadly than `WarService`.
2. Place plain records and deterministic rules under a cohesive package such as `warfare/domain`. Put world effects, persistence, scheduling, UI and companion adapters outside that package. Core types must contain no `realm.*`, external entity, client or companion signatures. Move genuinely shared contracts into a small neutral package with compatibility facades for published APIs.
3. Keep minimal implementations for leadership, enrollment, supply, personnel, intelligence, agreements and relief in Kingdoms. Optional providers may supply validated data or execute a specific effect. They cannot own the native campaign lifecycle. Never instantiate the entire civic runtime as a fallback.
4. Make core verification compile without Recruits, Workers or civic implementation classes. The reviewed `compileJava` depends on `verifyCompanionCompileJars`. Scope required jars and verification to the source sets that use them. Keep full integration builds strict. Prove absence with dependency analysis, class loading, a stripped classpath and packaged client/server launches.
5. Preserve registry IDs for old blocks and items. Extract minimal inert compatibility registrations where necessary. Never load a previously integrated save in a way that loses a block, item, resident or pending transaction. Provide an assisted transition for that world as described in §13.

### One owner of each fact

| Fact | Authority | Constraint |
| --- | --- | --- |
| Settlement ID, aliases, footprint, biome, culture and discovery | Existing settlement service | No rescan to change identity after conquest. Use canonical IDs and dimensions. |
| Government offices and crowns | Existing politics, optional civic or external authority, otherwise local council | Resolve at action time. A stale office cannot issue orders. |
| Native war, theater, force, objective, control, active terms and war clock | One versioned Kingdoms warfare store | Other screens and APIs read projections. No separate resolution in a legacy tick loop. |
| Sovereignty | Recognized polity service or native council registry when standalone | A transfer is a confirmed legal act. Occupation alone changes control only. |
| Person, item, money, mount or transport | One current custodian with a revision and lease | No live entity plus spendable abstract copy. A missing adapter never creates replacement stock. |
| Foreign claim or lent unit | Verified original provider | Kingdoms stores the association and limited authority, never fabricates acknowledgement or overrides the owner. |

Create a single server-scoped command service. Tasks, command handlers, NPC planners, API callers and optional bridges submit the same typed intents. Resolve external references through adapters. A query returns a visibility-filtered immutable snapshot. A mutation checks expected revision, identity, scope, cost, deadlines, policy and idempotency on the server thread. Return a localized reason, recoverable next step and current revision when refused.

### Minimum durable model

Use stable UUIDs for occurrences, namespaced IDs for definitions, monotonic revisions for mutation and bounded collections. Persist references by ID. Rebuild secondary indexes after validation. Avoid serializing runtime entities or world objects.

| Record | Required fields and invariants |
| --- | --- |
| Polity and settlement membership | Origin, stable authority ID, canonical member IDs, capital or seat, leader, succession, control mode, links, doctrine, civilization profile, reserves and protection flags. One sovereign per settlement, at most one occupier. |
| Incident, demand and accord | Evidence source, parties, scope, discovery time, confidence, expiry, remedy, signatures, version, breach and consumed claim receipt. |
| War and participation | Side memberships, primary parties, cause, frozen aims, allowed consequences, clocks, consent and notice, score ledger, exhaustion, calls for aid, ruleset hash and terminal outcome. A party cannot oppose itself through an alliance. |
| Theater and operation | Dimension, connected nodes, assigned companies, route, intent, staging, timetable, objective graph, reserves, withdrawal plan, priority and revision. |
| Company, soldier and service | Home, employer, command chain, original identity, source, role, tier, fatigue, morale, injuries, equipment custody, contract, experience, lease and current representation. |
| Route, depot and convoy | Survey evidence, endpoints, traversability, travel cost, capacity, owner, cargo manifest, escorts, current segment, arrival and delivery receipt. |
| Engagement | Authorized footprint, sides, roster, reserves, objective progress, finite reinforcement budget, seed, random cursor, tick, representation epoch, effect permissions, deadlines and outcome ID. |
| Treaty, occupation and recovery | Accepted version, obligations, signatories, control mandate, garrison, autonomy, delivery progress, review date, released persons, repairs, expiry and remedies. |
| Journal, history and reports | Request ID, operation IDs, revision, stage, source and destination, journal checkpoints, confirmed effects, visibility and compaction references. Separate public history from private evidence. |

Use a new versioned save such as `mcakingdoms_warfare_state.dat` after checking name collisions. Register it with the existing migration inventory and `LegacyRenameTest`. Keep all native facts that must commit atomically together. Follow the repository's confirmed-write and rollback patterns. Use a monotonic server simulation clock of 24,000 ticking ticks per day. No wall-clock catch-up, sleep acceleration, dimension multiplier or independent campaign clock per UI. Record how legacy deadlines convert by **remaining** time.

**Cross-store effects.** Persist intent and reservation, commit the source hold, apply to the destination once under the same operation ID, verify durable acknowledgement, then finalize and release. Reconcile interrupted steps before resuming a company. Make partial failures inspectable. If a foreign service cannot deduplicate or prove a write, stop that transfer in a recoverable state. Never blindly retry a payment, issue, spawn, territory change, death notification or reward. Revalidate before deferred world effects. Keep a terminal receipt until no live or recoverable reference can replay it.


<a id="command"></a>
## 4. Polities, service and player command

### Give every eligible settlement a government capable of acting

Enroll recognized, inhabited settlements in bounded batches. Respect exclusions, pending merges, seeded membership, external claims and existing governments. Use the recognized membership if established. Otherwise create a persistent independent council led by an eligible adult or by an interim council role until a leader is available. Do not silently group six cultures into six permanent superstates. If two villages belong to the same governed polity, their dispute is internal.

At first contact record a bounded census, home defense needs, local production potential, accessible routes and founding protection. A new settlement can defend and receive aid immediately. Give it three simulation days of offensive and annexation protection by default. Ruins, empty structures, provider placeholders, fake players and unconfirmed population snapshots cannot found armies. Treat an unloaded town as unknown until verified, never as empty. NPCs discover nearby recognized neighbors through bounded regional contacts, travel or reports. Their knowledge does not automatically reveal those places to clients.

Support independent towns, multi-town kingdoms, voluntary leagues, defense pacts, tributaries, protected towns and secession. Provide a normal player path to founding or joining a government, gaining consent to govern an independent town, appointing officers, establishing a seat and inviting another town. Use existing lawful government flows where present. In standalone towns require a public petition, a visible standing threshold, a review interval, resident council approval and an appeal or renewed petition. Never let the first visitor seize a town.

### Rights and succession

Build fine-grained grants. Existing `PROPOSE` and `RATIFY` authority remain meaningful. Apply the most restrictive controlling authority. Show who may approve a blocked request.

| Player role | Normal powers | Limits |
| --- | --- | --- |
| Visitor, neutral or resident | Read public warnings, find refuge, offer supplies, carry verified offers, volunteer or mediate | Residence alone gives no combat status or access to sealed plans. |
| Enlisted volunteer or contracted auxiliary | Accept a term, join a company, perform assignments, receive agreed pay, request leave | No control over unassigned residents. An expired contract has a safe return path. |
| Captain | Organize assigned squads, set formations, accept objectives, delegate locally, withdraw | Bound to the named company, theater and term. Cannot spend the treasury or widen a war. |
| Quartermaster or steward | Reserve issued supplies, post funded work, dispatch convoys, request emergency funds | Budget, depot, quantity and time caps. No private inventory access. |
| Marshal | Allocate companies and reserves, set fronts and objectives, order relief, accept local surrender | No new war, permanent cession or treaty without separate authority. |
| Envoy or regent | Propose terms, carry counteroffers or exercise a documented temporary mandate | Every material edit invalidates signatures. Regent powers expire at succession. |
| Ruler or authorized council | Ratify war, levy limits, budgets, peace, appointments, alliances and legal transfer | Subject to government law, capital protection, provider vetoes, player consent and server policy. |

Store grants by actor, issuer, permission set, territory, spending cap, effective time, expiry and revocation revision. Never grant a client arbitrary entity control by a supplied UUID. A commander can manage one company while an NPC lieutenant handles another. Orders flow from mandate to operation to squad. Within the same scope a valid player order overrides routine AI until complete, recalled, expired or infeasible. Safety, surrender and a valid ceasefire always take precedence. Notify both officers of conflicts.

Provide **direct command**, **delegated command** and **standing orders**. Examples include defending a home district, escorting specific convoys, maintaining a food reserve and avoiding commitments beyond a stated loss limit. Preview what the delegate may spend or risk. After disconnect, continue a valid bounded order, then apply the chosen fallback. Default to regroup and defend. An NPC regent cannot start a fresh offensive, sign away player land or take private funds merely because the player is offline.

On death, capture, dismissal or succession, revoke stale rights, update command, preserve lawful commitments and revalidate pending signatures. Handle two officers attempting to assign the same troops in the same tick. On allegiance change, revoke intelligence access and clear cached orders immediately. Require a cooldown and resolution of outstanding loans before hostile reenlistment. A player may always stop direct participation. Disengagement uses the published safe-exit procedure. It never erases a settled obligation or grants instant invulnerability during a contested action.

### A career without a crown

Offer time-limited service, paid relief contracts and volunteer duty. Preview pay, lender, costs, area, end condition, expected danger, command hierarchy and release policy. Reserve pay before offering it. Award recognition for verified deliveries, rescues, defense, escorted withdrawals, scouting, successful mediation and keeping losses low. Repeated trivial movement, self-created incidents, friendly losses and repeated claims on the same objective give no credit.

Ship a progression from volunteer to regular to officer candidate to commissioned captain, with a recommendation path to marshal or political office. Promotions unlock responsibility, cosmetic distinctions, a service chronicle and access to proposals. No automatic crown or large permanent damage bonuses. Include honorable discharge, return of borrowed equipment, severance terms, leave for family emergencies and pension or memorial entries where funded.

<a id="diplomacy"></a>
## 5. Diplomacy, war aims and settlements

### Escalation is playable

Track separate trust, grievance, perceived threat, treaty reliability, economic interdependence and recent concessions per known pair. Store dated causes. Examples include broken guarantees, denied route rights, unpaid obligations, an occupied district, competing charter claims or attacks on an identified escort. Require evidence. A wandering hostile mob, unverified rumor, unauthorized player or staged friendly incident cannot start a kingdom war. Refuse duplicate claims against the same evidence.

For quiet worlds, generate legitimate disputes over a **shared** surveyed resource or access route when competing funded projects exceed capacity. Give both parties a choice to share, compensate, offer alternate access or submit to mediation. Never create fictitious atrocities or arbitrarily flip neighbors hostile to hit a quota. Support an explicitly configured expansionist ruleset with a public legitimacy cost and defensive coalition response.

| State | Entry and player choices | Exit and failure handling |
| --- | --- | --- |
| Incident | Verified evidence, eligible claimant and affected party. Investigate, dismiss or seek remedy. | Expire stale claims. Accepted remedy consumes the incident exactly once. |
| Demand | Specify a reachable objective, permitted remedies, response deadline and guarantors. | Accept, counter, mediate, decline or let lapse. Silence alone cannot surrender territory. |
| Notice | Authorized declaration passes preflight. Publish limited terms, rally point and response time. | Call allies, negotiate, prepare defense or cancel. No hostile effects during notice. |
| Active | Revalidate authority, conflicting commitments and notice. Admit specific operations. | Reach goal, withdraw, suspend, negotiate or schedule compulsory settlement at the limit. |
| Ceasefire | Freeze hostile orders and capture clocks at a committed boundary. Maintain food, medical care and return routes. | Resume with new notice on lawful expiry or ratify terms. No surprise resumption on login. |
| Settlement pending | Lock accepted terms, affected assets and signatures. Verify provider decisions and reservations. | Confirm all legal effects or expose a recoverable dispute. No partial cession. |
| Recovery and truce | Release personnel, pay or schedule obligations, repair, publish result and enforce cooldown. | Close after owed work has receipts or transfers to a tracked obligation. A missed installment creates a new dispute, never instant renewed war. |

**Preflight** checks canonical parties, political authority, lawful cause, known target, reachability, military budget, civilian floor, treaties, truce, safe conduct, vassal obligations, capital restrictions, sovereign owner, existing conflicts, external vetoes, online policy and bounded capacity. Recheck before activation, engagement, reinforcement and settlement. Reject mirrored declarations, cyclic vassalage, opposing guarantees and parallel ownership of the same objective. Merge compatible incidents into the existing dispute instead of running duplicate wars.

Call allies with an explicit contribution, deadline, compensation and exit terms. Permit troops, supplies, transit, mediation or refusal with a documented trust consequence. Cap recursive calls. Keep a neutral stance possible. A separate peace removes only that participant's commitments and cannot surrender a third party. Third-party troops require a legal corridor, home authority and an ordered recall route.

### Ship distinct goals

Each goal must have valid data, AI evaluation, playable tasks on both sides, a measurable outcome, a bounded failure path and a permitted peace clause. Represent goals independently of any existing Recruits enum.

| Goal | How to win or counter it | Maximum ordinary remedy |
| --- | --- | --- |
| Defense and withdrawal | Repel an incursion or verify withdrawal beyond a stated boundary for a fixed interval. | Stand-down, border guarantee and safe return. |
| Access or relief | Deliver an agreed manifest through a disputed route. Oppose through lawful closure or offer equivalent access. | Timed passage, toll cap or a protected corridor. |
| Limited raid and restitution | Contest a registered military cargo, recover it or return it to a protected depot. | Verified bounded cargo or compensation, never both for the same loss. |
| Liberation | Restore local control of a documented occupation and secure a relief period. | End the occupation and restore its recognized former authority. |
| Autonomy or independence | Sustain local institutions through the review period, obtain recognition or negotiate concessions. | Revised charter, reduced tribute or an independent council. |
| Protection or vassalage | Meet a declared mandate under the server's charter rules. Defender can secure guarantees or reject unauthorized terms. | Capped tribute, named duties, a review date and a right to exit on breach. |
| Territorial claim | Sustain supplied occupation of an eligible claimed settlement through review and secure lawful recognition. | Transfer only the specified eligible settlement. No automatic loss of an entire realm. |
| Succession or civil conflict | Resolve a disputed mandate through hearings, council support, concessions or a bounded internal operation. | Recognized successor, amnesty, local autonomy or agreed split. Respect existing succession locks. |

Do not allow goal substitution after declaration. Any material escalation requires a new reviewed proposal, authority, responses and fresh notice. Explicitly define draw, mutual retreat, loss of cause, destroyed destination, invalidated claim, disappearance of a signatory and coalition collapse.

### Score, exhaustion and negotiations

Separate objective score from willingness to continue. Start each side at zero. A suggested signed advantage from one side's perspective is `clamp(-100, 100, primary + secondary + relief + engagements - breaches)`, with each term a signed net difference. Cap primary progress at 50, secondary at 20, relief at 15 and field results at 15. Deduplicate objective receipts. Reversible control can reduce progress. Repeatedly retaking the same point never mints score. Breach penalties require adjudicated events. Avoid kill-based rewards and do not count a casualty twice.

Track exhaustion per participant from time, permanent loss, unmet wages, displaced households, supply shortfalls and broken promises. Sample once per day with per-source caps. At 60 open talks and discourage new commitments, at 80 strongly prefer withdrawal, at 100 require a ceasefire and a bounded settlement procedure. Score influences negotiation, **never** grants a legal right the war lacks.

Provide an offer builder with white peace, timed ceasefire, safe return, prisoners, route access, reparations, demilitarized district, charter revision, recognition and eligible cession. Show costs, who receives what, projected exhaustion, refusal reasons and conflicts. Validate proportionality, available reserves and rights. NPCs make and counter offers based on achievable goals, expected losses, commitments, trust and time. Require signatories for burdens imposed on allies. Reject expired or edited versions.

Default unresolved wars to a mandatory conference at the configured duration. If no legal terms are accepted within a bounded period, impose the published fallback of mutual withdrawal, protected releases, restoration of prewar legal ownership, adjudication of already-delivered property and truce. Never force an unapproved permanent cession because a clock expired.

<a id="forces"></a>
## 6. Forces, people and supply

### Two legitimate sources of personnel

**Resident service.** Recruit eligible adult residents by identity when their implementation can support the full lifecycle. Check age, home, employment, unique lease, family protections, protected professions, custody, health, prior service and existing duties. Exclude children, civilians who have not entered service, travelers, captives, protected officials, borrowed workers and provider-managed units without consent. Preserve trades, job sites, names, relationships, appearance, gear, capabilities and memories. Restore surviving residents to valid work or a documented recovery state. Never turn every villager into a guard.

**Native professional companies.** Deliver a complete Kingdoms-owned soldier entity and personnel model with a finite, named recruitment pool. This is the reliable standalone path for ordinary villages and distant wars. Fund recruits through a documented settlement service budget, training time, available accommodation and a regional applicant pool. Each applicant has one ID, source, arrival time, cost and service record before muster. A contract moves that person into the roster. No simultaneous civilian copy, no soldiers derived at encounter time from a strength number, no instant refills. Professional recruits must not inflate vanilla villager population, breeding, population-based income, iron farm mechanics or MCA family records. Use separate eligibility and census categories.

**Small-town viability.** A default village can field a watch before constructing a barracks. Give qualifying native towns a single audited starter allocation of basic non-tradable service stock and applicants, scaled to surveyed capacity. No repeating grant on remap, merge, unload, capture, revival or reinstall. If a town is too small, it can issue a funded request for shared defense, become a protected partner or hire a visiting company. Do not let every independent council become a protected capital that can never face a limited conflict. Respect protected political capital seats exactly.

### Structure and specialization

Support individually named soldiers, squads of 3–8, companies of up to four squads under officers, and armies composed of several companies with delegated command. Allow understrength units, splitting, merging, rotations, detachments and orderly transfers. Validate capacity, authority and roster conservation before and after every change. A household cannot supply more eligible residents by creating many tiny companies.

| Role | Distinct game behavior | Restriction or cost |
| --- | --- | --- |
| Local watch | Short home patrols, bell response, refuge and checkpoint duty | Returns home at the end of its shift. |
| Line guard | Holds assigned positions, screens companions and keeps a formation | Fatigue and equipment condition affect cohesion. |
| Ranged guard | Uses the supported Minecraft combat behavior from a valid position | Requires actual compatible inventory and ammunition. Falls back or requests supply when exhausted. |
| Mounted patrol | Fast reporting and pursuit of objectives on accessible routes | Requires a leased mount, appropriate clearance, feed and a dismount plan. |
| Scout and courier | Updates sightings, delivers reports and verifies routes | Information is local, dated and uncertain. No global tracking. |
| Engineer | Restores crossings, prepares temporary objectives and repairs defenses | Requires tools, materials, time and an authorized work site. |
| Medic and bearer | Stabilizes eligible wounded and transports them to care | Finite medical stock and beds. Never reverses confirmed death. |
| Quartermaster and carrier | Manages manifests, transfers, camp capacity and resupply | Finite carrying capacity and travel time. Never duplicates cargo. |
| Officer and standard bearer | Maintains orders, relays signals and rallies eligible troops | Loss can interrupt coordination, with a named deputy and recovery path. |

Give each role multiple ranks, a concrete training requirement, readable strengths and costs, appropriate original visual details and a reliable vanilla-compatible behavior. Support veteran instruction, honorary titles, field promotion with review, retirement and optional reassignment. Cap advantages. Preserve an officer's earned history when moved between companies. Uniform changes must not erase personal appearance.

### Logistics that work without a civic economy

Implement a minimal quartermaster ledger per town. It covers service funds, food, equipment, medical supplies, building materials, transport capacity and unpaid commitments. It must function without taxation, a civic storehouse, villagers ticking in distant chunks or a player stocking every NPC settlement manually.

- Base native income on a recorded, verified settlement capacity, periodically updated from loaded evidence and committed events. Use capped **nonconvertible service credits** and finite provisions for remote productivity. They represent military capacity only. They cannot be withdrawn as items, dropped, sold, used for civilian tax income or paid out as player money. Cap accumulation and reduce it during occupation or shortfalls. A dormant or disputed site cannot generate infinite resources.
- Standard service equipment paid from those credits is tracked, visibly issued and expendable. Keep it nontransferable through death, containers, hoppers, interactions, conversions and modded inventories. Prefer rendering bound equipment from roster state when a transferable stack cannot be secured. Real donated gear must remain distinguishable, with original item data, damage, enchantments and custody preserved.
- Fund player cash contracts only from real escrow. Provide standalone deposits, withdrawals by permission, receipts, refunds and legitimate noncash volunteer rewards. Default to an exact, documented vanilla denomination. When civic goods are connected, select one source for each budget period and settlement. Reconcile outstanding balances before changing sources. No double production, duplicated pay or automatic conversion of virtual stock.
- Protect the civilian floor across **all** service leases. Start at 60% of eligible home adults rounded up for those retained. For 11 counted adults, keep at least 7 civilians. If 2 of the other 4 already serve, at most 2 more may leave and protected jobs may reduce that further. Reserve food for the home population before departure. Do not charge field personnel twice through civilian needs.
- Separate readiness, morale, cohesion, fatigue, injury and political exhaustion. Training takes time at a suitable site. Marching consumes supplies. Rest, rotation, care and reliable wages help recovery. Prolonged shortage prompts rationing, negotiations, return or lawful discharge. No deprivation-driven massacre.
- A readiness preview must compute journey, return margin, stock on hand, expected consumption, confirmed deliveries, shortfall date, pay period, local reserves, fit strength, route confidence and blockers. Changing a roster invalidates the quote. Do not let a partially equipped roster slip through a permissive conditional. Reorganize into a smaller ready detachment explicitly.

**Worked supply test.** Twelve deployed personnel at six nutrition each per day carrying 216 nutrition have three full days. After one day they hold 144. Dispatching 72 from a depot reduces that depot immediately into transit, without extending the army's forecast of guaranteed stock. After a second day and successful delivery the army has 144. A lost convoy leaves 72. Save and reload before delivery, repeat the arrival signal, then check the same figures.

Give every convoy a manifest, reservation, owner, route, departure, travel progress, risk, escort, delivery window and fallback depot. Permit split delivery, redirection, interception under a valid objective, return, relief priority and recovery of stranded cargo. A lost load becomes a specific recorded loss or captured consignment. Never credit it at both destinations. A surrounded army cannot eat from a distant warehouse.

### Places that matter

Ship a muster point, watch post, training yard, barracks, supply depot, field camp, infirmary, command standard and refuge. Provide inexpensive marker or designation options for existing buildings, craftable native controls, optional original templates and informative block interactions. Give each a functional capacity, validity conditions, owner, removal consequence and repair process. An unmodified generated village needs safe fallback gathering and refuge points. Do not require construction of all facilities to begin.

Validate actual site access on load. Avoid overwriting builds, beds, active job sites, inventories, portals, roads or other mods' structures. Breaking a marker never drops stored assets or instantly ends a siege. Lost capacity produces an over-capacity warning and a relocation task. Store a fallback location and verify it before use.


<a id="strategy"></a>
## 7. The campaign map and autonomous rulers

### Build a world graph without permanently loading chunks

Index settlements, camps, towers, institutions, crossings, ports, depots and verified route junctions by dimension and spatial cell. Connect a bounded number of plausible neighbors. Each edge records distance, direction, known hazards, movement classes, capacity, transit rights, weather effect when known, reliability, last survey and current closures. Reuse discovered sites where enabled. The minimal graph must also work with optional exploration and evolution features off.

- Start with a coarse contact graph between recognized neighbors. Distinguish inferred travel estimates from surveyed routes. Unknown terrain costs more and cannot authorize a physical placement, a definitive claim of impassability or a shortcut across a known barrier. Verify the final approach before materializing units.
- Implement overland travel, river crossings and water links between verified landings. Transport by water requires capacity, a suitable departure and destination, an embarkation interval and a recoverable manifest. Handle closed ports and unloading safely. No assumptions that an island has an overland route. Cross-dimensional war is off by default. Never compare naked coordinates from different dimensions.
- Route planning must consider travel time, current supply range, lawful access and confidence. Use cached paths with versioned invalidation. On a changed edge, hold at the last valid point, reroute, request access or withdraw. Preserve progress and charge actual travel once. An army on the map cannot instantly appear in a distant home defense.
- Assign theaters with defensible objectives, reserves and time windows. Detect opposing movements on the same edge with overlapping time intervals. Create one encounter for that crossing, even when both planners notice it. Enforce exclusive commitments and theater boundaries.
- Intelligence has source, subject, approximate location, observation time, expiry and confidence. Recent scouts narrow ranges. Old reports widen and expire. Public borders and allied summaries must not reveal concealed parties, exact inventories, undiscovered coordinates or live player locations. Use equivalent information restrictions for AI.

### Four levels of decision making

| Layer | Inputs and output | Initial cadence |
| --- | --- | --- |
| Council | Personality, security, claims, obligations, home conditions and public opinion. Chooses policy, spending, negotiations and calls for aid. | Staggered every 6,000 simulation ticks plus significant events. |
| Marshal | Available companies, objectives, uncertainty, routes and supply. Assigns operations, reserve thresholds and recall conditions. | Every 600 ticks or on a major change. |
| Captain | Local progress, current mandate, fatigue, weather, morale and reported obstacles. Chooses a feasible next task or withdrawal. | Every 100 ticks or when blocked. |
| Local controller | Legal nearby observations, navigation, formation slots, current task and pending interactions. | Bounded staggered updates, using normal entity ticks for motion. |

Persist a small, explainable personality for each ruler and relevant officer. Include caution, duty, ambition, generosity, patience and willingness to compromise. Derive identities from available people or the standalone council. Do not assign permanent moral alignments by culture. A new ruler inherits institutions, obligations and history. Personality influences choices within the law.

**Implement a deterministic utility planner.** Generate candidates for staying at peace, mediation, investment, demobilization, relief, defense, resupply, withdrawal, guarantee, alliance, demand, campaign, surrender and reconstruction. Reject illegal or unaffordable actions before ranking. Record the top choices and rejection codes in a bounded private trace. For example, evaluate normalized inputs with starting weights as follows.

```text
benefit = 30*security + 22*duty + 18*goalValue + 12*publicSupport + 8*trustGain
cost    = 24*expectedLoss + 20*supplyRisk + 18*exhaustion + 16*homeExposure
          + 12*uncertainty + 10*escalationRisk
utility = benefit - cost + boundedTraitBias + continuityBonus
```

All features are action-specific, scaled from 0 to 1. Model uncertain estimates conservatively. Limit trait bias to ±8, tie-break by stable ID and allow a small continuity bonus. Require an offensive plan to beat the best peaceful option by a meaningful margin, initially 12, for two reviews unless responding to a verified emergency. Keep an explicit minimum commitment time, interruption rules, retry backoff and cooldown for failed proposals. Seed any variation once per decision and persist it. Record why in plain language, such as “The council declined. Sending the watch would leave only one day of food for the town.”

Prevent a permanent early empire through administration costs, minimum local reserves, distance friction, mounting exhaustion, defensive leagues, limited concurrent offensives, occupation burdens, rebuilding protection and meaningful independence. Do not silently change the victor or strengthen a side after the fact. Track dominance, first-war time, peace frequency, repeated targeting, recovery time and impoverishment across diverse seeds. Investigate both endless warfare and a world that never acts.

### Calibration fixture for an unattended war

In addition to the ordinary-world tests, build a reproducible test fixture with the following starting conditions. These are fixture values. Do not grant them automatically to every generated village.

| Party | Resources and commitments | Observable decision |
| --- | --- | --- |
| Alderford | 6 fit professionals, 216 nutrition allocated to field service, 2 required at home, a funded 72-nutrition relief contract | May assign at most 4 away. A full 6 consume 36 per day. The reserved shipment is additional stock in separate custody. |
| Greybank | 8 fit professionals, 240 nutrition, 2 required at home, toll authority expiring on day 4 | May send 6 for a four-day operation costing 144 nutrition before contingency and home consumption. A delay changes the feasible plan. |
| Highmere | 5 fit professionals, 150 nutrition, 3 required at home, one guarantee and a separate depot obligation | Can provide 2 personnel or propose supplies. It cannot commit the same people to both fronts. |

Start after founding protection, with previously surveyed routes, the toll dispute, a lawful response window and both peaceful and contested solutions available. Use a one-day direct route and a three-day alternate. Fix the intelligence dates and record the seed. First verify that all three councils can afford at least one candidate. In a second run exhaust Greybank's available stores before authorization. It should refuse, postpone or negotiate with a specific reason. In a third run disable the civic adapter before the first tick. The same purely native inputs must yield the same judged options and costs.

### Give peacetime equal attention

NPCs train replacements, repair losses, negotiate transit, patrol, rotate garrisons, sponsor escorts, stage public exercises, retire veterans, respond to petitions and publish offers. A council cannot repeatedly declare war on the only reachable neighbor. Preserve at least one constructive action for a town too poor to campaign. A prosperous, peaceful relationship should be a stable and observable outcome.

<a id="simulation"></a>
## 8. Unloaded simulation and live encounters

This is the critical engineering problem. Build a walking demonstration early, then expand it. Use **one engagement with two ways of executing it**. There is never a remote battle and a separate live battle for the same people.

### Admission and offline fairness

1. Establish lawful stakes, current authority, a frozen maximum set of effects, admissible participants, deadlines and a representation epoch. A policy can tighten at any time. Newly relaxed rules cannot expand an admitted engagement.
2. Pure NPC conflicts may resolve remotely on the living-world preset, even with no affiliated player anywhere. No nearby-player requirement for the campaign clock, decision, movement, relief, battle, negotiation or recovery. The server must actually be ticking. Do not change an operator's empty-server pause setting.
3. Classify interests per objective and asset. Treat a player-governed town, protected player home, private asset, personal loan or explicitly protected family as protected even after logout, delegation or a temporary government change. A coalition cannot bypass protection by naming a different primary target.
4. In the default protected mode, require a notified, eligible defender and a valid response window for irreversible action against those interests. Apply any stricter existing defender-online rule. Neutral spectators and attacker alts cannot admit it. During absence permit planning, movement and bounded provisional pressure. Do not seize property, incur irreversible protected losses, drain protected supplies or award a win on timeout.
5. For a disconnect during a lawful fight, preserve established facts and apply a short published reconnect grace. Finish only already authorized safe actions. At expiry, suspend protected stakes, restore safe positions or offer withdrawal. Repeated disconnects cannot reset progress, refund paid costs twice or hold every other theater hostage. End a permanently blocked objective by neutral disengagement and cooldown. Never turn a disconnect into consent.
6. Unrelated civic events keep their existing gate. Legacy witnessed events finish under their saved rules. Provider-owned battles follow their own documented restrictions. A military decision cannot authorize a covert mission by implication.

### Remote resolver

Use deterministic, bounded resolution steps, initially 100 simulation ticks per active encounter. Consume only eligible roster entries already in confirmed abstract custody. Persist a compact trace with seed, step, roster revision, strength bands, supply, morale changes, progress, withdrawals and affected IDs. Stable iteration and fixed-point arithmetic must give reproducible results.

- At a step boundary, gather both sides and legitimate arrivals from the same snapshot. Check ceasefires, deadlocks, surrender offers, remaining mandate, clocks, objectives and protected stakes **first**.
- Compute each company's contribution from fit personnel, role suitability, readiness, cohesion, fatigue, supply and verified site conditions. Cap modifiers and local capacity. A large reserve cannot count as physically present. Set the contribution of absent, duplicate, incapacitated, surrendered or unproven units to zero.
- As a starting model use `fit × readiness × cohesion × supply × siteFactor`. Normalize the first three multipliers after headcount to 0–1 and bound the site factor to 0.8–1.2. Apply competition using `(A-B)/max(1,A+B)`. Do not turn a small advantage directly into victory. Equal forces contest or stall. Unopposed control still requires eligible presence, time and supply.
- Calculate simultaneous bounded fatigue, morale, equipment wear, displacement, injuries and withdrawals from the snapshot. Use a saved, deterministic per-step stream only for permitted variability. Apply effects to named eligible entries once. No loss without contact or an explicit lawful hazard. No attrition for merely waiting on an offline protection gate.
- Native professionals may suffer permanent losses under the published casualty preset. Default remote outcomes for real resident volunteers to wounds, retreat or documented captivity. Do not kill offscreen MCA relatives, change live inventories or synthesize a Minecraft death event for an unloaded entity. Resident service requiring unavailable entity evidence remains pending or returns safely. A force composed of native professionals must still resolve a complete war unaided.
- Evaluate progress, surrender, withdrawal and deadlines, then commit a single result. A deadline without a completed objective is a draw or withdrawal under its terms. Queue authorized history, returns and settlement effects only after commit.

Calibrate against observed live encounters. Equal outcomes across modes mean consistent resources, stakes and broadly comparable distributions. Exact live results can differ when Minecraft physics, terrain or player action intervene. Never secretly compensate by killing a survivor or resetting an objective.

### Ownership handoff

| Representation | Allowed work | Exit proof |
| --- | --- | --- |
| Strategic | Remote resolution owns eligible roster, inventory and clock. | Persist a freeze at a completed step with the next epoch, exact roster, objective progress and remaining time. |
| Preparing live | Stop abstract resolution. Reserve entity budget, verify loaded area, choose safe locations and journal each intended materialization. | Confirm one entity per selected identity and validated positions. Unselected members stay in noncontributing reserve. |
| Live | Server entities own health, movement and interactions. Strategic service may receive orders, supply and arrivals. No parallel remote attrition. | A server-confirmed result or a freeze with a complete last observation and reconciled pending events. |
| Returning to strategic | Stop accepting stale orders, drain pending events, journal state, confirm removal or return to the owner, reconcile equipment and release tickets. | Every ID accounted for. Increment epoch and resume at the next unresolved step. |
| Recovery required | Fence the affected units and assets. Inspect saved entity, journal, provider and destination evidence. | Resume only with proof of one owner. Expose an operator repair preview if evidence conflicts. |

Use separate enter and exit radii with a dwell interval. Example defaults are 128 blocks in, 192 out and 200 ticks before packing. Require relevant ticking terrain for actual materialization. Observers can cause a visible scene without authorizing hostile actions. A crowd cannot create more participants. Handle incomplete chunks, portals, spectators, teleportation, rapidly oscillating boundaries, paused integrated servers and multiple players arriving at different edges.

Materialize near the last verified route position and current objective progress. Check collision, ground, water, border, visibility, paths and protections. Never spawn combatants inside a sealed home or on top of a player. Delay visibly or use a verified approach when blocked. If only part of a large encounter fits, allocate fair live quotas and timed arrival cohorts. Reserve forces consume logistical resources but exert no invisible direct damage on the live battlefield.

**Failure rules.** Missing entity lookup does not mean death. A chunk unload does not prove custody. A dimension change does not grant travel completion. An entity saved immediately before a crash may already exist when the journal resumes. Use a durable manifest, operation ID and epoch, reconcile both ends on restart, and reject late callbacks from previous epochs. Reuse the principles of the existing travel journal. Avoid serializing and restoring a player as a mob. Never pack a provider-owned unit without explicit provider support.

### Canonical processing order

Use one documented ordering for same-tick decisions. Resolve simultaneous mutually exclusive intents by revision, a stable sequence and a disclosed tie rule. For example, a ceasefire accepted at the same boundary as a capture threshold cancels the uncommitted capture. An already committed delivery remains delivered.

1. Reconcile prior confirmed writes, representation changes and outstanding ownership conflicts.
2. Apply revocations, new protection decisions, lawful peace and expirations.
3. Validate orders, reserve resources and deliver due movements once.
4. Snapshot eligible forces and advance either strategic or live outcomes for each engagement.
5. Resolve simultaneous outcomes, custody, objectives and new obligations in one authoritative change set.
6. Persist effects before performing external mutations. Publish filtered deltas only from confirmed state.
7. Rebuild invalidated indexes, release unused capacity and enqueue the next due evaluation.

Test this sequence with the same input events submitted in opposite network arrival orders. Where the server's accepted order genuinely matters, keep the sequence in the replay log.

### Required transition test

Start 18 attackers against 14 defenders. At step 7 one attacker has withdrawn, two defenders are recovering, and a supply shipment is in transit. Save. Bring in two players from opposite sides of the map simultaneously. Observe 17 and 12 available personnel across deployed and reserve sets. Resolve one more withdrawal in live play. Leave, restart during packing, then return. The total original 32 identities must still be accounted for. Check that the extra withdrawal occurred once, the convoy has one custodian, the seed and step did not rewind and the next order targets only the current epoch.

<a id="field"></a>
## 9. Field orders, objectives and sieges

### Make a command feel immediate

Ship a rebindable field command wheel and a full keyboard/list equivalent. Selection supports a squad, company, permitted nearby detachments, saved groups and a clear all-selection reset. The server issues short-lived selection handles. Preview the reachable destination, facing, formation footprint, invalid ground, estimated arrival and affected count before confirmation. Use the world cursor, a map pin or a marked standard. Provide cancel, replace, append, repeat patrol and return-to-standing-orders actions.

| Orders | Visible success condition | Required failure behavior |
| --- | --- | --- |
| Move, follow, hold, face and regroup | Members reach assigned slots or report bounded exceptions. | Recompute blocked slots, identify stragglers, then offer an alternate rally point. |
| Guard a site, patrol a route, watch a crossing | Maintain a visible duty area or visit checkpoints in order. | Stop at the last lawful node if access changes. |
| Escort, deliver, recover and evacuate | Protected subject or manifest reaches a verified destination. | Preserve custody, signal a delay and offer a safe return. |
| Observe, report and relay | Produce a dated observation or deliver the sealed order. | Report uncertainty. Never manufacture current enemy locations. |
| Contest, defend, relieve and reinforce | Participate in the specified valid objective and respond to its state. | Halt on surrender, invalid permission, exhausted commitment or a closed objective. |
| Disengage, withdraw, rally, rest and return | Leave the area, account for survivors and release or renew the assignment. | Seek safe passage or enter an explicit stranded state with a relief task. |

Offer line, column, loose spacing, compact guard and ring formations. Give each a preview, spacing setting, orientation, leader slot, movement behavior and fallback for narrow terrain. Assign stable slots, avoid unnecessary reshuffles, compress through doors and reassemble afterward. Bound path requests, handle elevation, rivers, fences, gates, bridges, crowds and unsuitable mounts. A blocked unit must not repeatedly replan every tick, break terrain or teleport to catch up. Keep formation behavior subordinate to survival, authorized interaction and withdrawal.

Support local immediate orders and strategic objectives delegated over distance. Remote changes have a forecast delivery time based on communications and current route evidence. A valid peace or cancellation takes effect server-wide immediately. Distinguish pending, received, executing, blocked, completed, cancelled and superseded orders. Display a short reason, next action and officer acknowledgement. No mandatory command item. A cosmetic standard, bell or field journal provides convenient shortcuts using the same permission checks.

### Live encounter rules

Implement genuine native Minecraft AI for the new entities, including navigation, valid target selection, normal game combat interactions, equipment use, recovery, avoidance, panic, retreat and surrender. Exercise each supported role in the actual game. Keep ordinary trades, custom interactions and family AI intact outside service. For an adult resident whose existing AI cannot safely accept a reversible role, use a supported service task or explain ineligibility. Never replace the person's entity with an unrelated clone.

Enforce a centralized, server-side participation policy for acquisition, continuation, damage, area effects, delayed effects, objective credit, custody and rewards. A nearby villager with a guard-like profession, a golem or a pet does not automatically belong to the defense. Resolve source ownership, actual affiliation, engagement, location, time, protected status and friendly-fire policy. Clear stale hostile goals on peace, surrender, allegiance or custody change. Limit interception to Kingdoms-managed interactions. Do not globally rewrite unrelated Minecraft combat or scoreboard teams.

Deliver distinct field encounters, convoy escorts, patrol incidents, contested crossings, relief actions, blockades, garrison defense and sieges. Give both sides meaningful non-damage actions. A player can open an authorized route, deliver provisions, rally a tired company, carry a dispatch, evacuate civilians, staff an infirmary or negotiate a pause. Award contributions only for verified useful changes.

### A siege is a sequence of decisions

1. **Survey and announce.** Identify public approaches, a fallback rally location, a valid command site, civilian refuges, eligible depots and exits. Present terms, notice, visible stakes and the defender's alternatives. If a valid site cannot be established, allow relief, withdrawal or negotiation.
2. **Establish the camp.** Commit a finite roster, camp supplies, command presence and a route. Allow defenders to demand terms or organize a relief effort. A camp with no staff or supplies cannot sustain pressure.
3. **Contest access.** Track entry and supply points as individual objectives. A blockade requires adequate maintained presence on the relevant verified routes. A successful convoy increases stores and resets the applicable shortage forecast. One unattended flag cannot close every road.
4. **Resolve the outer objective.** Offer negotiated access, temporary game-defined engineering work or a contested gate. Use original scaffold, barricade, repair and signal visuals tied to timed work and supplied crews. Provide a virtual progress equivalent in protected areas only if the objective itself is lawful. Never use abstract progress to bypass property or claim permissions.
5. **Contest the seat.** Require a connected open approach and a supplied, valid company at the command site. Sustained opposition pauses or reverses progress. Defenders may reopen the route, relieve the town or accept a versioned surrender. Avoid spawn and respawn areas.
6. **Conclude or lift.** Resolve on verified control, surrender, successful relief, forced withdrawal, supply collapse or deadline. Enforce reinforcement caps, return unused supplies, release temporary access, clean up works and produce a result both parties can inspect. A field victory can establish temporary control. Permanent sovereignty needs a separate legal process.

**Initial objective rule.** Require at least two fit authorized personnel or an explicitly configured small-watch threshold, a valid supply link or carried stock, and 1,200 eligible simulation ticks of uncontested command-site control after the approach opens. A contested interval pauses the timer. After a short grace, absence decays progress. Measure elapsed eligible simulation ticks independently of scheduler calls and real time. Display which condition is missing. If the required objective cannot be reached legitimately, offer an alternate legal goal before declaration or conclude inconclusively.

Ship three validated layouts for an open village, a walled town and an irregular or coastal settlement. Derive additional layouts from actual recognized sites. Handle no gate, no central bell, multiple levels, underground rooms, islands, modded buildings and overlapping footprints. A building appearing or disappearing mid-event requires explicit revalidation. Never move the victory point under a waiting army.

Property changes default to reversible, Kingdoms-owned temporary works. Use a bounded world-edit journal with permission checks, original state, expected replacement, owner and cleanup receipt. Respect claim denials and game rules. Skip inventories, block entities of unknown type, protected terrain and edited replacements. If a player changed a block after placement, report the conflict and preserve their edit. Do not use uncontrolled destruction or alter terrain in unloaded simulation.


<a id="aftermath"></a>
## 10. Occupation, recovery and memory

**Keep three separate facts visible.** The settlement's cultural identity answers where it came from. The sovereign answers who has legal authority. The occupier answers who presently holds military control. None confers personal ownership of houses, livestock, inventories, waystones or claims. A captured seat must not rewrite a kingdom's entire membership.

An occupation is a timed mandate with a responsible officer, garrison roster, supply floor, permitted services, restrictions, local support, legal basis and review date. Require a funded garrison. When it departs, a relief force succeeds, the mandate ends or supply fails, evaluate withdrawal, negotiated autonomy or restoration. Never leave an unstaffed occupation indefinitely. Publish the reason for a change and preserve the original name, heraldry history, discovery, family links, professions and aliases.

Give players and NPCs choices during recovery.

- **Relief and legitimacy.** Deliver food, restore a crossing, reopen a workshop, return residents, compensate losses and negotiate local officials. Neglect increases dissent. Sustained service improves compliance gradually.
- **Dissent and civil war.** Track concrete grievances and eligible supporters. Escalate through petition, hearing, concessions, monitored autonomy and only then a lawful uprising. A functioning local council may ask for guarantees. Use one rebellion ID across civic and warfare systems. Never activate opt-in authored drama as a side effect.
- **Captives and missing personnel.** Record identity, custodian, condition, origin, expiry, exchange eligibility and return route. Ship release, exchange, funded ransom, rescue, parole, amnesty and automatic humane expiry. Prevent simultaneous criminal detention and military custody. No forced player detention by default. No child conscription, military captivity of children or civilian targeting.
- **Wounds and loss.** A field withdrawal, missing report, incapacitation, confirmed death, revival and demobilization are different outcomes. Reserve beds, caregiver time and supplies. Issue property or corpse drops once through the verified owner. A revival reconciles the old identity without minting equipment, benefits or another casualty. Do not auto-enlist a revived person.
- **Reconstruction.** Destroyed functionality requires a concrete repair or recovery task. Never claim to have rebuilt physical terrain offscreen. Show reserved resources, responsible worker and outstanding placement. Restore access, staffing and income only as each prerequisite returns.
- **History.** Record declaration, reasons, commanders, major movements, decisive actions, relief, losses, treaty text, territory history and outstanding debts. Offer a memorial page, veteran service book entries, local noticeboard summaries, optional memorial markers and named honors. Separate private family information from public history. Let former rivals rebuild relations.

At the end of every war, prove a conservation statement. Every original and reinforcing identity has exactly one current disposition. Every item and coin has one owner, a verified use, a recorded loss or an outstanding obligation. Every temporary ticket, order, AI override, map marker, access grant and reservation is released or linked to a specific follow-up task.

<a id="experience-design"></a>
## 11. Screens, content and authoring

### War Room and first session

Extend **K → Kingdom Tasks**. A player outside a settlement can still find service, pending duties, a route back and a readable explanation of the server's policies. At a village offer **Ask about local affairs**, **Volunteer**, **Help civilians** and **Open War Room**. Use the Book of Kingdoms for tutorials, the Ledger for places and history, and the same underlying views in commands. All ordinary play must be possible without operator access. On a fresh world, normal recognition of inhabited villages is sufficient. Do not require a faction mapping, bound claim, placed capital, civic ruler, drama opt-in or manually granted command permission to experience the basic loop.

| Surface | Information available at a glance | Primary actions |
| --- | --- | --- |
| Overview | Current mandate, next deadline, immediate danger, recent changes, active decisions and one suggested next move | Respond, delegate, decline or open the relevant record. |
| Campaign map | Discovered towns and roads, known control, fronts, uncertainty, route cost, army estimates and last report time | Filter, compare routes, select a company, send a scout, plan relief or review a claim. |
| Muster and roster | Eligible personnel, readiness blockers, dependents where authorized, training, veterans, capacity and expected return | Recruit, organize, appoint, rotate, discharge and recall. |
| Logistics | Stock remaining, civilian reserve, exact shortfalls, projected deliveries, wages and funds at risk | Reserve, fund, deliver, reroute and inspect a manifest. |
| Council and diplomacy | Evidence, relationship history, signed commitments, proposed terms, reasons for refusal and costs | Petition, mediate, counter, call allies, authorize or sign. |
| Field display | Current selection, acknowledged order, morale, casualty status, objective and withdrawal route | Issue or cancel an order, delegate and offer surrender. |
| Recovery and chronicle | Missing people, repairs, released prisoners, due obligations, before/after boundaries and honors | Reunite, exchange, rebuild, appeal, review or honor. |

Build a native pannable, zoomable campaign map with stable focus, layered symbols, a legend, date-stamped intelligence and a sortable list fallback. It must work without a map mod or a full terrain scan. Use schematic geography when terrain is unknown. Distinguish reported positions from confirmed positions with shapes and labels. No client-side knowledge of hidden locations. An external map integration may display only the same filtered facts.

Follow the existing parchment, heraldry and book presentation. Use compact drill-downs, persistent back navigation, search, readable lists, tooltips and actionable empty states. Answer “Why can't I do this?” with a reason, owner and remedy. Example copy follows.

> **The North Company cannot depart.** Twelve volunteers are ready. The depot is short 36 nutrition for the return trip. Send eight now, arrange a delivery, or wait for the evening convoy.

A reduced departure must recompute its own quote and require confirmation. Destructive or binding choices show target, affected parties, cost, duration, protected exceptions, expiration and cancellation terms. Confirm against a versioned server quote. Show what changed if it expired.

Provide adjustable UI scale, keyboard-only operation, remappable controls without conflicts, reduced motion, accessible text and icon pairs, color-independent allegiance, subtitle support, compact multiplayer notices and a quiet mode. Battle alerts must coexist with boss bars, chat, recipe viewers and overlays. Test the smallest supported scaled GUI, large scale, ultrawide, long settlement names, CJK wrapping and controller-friendly focus navigation. Suppress repeated announcements. No forced full-screen interruptions.

### Content floor for release

These are proposed minimums for a substantial first release. Implement every earlier named mechanic as well. A definition counts only when it changes behavior, is reachable, localized, documented and tested.

| Content | Required scope |
| --- | --- |
| Military identity | Six original cultural presentations corresponding to Serenum, Lunari, Madera, Anemosia, Yew and Shimaguni. Use existing palettes, symbols, language and lore. Include rank accents, standards, map markers, service honors and settlement-specific company names. |
| Doctrines | At least six transferable doctrines covering home defense, relief, mobility, endurance, coalition service and negotiated restraint. Define preferred goals, reserve threshold, risk ceiling, report needs, withdrawal and peace behavior. No innate racial stat bonuses. |
| Units and sites | All nine role families and nine site functions in §6. At least three meaningful training or service tiers, original textures and readable role/equipment changes. |
| Scenario variation | All eight goal families, the three siege layouts, land and water logistics, independent and coalition campaigns, one internal conflict and three repeatable training exercises without permanent loss. |
| Service work | At least 16 templates including patrol, escort, muster, scout, deliver, relay, repair, investigate, mediate, evacuate, shelter, recover, exchange, relieve, rebuild and memorialize. Include paid and volunteer routes. |
| Presentation | Original icons, consistent render layers, contextual animations for marching, signals, fatigue, surrender and return, restrained positional audio, subtitles, battle reports and distinct peace/recovery feedback. |

Give each culture a researched style sheet based on the actual installed definitions. For example, carry Shimaguni's moon-and-waves motif into its pennants and maritime service honors. Never designate Akatsura, manufacture a historical alliance or assign a forced political rivalry. Allow datapack cultures to use a complete generic style and choose their own doctrine. No copied textures, logos, dialogue or sound files.

### Data and public API

Add a dedicated reload root such as `data/<namespace>/mcakingdoms_warfare/`. The existing core registry rejects unrecognized folders under `mcakingdoms/`. Preserve `warfare/world` data and provide explicit mapping for existing `mcakingdoms_realms/military_doctrines` when present. Do not require that directory in standalone mode.

Define validated schemas for roles, training, site rules, loadouts, formations, doctrine, goals, peace clauses, contracts, incidents, map styles and balance presets. IDs are namespaced. Validate bounds, references, tags, cycles, expression complexity, localization references and resource limits. No arbitrary script execution. Stage a complete consistent snapshot and swap it only after validation. Report file and field errors. Retain the previous good snapshot on failure. Freeze active terms and costs by finite stored values or a retained version. Apply stricter safety settings immediately.

Example proposed fixture at `data/example/mcakingdoms_warfare/goals/ford_relief.json` follows. Implement it or update the example and tests together.

```json
{
  "schema": 1,
  "name_key": "war.example.goal.ford_relief",
  "kind": "mcakingdoms:relief",
  "requires": ["mcakingdoms:verified_route", "mcakingdoms:funded_manifest"],
  "objective": {
    "type": "mcakingdoms:deliver",
    "minimum_nutrition": 72,
    "window_ticks": 48000
  },
  "allowed_terms": ["mcakingdoms:temporary_passage", "mcakingdoms:white_peace"],
  "allow_occupation": false,
  "allow_cession": false
}
```

Deliver an example pack and companion resource pack with the goal, a company, a doctrine, a contract, a site and a new heraldic set. Include intentional invalid cases in test resources only. Exercise real loaders and `/reload` during a live operation.

Preserve binary compatibility for `api.warfare.WarfareApi`, existing `api.realms` entry points and published addon surfaces. Add a versioned native API with immutable views, capability discovery, intent submission, refusal codes and committed events for declaration, muster, dispatch, encounter transition, relief, casualty, control change and peace. Keep provider classes out of the API jar. Define thread rules, lifecycle, event ordering, privacy context, deduplication keys and reentrancy rejection. Compile the existing addon and a new standalone observer example against only the API artifact.

Update `en_us`, `es_es` and `zh_cn` strings, guide links, narration, accessible labels, refusals, command help, configuration descriptions and subtitles. Follow the existing guide schema and translation coverage tests. Provide matching recipe, advancement, loot and model data where used. Keep data generation reproducible.

<a id="compatibility"></a>
## 12. Protection, multiplayer and optional integrations

### Player and server policy

Default to allowing NPC-versus-NPC play and voluntary player-versus-NPC service. Player-versus-player participation requires server permission and explicit enrollment under the configured rules. Observe server PvP settings, teams, permissions, claims, protected capital seats, treaties, spawn protection, safe conduct and the stricter participant rule. No aggression by proxy through borrowed units, pets, familiars, converted entities, delayed effects or an allied player. A kingdom member, relative, merchant or nearby spectator is not automatically a combatant.

Scope checks to the actor and effect. Validate both at request time and when the effect occurs. If the responsible owner, permission, treaty or protection cannot be established, withhold the contested effect and surface the reason. Do not assume a missing optional mod on a fresh world means every independent action is forbidden. Preserve unrelated gameplay.

Use server-side interest filtering for every task, API view, map overlay, tooltip, tab completion, notice and packet. Keep trusted operator diagnostics separate. Bound page sizes, strings, list counts, coordinates, orders, selection lifetime, packet rate and queued work. Reject invalid IDs, dimensions, stale grants, invalid enum values, repeated receipts, stale quotes and out-of-range interactions without side effects. Invalidate caches on role change, logout, faction switch and world stop. Version changed protocols and return actionable mismatch messages.

### Adapter contracts

Read the actual source and installed versions before relying on a capability. These rows describe required behavior. They do not assert that every companion already supplies the needed API.

| Integration | Required behavior and failure path |
| --- | --- |
| Living Realms | Reuse existing sovereignty, leaders, resident leases, supplies, trade, tribute, law, uprising, missions and news where available. Replace independent military execution with proposals to the common service. On disable, settle or fence civic assets. Native professional campaigns and all ordinary player workflows continue. No new taxes or civic simulation to fund them. |
| Recruits | Preserve the existing distinction between audited 1.15.2 military hooks and separate unit/governor abilities where verified. Preserve lending, recall, original orders, owner veto and durable restoration. An absent or unsupported provider disables only its features. Never treat a private recruit as free manpower. |
| Recruits: Living Villages | Preserve audited jar gating, protected resident startup safeguards, binding and native authority. Link foreign events by stable external ID. One battle owner per footprint. Observe or defer where the provider owns resolution. Do not create a second garrison or automatically adopt abandoned claims. |
| MCA Reborn, Mob Compat and Corpses | Preserve canonical identities, family, appearance, profession, interaction, conversion and revival. Exclude fake or proxy entities and hostile substitutions. Ensure one death, one set of drops and one revival transition. Exercise vanilla villagers in a separate suite. |
| MCA Capitals | Continue read-only deference, quarantine and crown restrictions. No campaign declaration or transfer through an alternate UI, council, regent or NPC planner when external authority forbids it. |
| MCA: Crime | Distinguish lawful participation, witnessed misconduct, surrender, war custody and criminal warrants. Use verified jurisdiction hooks. Prevent double punishment, custody, loot or blanket immunity. Without a bridge provide native military records only. |
| MCA: Quests, Conversations and Reputation | Offer contracts, council dialogue and verified standing changes through available APIs. Use one completion receipt. Always provide Kingdom Tasks alternatives. Respect standing synchronization modes. |
| Townstead, Workers, currencies and storage | Honor employment leases, buildings and needs. Use actual supported denominations with exact accounting. Skip private or locked inventories and individualized loot. Never assume arbitrary handlers can reverse a transfer. |
| Evolution, guilds and existing routes | Preserve opt-ins, voluntary guild identity, civilian access, active protection duties, agreements, safe conduct and existing scenarios. A relief job must remain available without a guild or paid quest provider. |
| JourneyMap, Xaero's, atlas mods and Waystones | Project permitted knowledge only. Remove stale overlays on revocation. Map travel never moves an army, pays a route cost or satisfies an escort by itself. |
| Other settlements, claims and Runecraft RPG | Respect provider ownership, actual claim permissions, spell and summon attribution, friendly entities, server performance and pack-specific rules where installed. Test the real available combination. Keep native behavior complete outside the pack. |

For every integration publish a health row with detected version, verified capability, active owner, refusal reason, outstanding obligations and safe fallback. Do not loosen existing exact-version or hash gates to make the test matrix green. A missing optional companion must not crash a clean standalone installation.


<a id="operations"></a>
## 13. Save upgrades, operator controls and performance

### Upgrade without losing a world

Work only on disposable fixture worlds and verified backups. Build fixtures from 0.4.2 and representative older supported saves before replacing any writer. Inventory actual schema versions, store names, legacy Ultima mappings, config precedence, API consumers and live obligations. Avoid rewriting unowned files. Support a read-only preflight report with counts, conflicting IDs, expected changes and blockers.

| Existing data | Upgrade rule |
| --- | --- |
| Untouched world with no civic data | Initialize only the selected native services. The native path can start without generating or opening a realms file. |
| Existing names, aliases, residences, personal discovery, governments and external bindings | Preserve IDs and visibility. Resolve alias collisions through the existing merge preflight. If two sides would become one, suspend the affected action and adjudicate explicitly. |
| 0.3.x provider campaign, accord, transfer, claim or temporary orders | Keep original provider, deadlines, consent, snapshots and evidence. Link a read projection. Let verified legacy reconciliation finish. Never translate a foreign relation into a new native land title. |
| 0.4.x army or pending event | Map each roster member, issue, lease, commander, target, objective, waiting rule and remaining time once. Keep the existing witnessed restrictions for already prepared events. Never reevaluate an old declaration under more permissive rules. |
| Admitted live event, travel or inventory journal | Finish through a verified compatibility path or hold safely before migration. Record exactly which executor owns completion. An old pending effect and a new executor must never both run. |
| Occupation, tribute, vassalage, uprising, covert operation or detention | Preserve lawful ownership, mandate, existing protection duties and original custody. Link related records. No revival of expired rights or second pay period. |
| Civic module being removed | Supply an in-game and command-assisted transition in the full build. Return loans, finish transports, settle commitments, export stable political links, retire civic military execution and produce an in-world readiness report with the recorded migration revision. Keep dormant civic saves intact. Standalone recognizes the transition and uses no civic code. |
| Missing legacy owner or conflicting evidence | Preserve records and refuse unsafe mutations. Explain which data is unresolved and how to finish using a matching build on a copy. Never silently discard people, replace a damaged file with blank state or bypass an existing startup protection. |

Use deterministic import keys such as `sourceStore + sourceId + schema + operation`. Stage an import plan and checksum. Write and validate the destination before recording the source handoff. Persist an exclusive ownership marker and receipt. Resume safely after interruption at every boundary. Replaying a completed migration must produce zero new people, goods, money, campaigns or news. On re-enabling civics, reconcile current authority by revision and explicit mapping. An old civic snapshot must never overwrite a later native treaty.

Document downgrade limits. A rollback means restoring the matching **whole stopped-world backup**, configuration and mod set. Never advise replacing one of several interdependent data files in isolation. Unknown future or malformed warfare schemas stay untouched and read-only. Preserve stricter existing startup refusal where required by other stores.

### Settings and controls

Extend `mcakingdoms-warfare-common.toml` and its existing `political_warfare` controls. Keep `enabled`, `militaryActions`, `civilianContracts`, `targetProtection`, `worldContext`, `protectCapitals`, `requireDefenderOnline`, notice, duration, reconciliation and deployment settings meaningful. Retain the existing distinction between temporary provider deployments and standing native companies. Update any misleading comments, probes, presets or tooltips.

Define and publish precedence. Server prohibitions and legal vetoes win, then explicit world choices, then preset defaults, then data tuning. Existing restrictive military choices must survive migration. A disabled civic `startup.enabled` alone never disables native warfare. The old `warfare.armies=false` blocks old resident levies. Flag ambiguous upgrades for operator review and retain peaceful behavior until resolved. Do not infer permission to expand property damage or civilian capture from old default-true values. Record the effective configuration source in server health.

| Preset | Default behavior |
| --- | --- |
| Peaceful | No hostile campaign generation or activation. Keep history, safe return, relief and optional training. |
| Witnessed | Preserve affiliated-player admission for major consequences. Provide this compatibility default to upgraded active worlds unless an existing stricter choice applies. |
| Living world | Recommended fresh-world default. Autonomous NPC wars, protected player interests, optional enlistment, temporary works only, lawful treaties and recovery. |
| Frontier | Explicit opt-in for higher activity, more fronts and broader eligible objectives. PvP, capital transfer, territorial loss while offline and property effects still require their own affirmative rules. |

Expose separately configurable limits and units for AI cadence, initiation, diplomacy, recovery, notice, offline grace, player protection, casualty mode, supply cost, wages, recruitment, professional pool, civilian floor, maximum armies, battle size, admissions, reinforcements, world work, route work, tickets, reports, history and network traffic. Document reload versus restart behavior. Validate contradictory settings. Use safe cleanup when disabling mid-war. Preserve the ability to settle obligations even when new work is off.

**Resolve timing conflicts explicitly.** In the reviewed configuration the default campaign notice is 1,200 ticks and the active duration is 168,000 ticks, equal to seven simulation days. A two-day diplomatic demand can precede that notice. It must not consume the active window. Reject an objective whose minimum route, setup and completion time cannot fit its authorized duration. Translate old deadlines using the old clock at import. Do not silently shorten a legacy agreement or change the expiry of a waiting civic event.

Extend `/kingdoms warfare` without breaking old commands. Provide parity between commands and GUI for ordinary actions. Add operator-only inspection, trace, pause, step in test environments, resume, migration preview, orphan review, ticket audit, stuck-unit return, disputed ownership reconciliation, state validation and report export. Repairs require a preview, expected revision, explicit scope, reason and audit receipt. Never offer an undocumented destructive global reset.

### Initial performance budgets

Measure these proposed targets on specified hardware and report the actual results. Record a matching baseline with warfare disabled. Use `KingdomsTiming` and the existing test and performance tooling where applicable.

| Resource | Initial target | Behavior under pressure |
| --- | --- | --- |
| Remote processing | At most 8 strategic decisions, 16 encounter steps and 4 route searches per server tick globally, with an elapsed-time budget | Persistent fair cursors, bounded event coalescing, no unbounded catch-up loop. Never advance a deadline unfairly past unprocessed work. |
| Live presence | Begin at 48 native personnel per encounter and 96 across the server, reserving capacity for both sides | Queue arrivals visibly. Keep the rest as accounted reserves. Never delete personnel to meet a cap. |
| Chunk work | Zero continuous tickets for remote wars. Prefer already ticking terrain. Any exceptional transition ticket needs a hard count, owner, expiry and release path. | Delay or use a lawful remote resolution. Never generate terrain merely to resolve a campaign. |
| CPU | For 200 established settlements with 20 remote engagements, aim for at most 2 ms p95 additional server tick time, measured over 30 steady minutes after warm-up. Profile live AI separately. | Report p50, p95, p99, peak and missed deadlines. Reduce redundant work and tune caps before accepting a regression. |
| Persistence and network | Coalesce ordinary writes and send per-viewer deltas, initially ≤32 KiB per page and ≤4 routine updates per second per active viewer | Drop superseded view updates, paginate history and prioritize control acknowledgements. Never drop durable outcomes. |

Exercise 10, 50 and 200 settlements, then a larger stress run. Cover long idle periods, rapid travel, multiple live sites, repeated restarts, concurrent map users and a 100-day simulated campaign. Index by party, settlement, cell, next due time and active operation. Prohibit world-wide scans per entity, quadratic global diplomacy polling, unbounded event queues and synchronous pathfinding over unloaded terrain. Background work gets immutable plain data only. Validate generation and revision before applying a result on the server thread.

Bound tombstones, reports and journals with reference-aware compaction. Preserve active cases, outstanding debts, provider reconciliation, death and reward receipts and treaty references. Watch save size, retained heap, allocations, ticket counts, stale leases, time-to-decision, packet bytes and worst stalled queue. All temporary state must return to baseline after close and shutdown.

<a id="delivery"></a>
## 14. Delivery sequence, tests and release gates

### Work in playable increments

Keep a repository checklist tying every requirement to production code, data, tests and runtime evidence. After each milestone, run the relevant regressions, record failures and fix them before expanding the surface. If one companion cannot be tested, continue independent work and document the actual blocker. Do not silently reduce scope.

| Milestone | Implement | Exit demonstration |
| --- | --- | --- |
| 0 · Establish baseline | Inspect current tree, branch instructions, dependencies, API surface, saves, protocols, provider gates, commands and tests. Collect real fixtures. | Reproduce one current army flow and one current campaign restriction. Record baseline build and timing results. |
| 1 · Establish independence | Separate registrations and compile dependencies, add native store, clock, service, authority, basic councils, migration fences and capability diagnostics. | Launch the stripped client and dedicated server without optional mods. Recognize two towns, save, restart and open the War Room. |
| 2 · Prove the whole loop | Implement the smallest real crossing dispute with finite rosters, food, orders, negotiation, a live handoff, offscreen result, treaty and cleanup. | Produce all three Alderford endings in §1. Stop expanding features until restart and identity tests pass, then continue. |
| 3 · Build the military | Add training, companies, native AI, facilities, custody, supply, convoys, morale, service, careers, field orders and accessible UI. | Enlist using K, earn a commission, lead a supplied company, return equipment and inspect its record. |
| 4 · Expand the world | Add the full planner, knowledge, alliances, governance, all aims, routes, water travel, multiple fronts and diplomacy. | Run a multi-town coalition with simultaneous fronts, a refused call for aid, a separate peace and a recovery period. |
| 5 · Complete battles and consequences | Finish layouts, sieges, relief, surrender, prisoners, occupation, civil conflict, rebuilding, family and history. | Win through relief and through terms. Restore a town after occupation. Verify lasting consequences and protections. |
| 6 · Integrate and migrate | Finish optional adapters, old-save imports, provider divergence handling, civic removal and reattachment, API compatibility and operator tooling. | Upgrade representative copies twice. Compare balances and owners. Remove optional civics safely, play a full campaign and reattach without rollback. |
| 7 · Finish and verify | Complete assets, guides, locales, pack examples, presets, accessibility, acceptance harness and profiling. Fix defects. | Supply clean builds, packaged play evidence, test matrix, performance report, known limitations and changelog. |

### Required acceptance suite

Automate the durable facts. Use actual integrated and dedicated clients for rendering, control responsiveness and usability. A mocked adapter does not prove a packaged integration. Give every row a reproducible scenario, expected result and evidence path.

| ID | Test | Pass condition |
| --- | --- | --- |
| A01 | Physically absent civic implementation, no optional mod jars, fresh world | No unresolved symbols, required civic registry payloads or realm file dependency. Complete an NPC war, player service, command and settlement. |
| A02 | Full jar, `startup.enabled=false`, no Recruits or Living Villages | Same core loop. No civic tax, production or planner activity enrolled on warfare's behalf. |
| A03 | No observer, three qualified NPC towns, ticking dedicated server | One dispute is resolved peacefully and another proceeds through mobilization, contested contact, settlement and recovery. Zero persistent remote tickets. |
| A04 | Same culture, separate councils, and separate cultures in one government | Correct parties and lawful internal dispute handling. No automatic cultural hostility. |
| A05 | Seeded crossing scenario with negotiation, no intervention and timely relief | Three reproducible endings with different causes. No result hardcoded to the player's arrival. |
| A06 | Repeated muster, missing food, unpaid wages, last carrier lost, home minimum | No duplicate lease or negative stock. Exact blocker, viable alternative and eventual safe discharge. Include both §6 arithmetic checks. |
| A07 | Live activation, two arriving players, partial loads, exit, save and crash | Pass the §8 roster test. Exactly one execution path, no phantom casualties and no repeated loot. |
| A08 | Vanilla professional company on hills, doors, water and narrow bridges | Native units can navigate, follow, contest, withdraw and re-form. Failures give bounded recovery. No MCA or companion AI required. |
| A09 | Simultaneous opposed orders, revocation, succession, stale quote and reconnect | Only the current lawful command executes. No stale intel, duplicate charge or stranded company. |
| A10 | Neutral players, families, civilian sites, pets, borrowed allies, surrendered units and protected claims | Zero unauthorized hostile consequences, ownership changes or objective credit. Verify delayed interactions after peace. |
| A11 | Protected town offline, spectator nearby, defender disconnect and repeated login | Pressure respects policy. No forced cession or loss, no progress reset exploit, other theaters continue and a bounded fallback ends the dispute. |
| A12 | All three siege layouts, blocked access, destroyed marker, empty center, relief and timeout | No flag-only victory or capture from missing defender data. Reopening a route changes actual supply. Cleanup preserves player edits. |
| A13 | Alliance cycle, rival guarantees, simultaneous claims, charter breach and separate peace | No party on both sides, duplicate mandate or transferred third-party asset. Obligations have named owners. |
| A14 | Exhaustion threshold, edited treaty, lost signatory and insufficient reparations | Reapproval, escrow and bounded fallback work. A relief treaty cannot annex land. |
| A15 | Return, injury, capture, revival, compensation and repeated completion events | Identity and total assets reconcile. Family, service, standing, corpse and award events occur once. |
| A16 | Existing campaigns, pending travel, older aliases, conflicting settlement merge, civic removal and restoration | Idempotent migration, intact original data, correct deadlines and only one active writer. |
| A17 | Write failure, process death before and after each journal boundary, malformed or future schema | Rollback or explicit recovery state. No silent reset, duplicate effect, missing actor or destructive overwrite. |
| A18 | Valid and invalid datapack reload during war, toggles during siege, mixed protocol | Last good definitions retained, current stakes preserved, safe stop and clear connection refusal when needed. |
| A19 | Each supported adapter separately, verified combinations and deliberately unsupported builds | Capabilities match reality. Foreign claims and units remain provider-owned. Missing integrations cannot disable ordinary native wars. |
| A20 | Two opposing clients, allied officer and neutral observer on a dedicated server | Correct access, notices, fog of war and contribution credit for each. No hidden coordinates in packets, history or command suggestions. |
| A21 | Peaceful upgrade, controls-only playthrough, offscreen settings and every locale | Existing opt-outs survive. All normal actions can be completed without chat commands. Readable UI and no missing keys. |
| A22 | Soak, rapid chunk transitions, many settlements, repeated world open/close | Report measured §13 budgets, queue fairness, growth and cleanup. Fix leaks, repeated planning and runaway dominance. |

### Verification methods and final report

- Use plain Java unit and generated-sequence tests for state transitions, diplomacy, deterministic replay, clocks, score, supply, leases, idempotency, authority, selection and conservation. Run many seeds and retain a failing seed as a regression fixture. Include a draw, an inconclusive siege and a lasting peaceful world.
- Add GameTests for real entities, arrival geometry, navigation, objectives, interrupted custody, inventory, protected blocks, restored trades and safe cleanup. Use packaged acceptance phases for startup, absence, provider selection, crash replay, migration, reconnect and world reload. Extend the existing harness with named warfare scenarios and document exact commands once implemented.
- Check the wrapper's actual task names. At the reviewed baseline use Java 17 and the repository wrapper. Run the following from a clean test checkout with matching prerequisites. The standalone path must have its own verified commands without optional compile jars.

```bash
./gradlew tasks --all
./gradlew check build
./gradlew runGameTestServer
python3 tools/test/integration_runtime.py --help
```

- Run the existing applicable `r3`, `military`, `lv`, migration and civic regression scenarios with their documented prerequisites, plus the new standalone and full-build scenarios. Use `--work-dir` with a disposable location for each packaged run. Verify the actual crash-replay phase before using it. Do not waive pinned checks, invent unavailable dependency versions or mark unrun tests as passed.
- Run the existing API, translation, guide, integration, persistence and upgrade checks. Verify production jars contain the expected resources, correct metadata and no bundled companion binaries. Test both variants in separate clean installations. Record clients, dedicated server, matching mod list, Java, Forge, seed and exact commands.
- Update README, MODMAP, changelog, in-game help, guides, configuration and presets, command reference, compatibility matrix, pack-author docs, API examples and a stopped-world upgrade/removal guide. Replace the old blanket “Recruits required” or “nearby player required” language only where the implementation warrants it. Explain differences between native and legacy actions.
- Return a concise implementation summary with changed packages, dependency and migration decisions, runnable jar names, paths and SHA-256 values, a five-minute playtest, evidence for A01–A22, benchmark conditions and results, unresolved defects and exact reproduction steps. Separate verified results, blocked cases and remaining work. Do not report the update complete while a required gameplay path is only stubbed, bypassed or unverified.

**Final acceptance.** Take a clean standalone build into a normal generated world. Without admin setup, demonstrate two politically distinct towns, a dispute, a playable choice, a delegated company, an uninterrupted distant campaign, a live relief action, a lawful peace and consequences still visible after restart. Repeat with optional civic integration enabled. Both runs must tell a coherent story and balance every person, item and commitment.

