# Living Realms

Added in **0.4.0** (available in `mcakingdoms-0.6.1.jar` on both Forge `1.20.1` and NeoForge `1.21.1`), **Living Realms** turns every recognized settlement into a living polity with autonomous NPC rulers, court officials, mediated storehouses, physical production chains, market stalls, trade caravans, published taxes, law enforcement, vassalage, armies, and covert operations.

> [!NOTE]
> **Optional Module (Decoupled in `0.5.x`+):** On both Forge `1.20.1` and NeoForge `1.21.1`, you can switch off Living Realms in `config/mcakingdoms-realms-common.toml` (`[startup].enabled = false`) or run `mcakingdoms-0.6.1-standalone.jar` without affecting [Standalone Native Warfare](NATIVE_WARFARE.md) or losing placed `CustodyCompatBlocks` (`storehouse`, `strongbox`, `market_stall`, `detention_cell`). Reattaching Living Realms later reconciles cleanly through `RealmsWarfareBridge`.

Everything in Living Realms runs on a dedicated simulation clock (`1` simulation day = `24,000` server ticks, unaffected by sleeping or `/time set`, and paused whenever the server stops) stored atomically in `world/data/mcakingdoms_realms.dat`.

## Realms, Rulers, and Courts

- **Automatic Enrollment:** Recognized settlements are enrolled automatically in batches (`startup.enrollmentBatch = 4`).
  - Settlements in a kingdom that already has a 0.3.x government join that kingdom's realm (`LEGACY_KINGDOM`), keeping that government in charge.
  - Settlements named in a datapack `realm_seeds` file join their seeded realm (`SEEDED`).
  - All other settlements become independent `NATIVE` realms (`startup.politicalStart = INDEPENDENT`), so two towns of the same culture can be separate polities with distinct rulers, taxes, and treaties. (Set `politicalStart = LEGACY_KINGDOMS` before first start to group settlements by culture instead.)
- **Succession & Courts:** A native realm's ruler is an adult resident chosen via MCA family records (adult child in realm → spouse → senior official → longest-known adult). Captured rulers retain the crown while an heir acts as regent. All **11 ordinary `Polity.Role` positions**—`steward`, `treasurer`, `clerk`, `collector`, `marshal`, `quartermaster`, `magistrate`, `master_builder`, `envoy`, `spymaster`, and `warden`—are directly appointable, atomically replaceable, dismissible, and resignable with monotonic seat-generation guards (`seatGenerations`), preserved same-day per-seat spend, pending-offer protection in `maintainCourt`, and 3-day post-dismissal hiring holds (clearable early via `realm.release_staffing_hold` / **Let the ruler choose**). On `LEGACY_KINGDOM` realms, the underlying charter stays the sole appointing authority.
- **Autonomous NPC Rulers (`rulers.planner = true`):** Each NPC ruler thinks once every `6,000` ticks using persistent traits and cooldowns—answering vassal protection duties, importing or commissioning food during shortages, making concessions to brewing uprisings, constructing wells/housing/granaries/repairs, adjusting tax presets, ransoming captives, bringing weary armies home, negotiating vassal charters, declaring wars only when ambitious/martial/fed/unwearied, sending founding expeditions, and holding festivals. Every decision is published in **Realm news** with its reason.
- **Petitions & Favors:** Ask a realm for aid, office, or relief via Kingdom Hub (`K`) or **MCA: Conversations** (`1.8.4+` legacy `realm_court`, or full conversational parity in `2.1.0+`). Completing realm jobs earns **favors** (redeemable once) and builds credibility—2 completed jobs qualify a resident for appointment to a vacant office (petitions never silently evict a seated official). On player-led realms, human rulers review and decide queued petitions directly (`realm.decide_petition`) and petitioners can withdraw open requests (`realm.withdraw_petition`).

## Mediated Custody, Economy, and Currency

