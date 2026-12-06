# Guilds, Warfare, and World Events

Beyond basic settlement identity and governance, MCA: Kingdoms connects **voluntary guilds**, **military territory & mobilization**, **world exploration**, and **opt-in evolving world scenarios**. Each layer respects server switches and installed companion mods.

## Guilds and the Lamplighters

Guilds are voluntary civic organizations—completely separate from your cultural kingdom, civic residence, political office, or military allegiance. Leaving a guild ends active membership without erasing your earned standing or deed history.

### The Lamplighters (`mcakingdoms:lamplighters`)

The built-in peaceful guild dedicated to civic routes and public lights.

**Ranks:**
- **Volunteer** (`0+` standing) — Grants `mcakingdoms:route_introductions`.
- **Lamplighter** (`60+` standing) — Grants `mcakingdoms:route_introductions` and `mcakingdoms:commission_access`.
- **Route warden** (`100+` standing) — Senior rank.

**Two Routes to Services:**
You can qualify as a **Member** (use **Join a guild** in Kingdom Tasks) or stay **Independent** (higher thresholds, no membership needed):

| Service | Member Route | Independent Route |
| --- | --- | --- |
| **Introductions to another branch** (`route_introductions`) | `20` standing, `1` verified deed, Volunteer rank | `40` standing, `2` verified deeds |
| **Paid guild jobs / commissions** (`commission_access`) | `60` standing, `3` verified deeds, Lamplighter rank | `100` standing, `5` verified deeds |

### Verified Deeds and Quest Credit

When **MCA Quests** is installed, completing eligible pack quests awards guild credit **once per unique quest** (repeating repeatable quests still pays native quest rewards without farming guild standing):
- **10 credit each (5 civic Lamplighter quests):** `fire_in_poor_hands`, `mesh_for_the_glass`, `sootward_plaster`, `twist_the_first_cord`, `weather_eye`.
- **20 credit each (3 civic Lamplighter quests):** `charters_night`, `reinforce_the_ladder`, `warmth_at_the_gate`.
- **20 credit each (4 arcana/expedition quests):** `wood_and_stone_that_live`, `source_for_the_seed_vault`, `rations_for_the_upper_stair`, `teeth_in_the_lamplight`.

### Chapter Services and Paid Workshop Jobs

Stand within `contactRange` (`8` blocks, clear line of sight) of an appointed adult chapter contact at a valid `workshop` building (verified by Townstead or MCA Reborn):
- **Introductions:** Privately reveals coordinates of one neighboring chapter within `introductionRadius` (`4,096` blocks; `24,000`-tick cooldown per player and guild). Does not reveal the whole map.
- **Hospitality Introductions:** Available when two kingdoms share an active **Hospitality Accord** (`HOSPITALITY` clause) and no local **MCA: Crime** restriction blocks you—grants a chapter introduction without needing guild membership or standing.
- **Curated Commissions:** Opens eligible native MCA Quests commissions from that chapter.
- **Paid Workshop Jobs:** Available at a politically recognized `workshop` institution chartered to a chapter, requiring **MCA Quests** with its institutional completion contract and **MCA: Crime** legality approval. Acceptance freezes terms and pays the quest reward (e.g., 4 lanterns → 6 emeralds) plus a durable **`workshop_service` honor**.

### Personal Qualifications & Dynamic Guild Lifecycle

- **Personal Qualifications:** Guilds and authored content can check private progression predicates via **Check qualification** (or `/kingdoms guild qualify`) for `skill_level` (Runic Skills), `deity` (Runic Gods), `race` (Runic Races), `lore_collected` (RPG Lore), or Townstead careers—read-only, never modifying your stats.
- **Guild Lifecycle:** Authorized kingdoms (`RECOGNIZE`) can found dynamic organizations from templates, propose and finalize guild merges (members can opt out, blocking commissions can be novated), or dissolve an organization into a historical tombstone.

## Warfare, Mobilization, Contracts, and World Context

Warfare settings live in `mcakingdoms-warfare-common.toml` (all switches default `true`, while military actions require **Recruits 1.15.2**).

### Military Control & Campaigns

- **Mapping & Binding:** Operators map a Recruits faction to a kingdom (`/kingdoms warfare map_here`) and bind a Recruits claim to a recognized settlement (`/kingdoms warfare bind_here`).
- **Campaigns:** Players who are both the native Recruits faction leader and hold `PROPOSE`/`RATIFY` political authority can declare campaigns (`defend`, `relief_access`, `withdrawal`, `autonomy`, `transfer`).
  - Notice period: `campaignNoticeTicks` (`1,200` ticks = 1 minute).
  - Active window: `campaignDurationTicks` (`168,000` ticks = 2 hours 20 minutes).
  - By default, kingdom capitals are protected (`protectCapitals = true`) and sieges on bound settlements require the defending native leader online (`requireDefenderOnline = true`).
