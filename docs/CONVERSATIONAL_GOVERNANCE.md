# Conversational Governance & Staffing (0.7.0)

MCA: Kingdoms **0.7.0** makes day-to-day staffing, council governance, public concerns, diplomacy, treasury bills, justice, defence, discretion-gated espionage, and paid realm work playable directly through face-to-face villager dialogue when paired with **MCA: Conversations 2.1.0+** (`KingdomAudienceApi` Contract v2 with translatable JSON component fields alongside legacy v1 plain-string keys), while keeping every operation equally usable through **Kingdom Hub (`K`)**, the **Journal**, books, and commands when MCA: Conversations is not installed.

Every enabled non-operator player task (`268` tasks total: `203 Speak` + `65 Explain`, `0 Handoff`, `0 Excluded`) can be completed directly inside villager conversation in `FULL` mode via `AudienceTaskRunner` and `AudienceAtlas` with zero mandatory GUI handoffs. See the machine-verified inventory in [Conversational Task Matrix](CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md).

---

## Plain-Language Walkthrough: Appointing, Replacing & Following Up in Conversation

1. **Appointing a villager (no Kingdom Hub required):**
   - Walk up to an eligible adult resident in a settlement belonging to your kingdom and talk to them.
   - Open the **Politics** tab (in **Cinematic** mode, select the Politics sidebar icon; in **Responsive**, **Minimal**, or **MCA Original** mode, click the **Kingdom Affairs** button; in **Chat Mode**, ask *"Who can I put in charge?"* or *"Would you serve on the council?"*).
   - Choose **Would you serve on the council?**, pick a vacant post (such as **Registrar**, **Reeve of Works**, **Speaker for the Commons**, **Envoy**, or **Local Steward**), settle the settlement jurisdiction if prompted, read the villager's honest answer and reviewed terms, and confirm in the same conversation.
   - The appointment commits once on the server; no Kingdom Hub screen opens.

