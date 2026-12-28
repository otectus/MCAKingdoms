# Governance and Heraldry

Governance, dynasty, physical heraldry, and settlement development are optional civic layers built on top of settlement identity. A cultural kingdom can exist without a government—players and settlements only have political offices, treaties, court ranks, and charters once a government is founded.

> [!NOTE]
> If **MCA Capitals** is installed alongside MCA: Kingdoms, settlements whose exact MCA village holds a verified governing Capitals capital have their crown governed by Capitals (`capitals.interop = PER_KINGDOM` by default). Civic offices, guild chapters, institutions, settlement development, and Living Realms building authority (`realm.build`) follow the verified Capitals sovereign locally without spilling over to unrelated independent towns sharing that cultural kingdom. When Capitals cannot be read cleanly (`FAILED`/`TRUNCATED`) or two capitals conflict (`QUARANTINED`), crown actions fail closed until resolved via `/kingdoms capitals report`. For creative worldbuilding or private multiplayer setup, operators have audited `/kingdoms admin` commands (see [Commands](COMMANDS.md#administrative-governance--overrides-kingdoms-admin-operators--console)).

## Founding a Government and Capital Seat

1. Open **Establish a government** in Kingdom Hub (`K`) or run `/kingdoms politics bootstrap`.
   - **Operators** (permission level 2) can establish any kingdom's government by picking the kingdom, a recognized capital settlement, a constitution charter, and an eligible first leader.
   - **Resident founding** (`politics.openFounding = true`, default): Any player whose **registered civic residence** belongs to an ungoverned kingdom can found its first government, with their residence as the capital and themselves as leader. Run **Check whether you can found a government** to verify eligibility.
2. Each of the six cultural kingdoms has a default charter (`serenum_charter`, `lunari_charter`, `madera_charter`, `anemosia_charter`, `yew_charter`, `shimaguni_charter`), allowing up to **2 offices per person**.
3. Use **Move the capital** (requires `SEAT` authority) to relocate the capital to another eligible settlement in the same kingdom.

## Offices, Mandates, and Permissions

A kingdom's council consists of appointed offices and delegated player mandates. Appointing an MCA villager or vanilla adult villager adds a civic office **without** changing their personal name, skin, profession, schedule, family, or AI. (An NPC must be loaded, adult, and hold confirmed civic residence in the kingdom.)

![Kingdom Governance screen tuning tax rates, civic edicts, and noble court appointments](/screenshots/docs/mca-kingdoms/kingdom-governance-taxes-edicts.webp "Configure realm taxes, regional edicts, and title appointments from Governance.")

### Built-in Offices

| Office | ID | Default Permissions | Scope |
| --- | --- | --- | --- |
| **Leader** | `mcakingdoms:leader` | `APPOINT`, `SEAT`, `PROPOSE`, `RATIFY`, `REVIEW`, `HONOR`, `RECOGNIZE`, `DELEGATE` | Kingdom-wide |
| **Chancellor** | `mcakingdoms:chancellor` | `REVIEW` | Kingdom-wide |
| **Envoy** | `mcakingdoms:envoy` | `PROPOSE` | Kingdom-wide |
| **Local Steward** | `mcakingdoms:local_steward` | `RECOGNIZE` | Can be scoped to one settlement |
| **Herald** | `mcakingdoms:herald` | *(Ceremonial / notice role)* | Kingdom-wide |
| **Keeper of Records** | `mcakingdoms:keeper_of_records` | *(Archival role)* | Kingdom-wide |
| **Registrar** *(0.6.0)* | `mcakingdoms:registrar` | *(Clerical duty: `REGISTRAR_GUIDE`)* | Strictly settlement-scoped |
| **Reeve of Works** *(0.6.0)* | `mcakingdoms:works_reeve` | *(Clerical duty: `WORKS_PRIORITY`)* | Strictly settlement-scoped |
| **Speaker for the Commons** *(0.6.0)* | `mcakingdoms:commons_speaker` | *(Clerical duty: `COMMONS_SPONSOR`)* | Strictly settlement-scoped |

All six bundled charters include **Registrar**, **Reeve of Works**, and **Speaker for the Commons** on newly founded governments. Existing `0.5.4` governments keep their frozen charter until an authorized native leader explicitly adopts them via **Adopt local offices** (`politics.amend_offices`).

### Staffing Consent, Atomic Handovers, and Conversational Governance *(0.6.0)*

- **Universal Player Consent (`OfficeOffer`):** Appointing or replacing another player creates a private durable office offer (`politics.offerExpiryTicks`, default `72,000` ticks / 3 Minecraft days) rather than silently assigning them. The invitee can accept or decline online or offline through any adult resident witness or the **Journal** (`politics.answer_offer`, or `realm.accept_office` / `realm.decline_office` for court seats), and the issuer can cancel open invitations (`politics.withdraw_offer`). Legacy synchronous `Action.APPOINT` targeting another player returns `offer_required`.
- **Atomic Replacement, Transfer & Resignation:** Replacing an incumbent (`politics.replace_office`), transferring an official to another open seat (`politics.transfer_office`), or stepping down from a non-crown seat (`politics.resign_office`) commits in a single server transaction with monotonic ABA seat-generation guards (`seatGenerations`), preserving unrelated posts, mandates, trades, and daily budgets with no intermediate vacancy.
- **Public Concerns, Petition Desk, Diplomatic Drafts & Limited Assignments:** Grounded `PublicConcern` items (`RAISED → SPONSORED → REFERRED → RESOLVED/DISMISSED/SUPERSEDED`, one active priority per settlement) track verified shortages, unrest, or stalled public works (`politics.public_concerns`), while the unified **Petition Desk** (`politics.petition_desk`) consolidates open political, Living Realms, and town petitions in one read-only docket. Officials can prepare private nonbinding diplomatic drafts (`politics.agreement_draft`) and issue expiring local errands (`politics.limited_assignment`, `politics.offerExpiryTicks`), and Reeves/Heralds automatically refresh clerical notices when `conversation.npcClericalDuties = true`.
- **Optional Villager Political Feelings (`0.7.0`, `[immersion]`):** When `immersion.villagerFeelings = true` (`feelingsStrength = 1.0`), villagers weigh MCA personality temperaments (`10` bundled `mcakingdoms/temperaments/*.json` files) and hearts for a bounded `±20` modifier on petitions, NPC elections, court offers, and dialogue tone—strictly read-only unless `immersion.mcaHeartsFromGovernance = true` (opt-in, capped at `+3` hearts/day, never removing hearts) and never affecting permissions, taxes, punishments, or inheritance.
- **Civilian NPC Agreement Evaluation (Opt-in):** Enabled on newly founded bundled charters (opt-in on upgraded worlds via `politics.amend_offices`) and gated server-wide by `conversation.civilianNpcResponses`, allowing an active verified NPC ratifier to evaluate incoming diplomatic recognition and eligible nonmilitary accords once per revision without ever signing for a human ratifier or touching war or vassalage.
- **Face-to-Face Dialogue Parity:** With **MCA: Conversations `2.1.0+`**, every non-operator governance, staffing, diplomacy, heraldry, and development workflow is directly playable in villager conversation with zero mandatory GUI handoffs. See [Conversational Governance & Staffing](CONVERSATIONAL_GOVERNANCE.md).

### The 8 Political Permissions

- **`APPOINT`** — Appoint or remove officials in offices.
- **`SEAT`** — Move the kingdom's capital seat.
- **`PROPOSE`** — Propose inter-kingdom agreements.
- **`RATIFY`** — Sign, decline, or terminate inter-kingdom agreements. (Operator status alone does **not** grant `RATIFY`!)
- **`REVIEW`** — Review, approve, or reject petitions.
- **`HONOR`** — Grant discretionary honors, bestow court titles, and seal proclamation charters.
- **`RECOGNIZE`** — Recognize, suspend, or revalidate civic institutions and charter guild chapters.
- **`DELEGATE`** — Grant or revoke revocable mandates for players (`Delegate` / `Revoke`; mandates cannot be re-delegated and do not survive a leadership vacancy).

## Petitions, Institutions, Honors, and Agreements

- **Petitions** (`institution_petition`, `honor_petition`, `introduction_petition`): Private to the petitioner and authorized `REVIEW` holders (maximum 3 concurrent petitions per player/kingdom by default). Requesters and nominees **cannot approve their own petition**, and approving an institution re-checks the actual building.
- **Institutions:** Official recognition of a real building mapped via datapack `building_families` (e.g., `mcakingdoms:guild` → `workshop` and bundled craft workshops in `mcakingdoms_townstead/institutions/guild.json`, `hospitality` → `inn`, `learning` → `library` and scholarly buildings in `learning.json`, `patronage` → `kitchen`). Stand inside or look at the building before running **Recognize a civic building**. If the building becomes incomplete later, status becomes `BUILDING_INCOMPLETE` until repaired and revalidated.
- **Honors:** Discretionary honors (`HONOR` permission) or receipt-backed honors (`workshop_service` from paid workshop jobs, plus cultural petition honors `open_bell`, `winter_record`, `living_craft`, `open_road`, `greenwood`, `tide_archive`). Honors never fabricate standing or military command.
- **Agreements:** Start with **Diplomatic Recognition** (`mcakingdoms:diplomatic_recognition`). Once active, kingdoms can propose **Hospitality Accord** (`HOSPITALITY` clause—opens guild hospitality introductions and waives Waystones' contested-settlement travel rule), **Scholarly Exchange**, **Craft & Market Charter**, and **Civic Aid Compact**. Proposals freeze their terms and require `RATIFY` signatures from **both** governments.
- **Political History:** Browse committed events on the **History** tab of the Kingdom page. Unratified agreements, private petitions, and election ballots stay filtered from unauthorized viewers.

## Dynasty, Succession Laws, Court Ranks, and Legitimacy

Newly founded governments start under the succession law configured in `dynasty.defaultLaw` (**`mcakingdoms:designated_then_lineage`** by default; existing pre-`0.6.3` saved governments keep their saved law—such as `mcakingdoms:manual_only`—until changed). Leaders or operators can adopt another law anytime (when no succession is actively running) via **Adopt a law of succession**.

### Built-in Succession Laws

| Law | ID | Behavior |
| --- | --- | --- |
| **Designated heir, then lineage** *(New-government default)* | `mcakingdoms:designated_then_lineage` | Named successor first, then MCA family tree (children → grandchildren → siblings, deterministic order, no gender bias) |
| **Manual only** *(Fallback / legacy default)* | `mcakingdoms:manual_only` | No automatic family succession; vacancies wait for named successor, election, interregnum recovery, or operator |
| **Equal primogeniture** | `mcakingdoms:equal_primogeniture` | Reads MCA family tree directly (children → grandchildren → siblings) |
| **Elective monarchy** | `mcakingdoms:elective_monarchy` | Every leadership vacancy is resolved by the government's election rules |
| **Council confirmation** | `mcakingdoms:council_confirmation` | Lineage candidate must also be confirmed by a majority of the council |

- **Player vs. NPC Heirs:** Adult MCA villager heirs seated in the kingdom take the crown after a short wait; player heirs receive an offer to accept or decline (`acceptanceTicks` = `72,000` ticks / 3 Minecraft days). Minor heirs wait under a **regency** until verified adulthood.
- **Survival Interregnum Recovery & Registered Electorate (`0.7.0`, `InterregnumService`, `ElectorateService`):** When a native-crown throne falls vacant with no active dynasty heir after mourning and `politics.interregnumGraceTicks` (`72,000` ticks / 3 days), `politics.interregnumRecovery = COUNCIL_THEN_ELECTION` (default; set `OPERATOR_ONLY` to disable automatic recovery) runs a 3-day council vote → 3-day resident election → 10-day acting regent (`REVIEW`, `RECOGNIZE`, and `HONOR` daily administration only) → fresh election so survival worlds never get permanently stuck without an operator. Resident elections count either `REGISTERED` residents active within `politics.electorateActivityDays` (`14` real days default) or `ONLINE` residents (`politics.electorateScope`).
- **Elections & Constitutional Regencies:** Leaders can adopt a transition rule enabling elections (`election_open`, `election_vote`, `election_close`) and temporary regency (`appoint_regent`, `end_regency`). Elected rulers are never displaced by lineage.
- **Political House & Claims:** Record a Political House label and motto (does not edit NPC surnames or MCA genealogy). Heirs can renounce a claim, or players can file claims (contesting succession, seeking house recognition, or reclaiming a renounced place) decided by officials (`claimCooldownTicks` = `24,000`).
- **Legitimacy & Mourning:** Legitimacy explains a ruler's standing (law, election, council confirmation, lineage, appointment, foreign recognition, seated council, minus open contests); it changes no authority. On a ruler's confirmed death, the kingdom mourns for `24,000` ticks (`mourningTicks`), darkening its banners and recording a memorial.

### Ceremonial Court Ranks

Granted by officials with `HONOR` authority (**Grant a court title**). Ranks are purely ceremonial (granting no permissions, Recruits command, or MCA: Crime immunity). Players accept an offered rank and may resign it with honor.

| Kingdom | Tier 1 *(Landed)* | Tier 2 *(Landed)* | Tier 3 *(Companion)* | Tier 4 *(Court)* |
| --- | --- | --- | --- | --- |
| **Generic / Default** | High Noble *(Your Grace)* | Noble *(Your Honour)* | Companion of the Court | Courtier |
| **Serenum** | Bell Warden | Warden of the Fields | Companion of the Bell | Chime Keeper |
| **Lunari** | Moon Magister | Frost Scholar | Lantern Companion | Keeper of Stars |
| **Madera** | Master of the Guilds | Guildwright | Artisan of the Crown | Keeper of the Workshops |
| **Anemosia** | Wind Marshal | Waywarden | Road Companion | Herald of the Roads |
| **Shimaguni** | Isle Keeper | Shore Warden | Covenant Companion | Keeper of the Covenant |
| **Yew** | Elder of the Compact | Grove Warden | Companion of the Greenwood | Keeper of the Compact |

## Physical Heraldry, Seal Press, and Charters

When `heraldry.enabled` is `true`:
- **Kingdom Banner**, **Heraldic Shield**, and **Court Noticeboard** bind to the kingdom of the settlement where they are placed (or the placer's civic residence outside settlements; carrying a previously placed banner retains its kingdom).
- Leaders customize primary and secondary banner/shield colors via **Choose your kingdom's colours** in Kingdom Hub (`K`).
- Right-clicking a **Kingdom Banner** or **Heraldic Shield** displays its kingdom and motto; right-clicking a **Court Noticeboard** prints the kingdom's latest public proclamations and records with a clickable **`[Open]`** link to **Read a kingdom's sealed documents**.
- **Sealing Charters:** Hold a blank **Kingdom Charter** and right-click a **Seal Press** directly (while not sneaking) to open **Seal a charter**, or stand within **4 blocks** of a **Seal Press**, press `K`, and open **Seal a charter** (right-clicking a Seal Press empty-handed or a blank charter in hand also prints a clickable **`[Open]`** shortcut):
  - **Founding charter** (Leader)
  - **Office appointment** (`APPOINT`)
  - **Agreement** (`RATIFY`)
  - **Proclamation** (`HONOR`)
  - **Title grant** (`HONOR`, for a recorded court title)
- **Verification:** Right-click any sealed charter (prints status plus a clickable **`[Open]`** shortcut) or use **Inspect a charter** to ask the server ledger—it never trusts item NBT alone and reports **`Official`**, **`Official (historical)`**, **`Revoked`**, **`Blank`**, or **`Unverified`**.
- **Recovery & Copies:** If a server stopped before the sealed item saved in your inventory, or if you want a duplicate copy of an official charter, hold a blank charter at a Seal Press and run **Recover a charter**. Revoking a sealed document invalidates all copies together.

## Settlement Development *(Off by Default)*

Settlement development is disabled (`development.mode = OFF`) until an operator sets one of five progressive modes in `mcakingdoms-common.toml`:
1. **`OFF`** — Nothing planned, saved, or built.
2. **`OBSERVE`** — Settlement pages summarize development from verified MCA/Townstead buildings and past works.
3. **`PROJECTS`** — Officials post public works funded by real player item deliveries (counted provisionally and confirmed on player save). Completing one awards development tier points.
4. **`MANAGED_GROWTH`** — As `PROJECTS`, plus funded buildable works place blocks gradually (`blocksPerPass = 4`/sec) on surveyed plots inside opted-in settlements in loaded chunks—never touching blocks within `homeProtectionRadius` (`8` blocks) of a player's bed.
5. **`FULL_ECONOMY`** — Adds an abstract, clearly labelled settlement goods ledger and capped daily abstract trade (`tradeCap = 8`) between settlements whose kingdoms share an active agreement. No real items or coins are ever conjured.

**Built-in Works:** `lamp_post`, `noticeboard`, `garden`, `path_segment`, `market_stall` (also produces abstract `goods` in `FULL_ECONOMY`), `wall_segment` (buildable templates), plus `workshop_upgrade` and `civic_hall` (milestone-only works producing abstract `tools` / `goods` in `FULL_ECONOMY`). Stopping, opting out, protecting a home, rolling back construction, and claiming contribution refunds work in **all modes**, including `OFF`.