- **Sovereignty Accords:** Negotiate and dual-sign `recognized`, `autonomous`, or `independent` accords between settlements and native factions, establishing neutral safe conduct while preserving civic identity.

### Temporary Mobilization & Civilian Recovery Contracts

- **Mobilization (`mobilization`):** Commanders can temporarily muster up to `16` (`unitsPerCommander`) of their own loaded Recruits within 32 blocks for `6,000` ticks (`mobilizationTicks`, 5 minutes) under **`defense`**, **`escort`**, or **`scout`** doctrine. Original native orders are saved and automatically restored on expiry or dismissal.
- **Civilian Recovery Contracts:** Offered by nearby settlement contacts (`civilianContracts = true`) through MCA Quests across 6 kinds: `relief`, `reconnaissance`, `mediation`, `autonomy`, `defense`, and `escort`.

### World Sites, Routes, and Encounters

When `worldContext = true`, datapack selectors (`warfare/world/`) track discovered sites across 6 roles (`settlement`, `hostile_outpost`, `hostile_stronghold`, `archaeological_site`, `abandoned_institution`, `ruin`):
- **Institution Routes:** Operators can author checkpoint routes between operational institutions; players start routes (`Route start`) and travel checkpoints under live access checks.
- **Neutral Resource Sites:** Operators can link a non-settlement site to a return site for evaluated commodity access.
- **Encounters:** Tracks bounded, verified encounter participation receipts without duplicating loot or annexing land.

## Evolving World *(Opt-in per World)*

World evolution starts **paused on every world** until an operator explicitly opts the world in via **Configure world evolution** (or `/kingdoms evolution configure <enabled> <drama>`). Two separate switches exist: ordinary opportunities and authored drama.

### Opportunities & Digests

- With the world opted in and `autoEligibleRegions = true`, every settlement of a governed kingdom is eligible while an online player visits it (operators can pause individual settlements).
- Opportunities spawn around real triggers (`INSTITUTION`, `INTERREGNUM`, `OCCUPATION`, `DEMAND`, `FAMILY`, `GRIEVANCE`) with authored outcomes (`AID`, `MEDIATE`, `INTRODUCE`, `NEGOTIATE`, `SUCCEED`, `DECLINE`).
- Subscribe to periodic opportunity summaries with **Evolution digest** (`digestInterval` = `24,000` ticks).
- Contribute via **Contribute to opportunity** (aid/mediation/negotiation contributions use scoped MCA Quests contracts), then resolve once contributions are met.

### Voluntary Protection Pacts

Two kingdoms (up to hierarchy depth 4) can sign a **Protection Pact** specifying allowed duties (`civic_aid`, `defense_assistance`, `mediation`), duration, and exit notice period:
- The subordinate requests an enumerated duty → volunteers accept a scoped MCA Quests contract and fulfill the obligation → or the protector records a formal refusal. Either party can initiate a notice-bound exit without losing troops or offices.

### MCA Family Introductions & Bilateral Recruit Transfers

- **Family Introductions (`evolution.family`):** If two players share a reciprocal, living MCA marriage and hold verified civic residences in different governed kingdoms, either spouse can start a private `family_introduction` scenario—culminating in a formal diplomatic introduction petition.
- **Bilateral Recruit Transfers (`transfer`):** Requires **world drama enabled** + **Recruits 1.15.2**. Lets one player propose transferring a specific recruit (and optional equipment) to another online player's group (`family=true` enforces reciprocal MCA marriage). Includes online consent, a `1,200`-tick notice period, `72,000`-tick deadline, and save-verified restoration or operator divergence reconciliation.

### Authored World Drama

When the second world opt-in (**drama**) is enabled, players can propose structured multi-party scenarios using the 4 built-in templates:
- `mcakingdoms:border_campaign` (`CAMPAIGN`)
- `mcakingdoms:occupied_rebellion` (`REBELLION`, requires active occupation grievance)
- `mcakingdoms:frontier_invasion` (`INVASION`)
- `mcakingdoms:concord_schism` (`SCHISM` — founds a new dynamic guild branch without forcing members to move or stripping standing)

All participants must explicitly consent before execution, and every drama supports a nonviolent `exit` path that leaves settlements, residents, and property intact.