2. **Replacing an incumbent or changing someone's assignment:**
   - Either speak to the **incoming candidate** and toggle **Show occupied posts**, or speak directly to the **current holder** and pick **How's the post treating you? → I'd like someone else to take over** (or **Change your assignment** to transfer them atomically to another open post, or **I'm relieving you of this duty** for an explicit dismissal).
   - Confirming executes a single atomic handover (`replaceOffice` / `replaceOfficial` / `transferOffice` / `replaceContact`), incrementing the seat's monotonic generation, preserving unrelated posts, mandates, trades, and same-day per-seat spending totals, and never creating an intermediate vacancy.

3. **Inviting another player (online or offline):**
   - From **Politics → I want to change the council → Invite a player or choose a resident**, pick an online player or type a known offline player's exact name.
   - Confirming creates a private **3-day office offer** without forcing a screen on them or removing the current holder.
   - When the invitee logs in, they can speak to any eligible adult resident (**Politics → I've come about an offer**) or open their **Journal** to read the sealed offer privately and **Accept** or **Decline**—even while the issuing ruler is offline, provided persisted authority still holds and the seat generation has not changed.

4. **Following up later:**
   - After any decision, select **Check status** in the conversation (read-only; never repeats a transaction) or ask another resident **"Who handles things here?"** or **"What's going on here?"** to read the committed records.

---

## Dialogue Categories, Conversational Atlas, and Universal Task Runner

### Conditional Categories (`AudienceEngine`)

Depending on the settlement, the speaker's role, and your own permissions, villager dialogue surfaces up to **8 conditional categories** (capped at 8 rows per page with stable paging and search):

- **Local Affairs (`mcakingdoms:local_affairs`):** Settlement identity, regional homeland bearings, the conversational **Homelands & Known Settlements Atlas** (`AudienceAtlas`), civic residence registration, founding a government, steward briefings, public concerns, and settlement development.
- **Politics (`mcakingdoms:politics`):** Council roster, direct appointments, atomic replacements and transfers, online/offline office offers, player resignation, local office amendments, dynasty/court titles, charters, and player-led realm petition review.
- **Diplomacy (`mcakingdoms:diplomacy`):** Goal-based inter-kingdom agreements, pending treaty signing, private nonbinding diplomatic drafts, introduction petitions, protection pacts, and vassal charters.
- **Treasury (`mcakingdoms:treasury`):** Living Realms tax quotes, full/partial payments, 4-day installments, grounded bill appeals, autopay, budget summaries, storehouses, strongboxes, and market stalls.
- **Justice (`mcakingdoms:justice`):** Active warrants, lawful surrender, and posting bail.
- **Defence (`mcakingdoms:defence`):** Native warfare enlistment, discharge, company mustering, field contracts, campaigns, accords, and Living Realms army recall.
- **Espionage (`mcakingdoms:espionage`):** Strictly discretion-gated to authorized realm viewers; exposes covert scouting, mission planning and execution, active operations, intelligence reports, frontier scouts, and counter-intelligence alerts. Never shown to unauthorized viewers and never publicly announced.
- **Work (`mcaconversations:work`):** Paid realm delivery jobs, guild membership and chapter contacts (introductions, hospitality, commissions, workshops, contact handovers), and active bounded local assignments.

### Conversational Atlas & Universal Task Runner (`AudienceAtlas`, `AudienceTaskRunner`)

- **Homelands & Known Settlements Atlas (`AudienceAtlas`):** Browse and search all discovered settlements directly in dialogue—showing regional homeland vs. cultural kingdom, compass direction and block distance, governing council, and local shortages or public works—and switch your audience focus to any known settlement mid-conversation without opening the Village Ledger or Homelands map.
- **Universal In-Dialogue Task Runner (`AudienceTaskRunner`):** Runs every enabled non-operator `ActionRegistry` task through `TaskWorkflowService` with `CHOICE`, `MULTI`, `NUMBER`, and `TEXT` pagination, keyword-synonym search, duplicate-name disambiguation, back-one-step revision, explicit read-only review snapshots before every commit, stale-revision refresh, one-shot `operationId` deduplication, live `Probe` checks, bounded session lifetimes (`4` sessions per viewer, `512` per server, TTL on read), and server-validated `NextStep` follow-ups.

### Ambient Social Dialogue SPIs (`KingdomAudienceApi` v2)

In addition to interactive `open` / `choose` / `check` / `close` audience sessions, `KingdomAudienceApi` exposes three read-only, server-thread ambient hooks for companion dialogue mods:
- `activeDebates(level, settlementId)` — Public, viewer-less summary of active settlement public concerns and Living Realms council debates.
- `warfareStatus(level, settlementId)` — Public, viewer-less settlement alert level (`calm`, `garrisoned`, `mobilized`, `contested`, `siege`), active hostilities flag, and contested routes.
- `attentionSignal(viewer, speaker)` — Per-viewer read-only overhead prompt check for urgent pending office offers, Living Realms attention items, or active steward briefings (never mutates state).

---

## New & Changed Roles, Authority Rules, and Defaults

### New Local Charter Offices (`data/mcakingdoms/mcakingdoms/offices/`)

Added to all six bundled charters for newly founded governments (`anemosia_charter`, `lunari_charter`, `madera_charter`, `serenum_charter`, `shimaguni_charter`, `yew_charter`). Existing worlds retain their frozen constitution until an active native leader with `APPOINT` explicitly adopts them via **Politics → Adopt local offices** (`politics.amend_offices`). All three are **strictly settlement-scoped** (enforced in every appointment path) and grant bounded clerical/civic duties without granting `APPOINT` or `REVIEW`:

| Office ID | Title | NPC & Player Responsibilities | Hard Limits |
| --- | --- | --- | --- |
| `mcakingdoms:registrar` | **Registrar** | Checks missing civic residence evidence, explains eligibility, receives invitations, and attaches verified registration steps (`REGISTRAR_GUIDE`). | Local only. Cannot assign another player's residence, expose bed coordinates, waive evidence, or alter electorates. |
| `mcakingdoms:works_reeve` | **Reeve of Works** | Tracks funded public works and exact material shortages, selects one local active project priority (`WORKS_PRIORITY`), and receives contributions. | Local only. Cannot spend treasury funds, force construction, or bypass home protections. |
| `mcakingdoms:commons_speaker` | **Speaker for the Commons** | Gathers grounded public concerns from verified shortages/unrest/stalled works and sponsors one active priority per settlement onto the council docket (`COMMONS_SPONSOR`). | Local only. Cannot view private petitions, create extra votes, or commit remedies unilaterally. |

### Living Realms Court (11 Ordinary Roles)

All 11 ordinary `Polity.Role` positions—including previously unstaffed **Treasurer** and **Clerk** alongside **Steward**, **Collector**, **Magistrate**, **Warden**, **Master Builder**, **Quartermaster**, **Marshal**, **Envoy**, and **Spymaster**—are now directly appointable, replaceable, and resignable (Ruler and Regent stay on dedicated succession/regency rules).

- **Automatic Staffing Coordination (`RealmService.maintainCourt`):** Pending court offers block automatic hiring on that seat until answered or expired (3 days). Explicit dismissals place a bounded 3-day hiring hold on the seat; choose **Let the ruler choose** (`realm.release_staffing_hold`) to clear holds early.
- **Covert Privacy:** **Spymaster** is never publicly announced, badged, or referred in public lists.
- **Legacy Realms:** On `LEGACY_KINGDOM` realms, the underlying charter remains the sole appointing authority; Living Realms projects effective powers through `Authority.legacyRole` without creating shadow native seats.

### Default Behavior & Core Safety Invariants

- **Universal Player Consent:** No normal entry point (conversation, Kingdom Hub, or command) silently appoints another player; synchronous legacy `Action.APPOINT` for another player returns an explicit `offer_required` refusal pointing to `politics.appoint` / `appointOrOffer`.
- **ABA Seat Generation Guards:** Every seat tracks a monotonic generation counter; if a seat changes hands or vacates while an offer is open, stale confirmations fail cleanly without mutating the new holder.
- **Civilian NPC Agreement Evaluation (Opt-in):** Enabled by default on newly founded bundled charters (preserved off on upgraded 0.5.4 worlds until adopted via `politics.amend_offices`) and controlled server-wide by `conversation.civilianNpcResponses`. Evaluates incoming diplomatic recognition and eligible civilian accords once per revision using an active verified NPC ratifier; never signs for a human ratifier and never touches war or vassalage.
- **Limited Assignments:** Authorized officials may issue bounded expiring errands (3 days) such as carrying a sealed introduction without granting political powers or permanent seats.

---

## Short Player Guides

### Guide for Rulers
- **Starting out in a small village:** Even a single adult resident lets you check founding eligibility (**Local Affairs → Could we form a government?**), found a council, and make your first appointment face to face.
- **Staffing your council:** Talk to a candidate (**Politics → Would you serve on the council?**) or inspect the whole roster (**Politics → I want to change the council**) to compare up to two verified local candidates at a time, invite online/offline players, replace incumbents atomically, or transfer officials between seats.
- **Upgrading an existing 0.5.4 council:** Open **Politics → Adopt local offices** to add Registrar, Reeve of Works, and Speaker for the Commons (and optionally enable civilian NPC agreement evaluation) without rewriting your charter's office cap or other rules.
- **Hearing requests & concerns:** On player-led realms, open **Politics → Hear open requests** to grant or deny queued petitions (checked against actual affordability and evidence). Review grounded village needs under **Local Affairs → What's going on here?**.
- **Quiet preferences:** Use **Local Affairs → Give me the short version** or `steward.preferences` to switch between in-person steward approaches, letters only, or manual Journal only.

### Guide for Applicants
- **Finding openings:** Speak to a ruler, clerk, or local official and open **Politics → Is there a place for me?** to see exact requirements and vacant seats.
- **Qualifying for an NPC-led Living Realm court:** Complete two paid realm jobs (**Work → Do you have paid work?**), then apply for a specific vacant post—petitions never silently evict a seated official. If the court is full, take a bounded assignment or ask the ruler about a planned handover.
- **Answering an invitation:** If someone invites you to office while you are offline, talk to any adult resident (**Politics → I've come about an offer**) or open your **Journal** to inspect the exact duties and jurisdiction privately before accepting or declining.
- **Stepping down:** Any player holding a non-crown seat can resign cleanly via **Politics → I'd like to step down**.

### Guide for Players Looking for Work
- **Paid realm deliveries:** Open **Work → Do you have paid work?** to inspect exact item needs, quantities, destinations, and locked-in treasury rewards. Taking a job binds that exact job (no blind oldest-job fallback); return to deliver or collect unpaid completed rewards together.
- **Guild commissions & introductions:** Talk to a recognized chapter contact (**Work → Guild membership & chapters**) to check qualification progress, request introductions, check hospitality access, or browse commissions when MCA: Quests is installed.
- **Public works & local errands:** Check **Local Affairs → What are we building?** to see exact remaining materials for funded settlement projects, or check **Work → Active local assignments** to deliver or return bounded local errands without penalty.
- **Tax accounts & justice:** Use **Treasury** to quote exact balances, make full or partial payments, arrange 4-day installments, or file grounded bill appeals, and **Justice** to check warrants, surrender lawfully, or post bail.

---

## Using MCA: Kingdoms Without MCA: Conversations

MCA: Conversations is strictly optional. Without MCA: Conversations (or when talking without an MCA villager, or when `conversation.access = OFF`):

- Every 0.6.0 staffing, consent offer, atomic replacement, transfer, resignation, local office amendment, public concern, nonbinding diplomatic draft, limited assignment, Living Realms court staffing, and human-ruler petition decision remains **100% playable** through **Kingdom Hub (`K`)**, the **Journal** (which surfaces pending offers and decisions), books, and `/kingdoms` commands.
- **Standalone edition** (`mcakingdoms-0.7.0-standalone.jar`) and **Full edition with Living Realms disabled** (`mcakingdoms-realms-common.toml` `[startup] enabled = false`) run all Charter Politics, diplomacy, residence, development, guild, and Native Warfare flows without loading any Living Realms classes or phantom tax/court accounts.

---

## Server Configuration (`config/mcakingdoms-common.toml`)

Under `[conversation]`:

| Key | Default | Meaning |
| --- | --- | --- |
| `access` | `FULL` | `FULL` (read + commit in conversation), `READ_ONLY` (explain live facts without mutations), or `OFF` (disables the `KingdomAudienceApi` bridge; Hub and commands stay usable). |
| `appointmentOffers` | `true` | Allows creating new pending office offers/nominations. Existing pending offers remain answerable and withdrawable even when `false`. |
| `npcClericalDuties` | `true` | Enables bounded clerical maintenance by NPC officials (Registrar, Reeve of Works, Speaker for the Commons, Herald). |
| `publicConcernIntervalTicks` | `2400` | Ticks between bounded public-concern evaluation passes per settlement (`200`–`72000`). |
| `civilianNpcResponses` | `true` | Allows governments whose charter opted into the civilian NPC response policy to evaluate incoming recognition and eligible nonmilitary accords. |
| `stewardReminderTicks` | `12000` | Shortest interval in ticks between steward reminders on the same subject (`1200`–`168000`; `12000` = half a game day). |

---

## Upgrading from 0.5.4 (Backup, Upgrade & Rollback)

1. **Stop the server cleanly** before upgrading.
2. **Back up the complete world directory** (including `world/data/mcakingdoms_*.dat`, player data, and MCA data) and your `config/` folder.
3. **Install matching builds:** `mcakingdoms-0.7.0.jar` (or `mcakingdoms-0.7.0-standalone.jar`) and, if used, `mcaconversations-2.1.0+` (`2.1.4+` recommended for Contract v2 localized dialogue and the Kingdom Affairs exclusive modal fix; protocol `11` requires client and server to update together).
4. **Automatic schema migration (non-destructive):**
   - `mcakingdoms_politics.dat` migrates cleanly from schema `1` → `2`, initializing existing offices to seat generation `1`, preserving all existing charters, signatures, mandates, honors, petitions, and keeping existing governments' `npcAgreementResponse` disabled until explicitly adopted.
   - Living Realms `mcakingdoms_realms.dat` migrates cleanly from schema `1` → `2`, initializing existing court seats to generation `1` and preserving all open petitions, favors, treasuries, and daily spend ledgers.
   - Future or malformed saves remain untouched and read-only with clear diagnostics.
5. **Verify after boot:** Check `/kingdoms status` (or **Administration → Server health** in Kingdom Hub) for clean `health.conversation_audience` diagnostics and `0 skipped` definitions.
6. **Rollback:** Downgrading a schema-2 save back to 0.5.4 is unsupported. To roll back, stop the server, restore the 0.5.4 jars, and restore the complete matching pre-upgrade world backup.