Living Realms stores items and money in **mediated custody**, backed by atomic saves and save-confirmed player inventory transfers:
- **Storehouse (`mcakingdoms:storehouse`):** Public realm stock designated by officials as *General*, *Granary*, *Armoury*, *Materials*, or *Relief*. Anyone can right-click while holding an item to donate/stock; officials withdraw through Kingdom Hub.
- **Strongbox (`mcakingdoms:strongbox`):** Your personal realm purse. Right-click holding money to deposit; enable **Set up tax autopay** in Kingdom Hub to pay taxes automatically (even offline).
- **Market Stall (`mcakingdoms:market_stall`):** Your personal shop. Stock goods by right-clicking, set prices via **Set a stall price**, and let any player buy via **Buy from a market stall** while standing nearby. Inside a realm, stall proceeds are taxed as business receipts; visitors pay no tolls.
- **Safe Block Breaking:** Breaking a Storehouse, Strongbox, or Market Stall **never drops or duplicates** its stock—contents remain safely in custody (moving to the settlement's general store when they fit).

![Kingdom Market Stall screen buying and selling realm commodities and charters](/screenshots/docs/mca-kingdoms/market-stall-trade-screen.webp "Trade realm supplies and luxury goods directly with staffed settlement Market Stalls.")

### Currency Priority (`economy.currencyProvider = AUTO`)

A realm locks in its currency descriptor when founded and never re-values old treasuries:
1. **Custom Trade Currency (`0.8.1+`)** — Uses CTC's active `CurrencyDescriptors` ladder.
2. **Numismatic Overhaul (`numismaticoverhaul`: Forge `2.0.2`, NeoForge `2.0.0`/`2.0.1` & `4.0.0`)** — Uses Gold (`10000`), Silver (`100`), and Bronze (`1`) coins **plus** your per-player Numismatic purse with automatic bronze/silver/gold scaling (money bag items remain excluded).
3. **`CONFIGURED`** — Custom `item_id=value` list in `mcakingdoms-realms-common.toml`.
4. **Emeralds (Default fallback)** — Emerald (`1`) and Emerald Block (`9`).

- **Purse vs. physical coin deposits:** Use **Deposit from Numismatic purse** in Kingdom Hub (`K`) to move money directly from your personal Numismatic purse (works with an empty carried inventory) into your strongbox, market stall, or the settlement treasury you are standing in. Right-clicking a store block while holding coins deposits physical inventory coins directly. Taxes, bail, market purchases, and seizures spend carried physical coins first and draw any remaining shortfall from your purse.
- **Remainders & saved currency:** Silver-standard realms (`silver_coin = 1, gold_coin = 100`) deduct `100` raw bronze per minor silver unit and leave any bronze remainder below `1` whole unit untouched in your purse. Existing realms keep their saved currency permanently when `economy.currencyProvider` is changed.

Payments make exact change—if neither party can produce exact change, the transaction is refused rather than rounded. New realms in brand-new worlds receive a one-time `newWorldTreasurySeed` (`16` units); upgraded worlds start at zero. Treasuries are scoped per host settlement (`treasuryHostSettlement` via `TreasuryResolver`); ambiguous or split-town upgrades quarantine with diagnostics rather than sharing or merging balances silently, and operators inspect/resolve them via Kingdom Hub tasks `realm.diagnostics` / `realm.resolve_treasury` and `/kingdoms realm status` (always back up the full stopped world before migrating, and restore the complete matching backup if rolling back).

### Production Chains, Caravans, and Realm Jobs

- **Production Chains (`production.enabled = true`):** Free adult residents (or lent **Villager Workers 2.1.x**) run datapack chains at surveyed loaded-chunk sites (`FARM`, `GROVE`, `QUARRY`, `MINE`, `FISHERY`, `PASTURE`, `WELL` within `48` blocks). Chains consume real inputs and fuel, wear tools, return remainders (e.g., empty buckets), and store outputs minus the `productionLevyBp` (`10%`) tax—while protecting seed stock. Farms and groves regrow over time.
- **Caravans:** Inter-realm trade contracts reserve seller goods and buyer coins up front, then dispatch a caravan traveling at ~2 blocks/sec along routes. Damaged crossings stall caravans until repaired.
- **Realm Jobs:** Open jobs reserve their reward in the treasury *before* being listed, so rewards are guaranteed. With **MCA Quests `1.9.1+`** (`law.questContracts = true`), item-delivery realm jobs appear directly in your Quest Journal!

## People, Needs, Construction, and Founding Expeditions

- **Needs & Zero Deprivation Deaths:** When Townstead is absent (`population.needs = true`), residents consume ~6 nutrition/adult and ~3/child daily from the granary/general store plus water from wells/buckets. Shortages lower productivity and create grievances (and may lead adults to emigrate to better-supplied realms), **but `deprivationProtection = true` cancels all starvation/thirst deaths** for managed residents, soldiers, and captives.
- **Immigration & Travel Custody:** Up to `2` (`immigrantsPerTenDays`) newcomers arrive per 10 days only when beds, 4 days of food, low grievances, and ≥3 residents are present. Emigrants, expedition founders, and marching armies travel in entity custody—never duplicated, never lost across restarts.
- **Construction & Facilities:** Realms survey safe plots and reserve exact materials to build staged structures (`cottage` + 6 cultural variants, `well`, `granary`, `armoury`, `lockup`, `barracks`, `watchtower`, `council_house`, `stone_crossing`, `road_segment`). Losing 1/3 of a facility's functional blocks marks it damaged until repaired.
- **Founding Expeditions:** Crowded, well-fed realms can dispatch 2–3 adults and a supply caravan 220–320 blocks away to establish a new camp that joins the realm once settlement discovery recognizes it.

## Taxation, Law Enforcement, and Detention

- **Ordinances:** Rulers choose among presets (`relief`, `balanced`, `civic_works`, `mobilization`) or custom terms (`residenceDue`, `businessLicense`, `productionLevyBp`, `tradeTaxBp`, `businessTaxBp`). Changes take effect the next day and never retroactively reprice issued bills.
- **Taxpayers & Billing Cycle:** Registering a civic residence (or placing a Market Stall) in an enrolled realm registers you on the tax roll. Pre-0.4.0 residents receive a login notice and `24` simulation days of `migrationGraceDays`. Each period (`personalPeriodDays = 24` days) issues dues at the start, falls due at the end, gives `graceIntervals` (`2` periods) of grace, and then adds non-compounding fines (`5%` per interval, capped at `25%`). Taxes advance on the simulation clock whether you are online or offline.
- **Payment Options & Holds:** Pay from carried coins (**Pay taxes**), pay early/partially, enable Strongbox **Autopay**, request installments (**Ask for installments**, 2–12 parts, pausing enforcement), appeal to the magistrate (**Appeal a tax bill**), or take **Work in lieu of tax** jobs via **Realm jobs** / **Accept a realm job**. Settlements without a valid active treasury pause billing and enforcement cleanly under a **payment hold** (`FiscalHoldService`) with zero hidden fines or catch-up escalation, and unpaid bills from a closed former home remain payable while traveling (`FiscalEvidence` + save-confirmed receipts).
- **Law Enforcement Escalation:** At most one stage per missed interval (waiting if no collector/magistrate/steward/ruler is free):
  1. **Delinquent** → 2. **Collection authorized** → 3. **Seizure warrant** (takes money first, then goods from your registered stores at 80% frozen valuation) → 4. **Arrest warrant** → 5. **Local Outlaw**.
- **Arrest & Detention:** Nobody is ever teleported on login or jailed in absentia. When a guard (MCA/vanilla guard, village iron golem, realm soldier, or **MCA: Crime `0.8.2+`** guard) encounters a wanted player within `16` blocks, they demand surrender. Surrendering (**Surrender to a warrant** or `/kingdoms realm surrender`) places you in a registered **Detention Cell Marker** (`detentionMaxDays = 3`). Forceful attack happens only if you ignore the demand for a minute and `law.forcefulArrest = true` (off by default). Paying, winning an appeal, or finishing detention clears all warrants and outlawry.

## Vassal Charters and Tribute

- Realms can propose (or impose via a won admitted battle) **Vassal Charters**, forming acyclic chains up to `diplomacy.vassalDepth` (`3`) tiers deep.
- **Tribute:** Calculated from the vassal's collected taxes and fines only (never gifts, refunds, or sub-vassal tribute) and shipped as real coins by caravan. Food shortages automatically waive tribute.
- **Protection Duty:** If a vassal suffers an admitted attack, the overlord must send an army or relief caravan within the agreed response days—otherwise a formal **breach** is recorded, allowing the vassal to claim independence peacefully.

## Realm Armies, Uprisings, and the Event Gate

- **The Event Gate (`events.admissionRadius = 192`):** Battles, sieges, raids, uprisings, imposed charters, and hostile covert operations **only start when an alive, non-spectating player affiliated with either side** (by residence, office, service, or alliance) is within `192` blocks in the same dimension. Once admitted, a bounded chunk ticket (`ticketMinutes = 12`) runs the event cleanly to a committed outcome even if the player leaves. Waiting events lapse after 14 days.
- **Armies (`warfare.armies = true`):** Mustering drafts adult residents while preserving at least `civilianFloorPercent` (`60%`) in civilian work, equips them from the armoury (`maxSoldiers = 12`), and marches them to stage outside the target. Attackers fight armed defenders—never civilians—for up to `10` minutes (`battleMinutes`), deciding occupation, imposed charter, or a caravan-hauled raid. Both `warfare.civilianCapture` and `warfare.propertyDamage` default to `false` (affirmative opt-in aligned with Native Warfare policy).
- **Uprisings:** High sustained grievance and low legitimacy can spark an uprising behind a leader. Rulers can dissolve one through concessions; otherwise an admitted uprising either wins independence for the settlement or jails the rebel leader.

## Covert Operations

With realm authority (intelligence office, residence in a realm with a spymaster, or an active rescue contract), players can conduct covert missions through Kingdom Hub (`K`) or—when paired with **MCA: Conversations `2.1.0+`**—directly inside the discretion-gated **Espionage** conversation category (active missions, intel reports, frontier scouts, and counter-intelligence alerts; **Spymaster** identities and espionage topics are never publicly announced or shown to unauthorized viewers):
1. Run **Scout this settlement** on site to record intelligence (court, approximate guards, armoury, captives, nearby caravans). Only known targets can be chosen; children and ordinary civilians are **never** valid targets, nor are your own liege or vassals.
2. Open **Plan a covert operation** for one of 5 mission types (`rescue`, `sabotage`, `cargo_theft`, `kidnapping`, `assassination`), bring the required gear (e.g., Flint and Steel for armoury sabotage, Lead for kidnapping), and trigger **Act on my operation** within reach once admitted by the Event Gate.
3. Extract outside the target realm's territory to conclude the mission. Witnesses with line of sight may identify *you*, but never reveal your sponsoring realm.
