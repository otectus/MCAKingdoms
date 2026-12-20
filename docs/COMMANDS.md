# Commands Reference

**Kingdom Hub (`K`)** covers all player and operator actions with interactive pickers and review pages. Chat commands provide the equivalent interface for server console automation, scripting, and players who prefer commands.

## Syntax & Quoting Rules

- **Readable selectors:** Record arguments accept readable names, slugs, or UUIDs. Quote any selector containing spaces (e.g., `"Old Bellmeadow"`).
- **Trailing greedy text:** A new name or reason at the very end of a command (`village create`, `village rename`, `politics propose`, `politics review/approve/reject`, `politics honor`, `politics transition_rule`, `warfare declare`, `warfare accord`, `warfare migrate apply`, `warfare return-stuck`, `warfare reconcile`, `protection propose/refuse`, `transfer reconcile`, `guild lifecycle found`, `compat townstead authority adopt/release`, `livingvillages rename/treaty propose`) consumes the rest of the line as plain text—**do not wrap it in quotes**, or quotes become part of the text.
- **Primary syntax (`/kingdoms <family>`):** Prefer `/kingdoms contract`, `/kingdoms mobilization`, `/kingdoms world`, `/kingdoms evolution`, `/kingdoms protection`, `/kingdoms transfer`, and `/kingdoms drama`. Their legacy `/kingdoms-*` roots (`/kingdoms-contract`, `/kingdoms-mobilization`, `/kingdoms-world`, `/kingdoms-evolution`, `/kingdoms-protection`, `/kingdoms-transfer`, `/kingdoms-drama`) remain registered as silent compatibility redirects.

## Help, Health, and Diagnostics

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms` | `0` | Show command overview and quoting tips |
| `/kingdoms open [<task>]` | `0` | Open the Kingdom Hub (or a specific task screen) directly on your client |
| `/kingdoms help [topic]` | `0` | Show clickable syntax suggestions for a topic (`quoting`, `village`, `territory`, `kingdom`, `citizen`, `politics`, `guild`, `faction`, `open`, `residence`, `realm`, `warfare`, `dynasty`, `development`, `economy`, `maintenance`, `definitions`, `capitals`, `compat`, `waystones`, `external`, `livingvillages`, `integrations`, `evolution`, `reload`, `health`); clicking copies to chat without running |
| `/kingdoms health` | `2` | Full Server health report (switches, providers/capabilities, saved-data writability, capacity >=80%, last reload, Ultima migration, reconciliation state) |
| `/kingdoms integrations` | `2` | Detailed installed version & capability probe report for all companions |
| `/kingdoms reload` | `2` | Reload datapacks and report each definition domain as accepted, partial, or failed |

## Kingdoms, Villages, Residence, and Citizens

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms kingdom list` | `0` | List all loaded kingdoms |
| `/kingdoms kingdom info <kingdom>` | `0` | Show a kingdom's details and known settlement count |
| `/kingdoms village here` | `0` | Show info for the settlement you are standing in (also records discovery) |
| `/kingdoms village info ["settlement"]` | `0` | Show info for the current or named known settlement |
| `/kingdoms village create [radius] [name...]` | `2` | Manually register a settlement (`radius`: `16`–`512`, default `64`) |
| `/kingdoms village rename "<settlement>" <newName...>` | `2` | Rename a settlement (retains old name as alias) |
| `/kingdoms village setkingdom "<settlement>" <kingdom>` | `2` | Reassign a settlement to another kingdom ID |
| `/kingdoms village reclassify "<settlement>"` | `2` | Re-run the active territory policy (`HOMELANDS` or `BIOME`) on an unlocked settlement |
| `/kingdoms village lock "<settlement>"` | `2` | Lock settlement name and kingdom against automatic changes |
| `/kingdoms village unlock "<settlement>"` | `2` | Unlock settlement name and kingdom |
| `/kingdoms village discover [radiusChunks]` | `2` | Scan loaded chunks (`1`–`32`, default `8`) for villages/POIs |
| `/kingdoms village reconcile [radiusChunks]` | `2` | Merge split records of one generated village in loaded chunks (`0`–`32`, default `8`) |
| `/kingdoms village merge "<source>" "<target>"` | `2` | Merge `<source>` settlement into `<target>` |
| `/kingdoms village debug ["settlement"]` | `2` | Inspect assignment trace, placement point, recorded homeland evidence, regional homeland lookup, structure IDs, and footprint bounding box |
| `/kingdoms territory here` | `0` | Report current regional homeland and any current settlement's saved kingdom (read-only) |
| `/kingdoms territory inspect <dimension> <x> <z>` | `2` | Query effective homeland profile and winning kingdom at coordinates without loading chunks |
| `/kingdoms territory layout preview` | `2` | Preview pending `[territory]` spacing/roster changes using the original captured origin (read-only; prints bound apply token) |
| `/kingdoms territory layout apply <token>` | `2` | Confirm and apply a previewed homeland layout profile (existing settlements retain saved identities) |
| `/kingdoms territory review [page]` | `2` | Review up to 16 saved settlements per page against the active homeland profile with eligible/skip status (read-only; prints bound apply token) |
| `/kingdoms territory apply <token>` | `2` | Execute reviewed eligible changes for that page at most once per 20 server ticks |
| `/kingdoms territory batch` | `2` | Inspect active or most recent territory review batch status (running state, page, applied/skipped/refused/untouched counts, stop reason) |
| `/kingdoms residence status` | `0` | Inspect your recorded civic residence and bed evidence |
| `/kingdoms residence register` | `0` | Register your civic residence at your current settlement and bed |
| `/kingdoms residence move` | `0` | Move your civic residence after cooldown |
| `/kingdoms residence move now` | `2` | Move your own civic residence ignoring the move cooldown (bed evidence still required) |
| `/kingdoms citizen info <entity>` | `2` | Inspect an entity's civic origin, residence, and evidence source |
| `/kingdoms citizen setorigin <entity> "<settlement>"` | `2` | Set an entity's civic origin |
| `/kingdoms citizen setresidence <entity> "<settlement>"` | `2` | Set an entity's civic residence |

## Definition Authoring & Maintenance

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms definitions diagnose` | `2` | Show domain-by-domain outcome and errors from the last reload attempt |
| `/kingdoms definitions validate` | `2` | Validate currently loaded datapack succession laws, court ranks, and development templates without installing |
| `/kingdoms definitions explain <id>` | `2` | Explain an active succession law, court rank, or development template |
| `/kingdoms maintenance capacity` | `2` | Report usage and percentage of every bounded saved-data collection |
| `/kingdoms maintenance identity` | `2` | Run a bounded pass of the settlement identity outbox and report pending/finished counts |
| `/kingdoms maintenance compact transfers [apply]` | `2` | Dry run (or archive to `<world>/mcakingdoms_archive/` and remove) finished recruit transfers past 3 days |
| `/kingdoms maintenance compact opportunities [apply]` | `2` | Dry run (or archive and clean) finished opportunities, lapsed cooldowns, and unsubscribed digest schedules |
| `/kingdoms maintenance perf start\|stop\|reset\|report\|dump` | `3` | Start/stop internal tick timing instrumentation, reset, view summary, or dump JSON |

## Politics and Dynasty

Political mutation commands check in-game office/mandate authority on the server (operator status alone does not grant treaty `RATIFY` permission).

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms politics diagnose <kingdom>` | `2` | Inspect overview diagnostics for a kingdom government |
| `/kingdoms politics inspect <kingdom> [tab]` | `0` | Inspect a kingdom tab (`overview`, `council`, `agreements`, `petitions`, `institutions`, `honors`, `history`) |
| `/kingdoms politics bootstrap <kingdom> <settlement> <charter> [leaderPlayer]` | `2` or `openFounding` | Establish a kingdom's first government |
| `/kingdoms politics seat <kingdom> <settlement>` | `0` | Move the kingdom's capital seat (`SEAT`) |
| `/kingdoms politics appoint <kingdom> <office> <entity> [settlement]` | `0` | Appoint a player or adult NPC to an office (`APPOINT`) |
| `/kingdoms politics remove <kingdom> <office> [settlement]` | `0` | Remove an office holder (`APPOINT`) |
| `/kingdoms politics delegate <kingdom> <player> <permission>` | `0` | Delegate a political permission to a player (`DELEGATE`) |
| `/kingdoms politics revoke <kingdom> <player>` | `0` | Revoke delegated mandates from a player (`DELEGATE`) |
| `/kingdoms politics propose <kingdom> <counterpart> <agreementType> <terms...>` | `0` | Propose an inter-kingdom agreement (`PROPOSE`) |
| `/kingdoms politics sign <kingdom> <agreement> [termsHash]` | `0` | Ratify a proposed agreement (`RATIFY`; auto-looks up hash if omitted) |
| `/kingdoms politics decline\|withdraw\|terminate <kingdom> <agreement>` | `0` | Decline, withdraw, or terminate an agreement |
| `/kingdoms politics revalidate\|suspend_recognition <kingdom> <institution>` | `0` | Revalidate or suspend an institution (`RECOGNIZE`) |
| `/kingdoms politics revoke_honor <kingdom> <honor>` | `0` | Revoke a granted honor (`HONOR`) |
| `/kingdoms politics review\|approve\|reject <kingdom> <petition> <reason...>` | `0` | Review, approve, or reject a petition (`REVIEW`) |
| `/kingdoms politics honor <kingdom> <honorDef> <entity> <reason...>` | `0` | Grant a discretionary honor (`HONOR`) |
| `/kingdoms politics name_successor <kingdom> <entity>` | `0` | Name a successor (Leader) |
| `/kingdoms politics abdicate\|succeed <kingdom>` | `0` | Abdicate leadership or confirm named succession |
| `/kingdoms politics transition_rule <kingdom> <elections> <regency> <electionTicks> <graceTicks> <regencyTicks> <perms>` | `0` | Adopt election/regency rules (`electionTicks`/`regencyTicks`: `1200`–`2419200`, `graceTicks`: `200`–`172800`, comma-separated permissions) |
| `/kingdoms politics election_open <kingdom> <player1> <player2>` | `0` | Open a 2-candidate leadership election |
| `/kingdoms politics election_inspect <election>` | `0` | View election status, candidates, and deadlines |
| `/kingdoms politics election_vote <election> <candidatePlayer>` | `0` | Cast a private ballot |
| `/kingdoms politics election_close <election>` | `0` | Close and tally an eligible election |
| `/kingdoms politics appoint_regent <kingdom> <player>` | `0` | Appoint a temporary regent |
| `/kingdoms politics end_regency <kingdom>` | `0` | End an active regency |
| `/kingdoms dynasty status <kingdom>` | `2` | View active succession law, ongoing succession case, and candidates |
| `/kingdoms dynasty law <kingdom> <lawId>` | `2` | Adopt a succession law |
| `/kingdoms dynasty retry <kingdom>` | `2` | Re-evaluate a waiting succession case |

## Settlement Development & Economy *(0.3.0 Public Works)*

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms development inspect <settlement>` | `2` | Show development mode, verified buildings, and recent public works |
| `/kingdoms development pause\|resume <workUuid>` | `2` | Pause or resume a public work |
| `/kingdoms development repair <workUuid> [resurvey\|rollback\|finalize]` | `2` | Repair, resurvey, roll back, or finalize a work |
| `/kingdoms development dryrun <templateId>` | `2` | Survey a template plot at your position without modifying anything |
| `/kingdoms development operations [reconcile]` | `2` | Inspect or reconcile pending/unresolved inventory operations |
| `/kingdoms development export` | `2` | Export anonymized development JSON to `<world>/mcakingdoms-exports/` |
| `/kingdoms economy inspect <settlement>` | `2` | Show settlement development tier, points, roles, and abstract goods ledger |
| `/kingdoms economy diagnose` | `2` | Show global development timings, pass counts, and queued works |
| `/kingdoms economy reconcile` | `2` | Reconcile development economy state |

## Guilds & Kingdom Standing

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms guild` | `0` | List guilds and your current membership/standing/deeds |
| `/kingdoms guild join\|leave <organizationId>` | `0` | Join or leave a guild |
| `/kingdoms guild explain <organizationId> <permissionId>` | `0` | Explain qualification status for a service permission |
| `/kingdoms guild qualify <skill_level\|deity\|race\|lore_collected> "<subject>" <minimum>` | `0` | Check your personal progression predicate against optional mods |
| `/kingdoms guild introduction\|commissions\|hospitality\|workshop <organizationId>` | `0` | Use a service at the nearest eligible chapter contact |
| `/kingdoms guild chapters` | `0` | List known guild chapters |
| `/kingdoms guild institutions` | `0` | List known recognized institutions |
| `/kingdoms guild charter <organizationId> <institution>` | `0` | Bind a new guild chapter to a recognized institution (`RECOGNIZE`) |
| `/kingdoms guild appoint <chapter> <entity>` | `0` | Appoint an adult resident as a chapter contact |
| `/kingdoms guild dismiss <contact>` | `0` | Dismiss a chapter contact durably |
| `/kingdoms guild lifecycle status <organizationId>` | `0` | Inspect dynamic organization lifecycle state |
| `/kingdoms guild lifecycle found <organizationId> <templateId> <kingdom> <revision> <name...>` | `0` | Found a dynamic organization from a template |
| `/kingdoms guild lifecycle merge propose <sourceId> <targetId> <revision>` | `0` | Propose merging two organizations |
| `/kingdoms guild lifecycle merge consent\|opt_out\|finalize <merge> <revision>` | `0` | Consent to, opt out of, or finalize a merge |
| `/kingdoms guild lifecycle merge novate <merge> <obligation> <revision>` | `0` | Novate a blocking commission across a merge |
| `/kingdoms guild lifecycle dissolve <organizationId> <revision>` | `0` | Dissolve an organization into an archived record |
| `/kingdoms faction diagnostics` | `2` | Inspect standing revision, Reputation sync mode, and cursor state |
| `/kingdoms faction migration dry_run\|import` | `2` | Preview or import legacy standing baselines |
| `/kingdoms faction get <player> <kingdomId>` | `2` | Read a player's standing and tier with a kingdom |
| `/kingdoms faction add <player> <kingdomId> <delta>` | `2` | Adjust standing (`-2000` to `2000`) |
| `/kingdoms faction local_effect <player> <dimension> <villageId> <delta>` | `2` | Deliver an explicit local MCA community standing effect (`-100` to `100`) |
| `/kingdoms faction pending_map <event> <kingdomId>` | `2` | Assign an unmapped Reputation outbox event to a kingdom |

## Warfare, Mobilization, Contracts, and World Context

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms warfare here` | `0` | Inspect control of the settlement/claim where you stand |
| `/kingdoms warfare inspect <settlement>` | `0` | View control history for a settlement |
| `/kingdoms warfare campaigns <settlement>` | `0` | List active campaigns and accords for a settlement |
| `/kingdoms warfare map_here <kingdomId>` | `2` | Map the current Recruits faction claim area to a kingdom |
| `/kingdoms warfare bind_here <settlement>` | `2` | Bind the current Recruits claim to a settlement |
| `/kingdoms warfare retire <settlement> <revision>` | `2` | Retire a settlement's Recruits claim binding |
| `/kingdoms warfare declare <defend\|relief_access\|withdrawal\|autonomy\|transfer> <settlement> <revision> <reason...>` | `0` | Declare a political campaign |
| `/kingdoms warfare retry_campaign <campaign>` | `0` | Retry applying a campaign declaration to Recruits |
| `/kingdoms warfare withdraw <campaign>` | `0` | Withdraw your campaign declaration |
| `/kingdoms warfare accord <recognized\|autonomous\|independent> <settlement> <counterpartFaction> <kingdom> <revision> <terms...>` | `0` | Propose a sovereignty accord |
| `/kingdoms warfare accord sign\|reject <accord> <revision>` | `0` | Sign or reject a proposed accord |
| `/kingdoms warfare accord apply <accord>` | `0` | Retry applying a signed accord to Recruits |
| `/kingdoms warfare polities` | `0` | List visible settlement polities and active rule state |
| `/kingdoms warfare companies` | `0` | List your active field companies and status |
| `/kingdoms warfare career` | `0` | Inspect your native military career rank, merit, borrowed gear, and pension |
| `/kingdoms warfare companions` | `0` | Inspect companion bridge capabilities and active native fallbacks |
| `/kingdoms warfare lease <resident> <company> <role>` | `2` | Lease an adult village resident into a native warfare field company under `<role>` |
| `/kingdoms warfare dismiss <resident>` | `2` | Dismiss a leased resident from their active native warfare field company |
| `/kingdoms warfare trace <polity>` | `2` | Inspect bounded utility-planner trace for `<polity>` UUID |
| `/kingdoms warfare pause` | `2` | Pause the native warfare scheduler safely |
| `/kingdoms warfare resume` | `2` | Resume the native warfare scheduler |
| `/kingdoms warfare step <ticks>` | `2` | Advance the warfare clock/scheduler deterministically in test/maintenance (`1`–`72000`) |
| `/kingdoms warfare migrate preview` | `2` | Dry-run preview of `0.3.x`/`0.4.2` warfare/control/campaign stores |
| `/kingdoms warfare migrate apply <revision> <reason...>` | `2` | Idempotent import of `0.3.x`/`0.4.2` warfare/control/campaign stores |
| `/kingdoms warfare orphans` | `2` | Report detached/unresolved native companies or relocated sites |
| `/kingdoms warfare tickets` | `2` | Audit active reversible world edits and open journals |
| `/kingdoms warfare validate` | `2` | Validate durable store integrity, revision, and writability |
| `/kingdoms warfare export-report` | `2` | Export an anonymized summary report of tick, polities, wars, sieges, and history |
| `/kingdoms warfare return-stuck <revision> <reason...>` | `2` | Audited operator repair delivering overdue convoys (requires expected revision & reason) |
| `/kingdoms warfare reconcile <revision> <reason...>` | `2` | Audited operator reconciliation of warfare state (requires expected revision & reason) |
| `/kingdoms military here` | `0` | Read-only check of Recruits `1.15.2` claim state here |
| `/kingdoms mobilization muster nearby <defense\|escort\|scout>` | `0` | Temporarily muster nearby owned recruits |
| `/kingdoms mobilization muster <unit> <defense\|escort\|scout>` | `0` | Temporarily muster a specific owned recruit |
| `/kingdoms mobilization dismiss\|recover <lease>` | `0` | End or recover a temporary deployment lease |
| `/kingdoms mobilization status` | `0` | View your active recruit deployments |
| `/kingdoms contract <relief\|reconnaissance\|mediation\|autonomy\|defense\|escort> <giver>` | `0` | Request a civilian recovery contract from a nearby contact |
| `/kingdoms world sites\|routes\|encounters [page]` | `0` | List discovered world sites, routes, or encounter receipts |
| `/kingdoms world route start <route>` | `0` | Begin a checkpoint institution route |
| `/kingdoms world resource request <site> <commodityId>` | `0` | Request access evaluation at a neutral resource site |
| `/kingdoms world author site <role>` | `2` | Author a world site at your position |
| `/kingdoms world author route <fromInstitution> <toInstitution>` | `2` | Author a checkpoint route between two operational institutions |
| `/kingdoms world author resource <site> <returnSite> <commodityId> <excludedId>` | `2` | Author a neutral resource site pairing |

## Evolving World, Protection, Transfers, and Drama

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms evolution configure <enabled> <drama>` | `2` | Enable or disable world evolution and world drama for this world |
| `/kingdoms evolution region <settlement> <enabled>` | `2` | Enable or pause evolution eligibility for one settlement |
| `/kingdoms evolution digest <enabled>` | `0` | Subscribe or unsubscribe from periodic opportunity digests |
| `/kingdoms evolution list [offset]` | `0` | List visible evolving-world opportunities (`0`–`4096`) |
| `/kingdoms evolution inspect <scenario>` | `0` | Inspect an opportunity's terms, causes, and revision |
| `/kingdoms evolution family_introduction` | `0` | Start a private MCA marriage introduction opportunity across kingdoms |
| `/kingdoms evolution contribute <aid\|mediate\|introduce\|negotiate\|succeed> <scenario> <revision>` | `0` | Contribute to an opportunity |
| `/kingdoms evolution withdraw <scenario> <revision>` | `0` | Withdraw a contribution |
| `/kingdoms evolution resolve <aid\|mediate\|introduce\|negotiate\|succeed\|decline> <scenario> <revision> [counterpart]` | `0` | Resolve an opportunity |
| `/kingdoms evolution retry\|release_rejected <scenario>` | `0` | Retry or release a pending/rejected opportunity resolution |
| `/kingdoms evolution contract <scope> <giver> <kind>` | `0` | Open a scoped MCA Quests contract (`aid`, `mediation`, `autonomy`, `defense`) |
| `/kingdoms protection list` | `0` | List visible protection pacts |
| `/kingdoms protection inspect <pact>` | `0` | Inspect pact terms and obligations |
| `/kingdoms protection propose <protector> <subordinate> <beneficiary> <duties> <duration> <notice> <terms...>` | `0` | Propose a voluntary protection pact (`duties`: comma-separated `civic_aid`, `defense_assistance`, `mediation`) |
| `/kingdoms protection sign\|exit <pact> <kingdom> <revision>` | `0` | Sign or initiate exit from a protection pact |
| `/kingdoms protection reject\|withdraw <pact> <revision>` | `0` | Reject or withdraw a pending protection pact proposal |
| `/kingdoms protection request <pact> <duty> <revision>` | `0` | Request fulfillment of an enumerated pact duty |
| `/kingdoms protection fulfill <obligation> <revision>` | `0` | Fulfill an active protection obligation |
| `/kingdoms protection refuse <obligation> <revision> <reason...>` | `0` | Record a formal refusal of an obligation |
| `/kingdoms transfer propose <unit> <recipientPlayer> <group> <family:true\|false>` | `0` | Propose a bilateral recruit transfer |
| `/kingdoms transfer inspect\|confirm\|restore <transfer>` | `0` | Inspect, confirm save acknowledgment, or restore a transfer |
| `/kingdoms transfer consent\|cancel\|apply <transfer> <revision>` | `0` | Consent to, cancel, or apply a recruit transfer |
| `/kingdoms transfer reconciliation_preview <transfer>` | `2` | Preview diverged native recruit accounting |
| `/kingdoms transfer reconcile <transfer> <revision> <fingerprint> <reason...>` | `2` | Acknowledge and reconcile a diverged transfer |
| `/kingdoms drama list [offset]` | `0` | List visible world drama proposals |
| `/kingdoms drama inspect <drama>` | `0` | Inspect a drama record's frozen terms and consent state |
| `/kingdoms drama propose <requestUuid> <revision> <template> <settlement> [subject]` | `0` | Propose an authored drama (`border_campaign`, `occupied_rebellion`, `frontier_invasion`, `concord_schism`) |
| `/kingdoms drama consent\|execute\|negotiate\|exit\|recover <drama> <revision>` | `0` | Consent to, execute, negotiate, exit, or recover a drama |

## Living Realms *(0.4.0+)*

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms realm status` | `2` | Inspect Living Realms store health, simulation clock, companion contracts, and paused subsystems |
| `/kingdoms realm here` | `0` | View the realm and settlement summary where you stand |
| `/kingdoms realm taxes [player]` | `0` (`player`: `2`) | View your tax bills, grace, and obligations (or another player's for operators) |
| `/kingdoms realm news` | `0` | Read recent public and realm news (up to 12 entries) |
| `/kingdoms realm budget` | `0` | Inspect the current realm's treasury, ordinance, and appropriations |
| `/kingdoms realm enroll <count>` | `2` | Manually trigger enrollment of up to `<count>` (`1`–`64`) settlements |
| `/kingdoms realm surrender` | `0` | Surrender to an active tax arrest warrant and enter a free detention cell |
| `/kingdoms realm workers assign <chainId> [cycles]` | `0` | Lend your nearby Villager Worker (`2.1.x`) to a realm production chain (`cycles`: `1`–`10000`) |
| `/kingdoms realm workers assign <chainId> <workerUuid> <areaUuid> <storageUuid>` | `0` | Explicitly assign a worker, work area, and storage to a chain |
| `/kingdoms realm workers list` | `0` | List visible realm worker jobs |
| `/kingdoms realm workers status\|cancel <jobUuid>` | `0` | Inspect collected/supplied goods or cancel a worker job |
| `/kingdoms realm recruits lend\|recall <armyUuid>` | `0` | Lend or recall your owned Recruits soldiers to/from a realm army |
| `/kingdoms realm recruits hire <armyUuid> <count>` | `0` | Request a bound Recruits `1.16` Governor to hire `0`–`64` soldiers |
| `/kingdoms realm recruits fund <claimUuid> <amount>` | `0` | Queue funding from realm treasury to a bound Recruits `1.16` Governor (`1`–`1,000,000`) |
| `/kingdoms realm recruits claims` | `0` | List bound Recruits claims and companion status |

## Companion Bridges *(Capitals, Townstead, Living Villages, Waystones, External)*

| Command | Perm | Description |
| --- | :---: | --- |
| `/kingdoms capitals report` | `2` | Dry-run report of all MCA Capitals and kingdom mappings |
| `/kingdoms capitals accept\|release <capitalUuid>` | `2` | Accept a quarantined capital or release a stopped capital back to Kingdoms |
| `/kingdoms compat townstead status` | `2` | Show Townstead versions, backend, capability states, and mapping diagnostics |
| `/kingdoms compat townstead queues` | `2` | Show Townstead event queue, refresh ages, and Chronicle projection counts |
| `/kingdoms compat townstead village\|buildings\|reconcile <settlement>` | `2` | Inspect Townstead village refs, buildings, or force an immediate read-only reconcile |
| `/kingdoms compat townstead authority <settlement>` | `2` | Inspect local government ownership resolution |
| `/kingdoms compat townstead authority <settlement> preview adopt\|release` | `2` | Preview adopting Kingdoms or releasing to Townstead |
| `/kingdoms compat townstead authority <settlement> adopt\|release [note...]` | `2` | Record local authority decision |
| `/kingdoms compat townstead authority <settlement> clear\|acknowledge` | `2` | Clear authority decision or acknowledge restored Townstead backup baseline |
| `/kingdoms waystones status` | `2` | Show Waystones/Balm status, edit-observer state, and stage counts |
| `/kingdoms waystones backfill [apply]` | `2` | Dry run (or name up to 64 unnamed stones per run) inside settlements |
| `/kingdoms external status\|list` | `2` | Show Millénaire/MineColonies bridge status, culture mappings, and external settlements |
| `/kingdoms livingvillages status` | `2` | Show Living Villages tuple, capabilities, policies, and queues |
| `/kingdoms livingvillages inspect <settlement>` | `2` | Inspect Living Villages binding, realm, and conflict details |
| `/kingdoms livingvillages reconcile [settlement]` | `2` | Queue all or one Living Villages village for reconciliation |
| `/kingdoms livingvillages migration preview\|apply` | `2` | Preview or re-run Living Villages import batches |
| `/kingdoms livingvillages conflicts` | `2` | List ambiguous bindings, paused wars, and operations needing recovery |
| `/kingdoms livingvillages recover <operationUuid\|provider>` | `2` | Recover one operation/war record or accept restored provider baseline |
| `/kingdoms livingvillages bind <villageUuid> <settlement>` | `2` | Bind an ambiguous Living Villages village to a settlement |
| `/kingdoms livingvillages separate <villageUuid>` | `2` | Create a separate settlement for an ambiguous Living Villages village |
| `/kingdoms livingvillages associate <realmUuid> <kingdom> <scope>` | `2` | Associate a realm with a kingdom (`DIPLOMACY` or `DIPLOMACY_AND_WAR`) |
| `/kingdoms livingvillages dissociate <realmUuid>` | `2` | Remove a realm-to-kingdom association |
| `/kingdoms livingvillages adopt preview\|apply <settlement>` | `2` | Preview or place an ordinary settlement under Living Villages management |
| `/kingdoms livingvillages rename <settlement> <name...>` | `2` | Rename a settlement across both mods |
| `/kingdoms livingvillages village\|realm\|open\|growth` | `0` | Inspect current Living Villages village, realm, open native UI, or growth blockers |
| `/kingdoms livingvillages supply <kind> <amount>` | `0` | Deliver supplies (`1`–`2304`) to the current Living Villages village |
| `/kingdoms livingvillages treaty propose <proposer> <counterpart> <term> <ticks> <reason...>` | `0` | Propose a Living Villages treaty (`peace`, `ceasefire`, `alliance`, `cede`; `1200`–`2400000` ticks) |
| `/kingdoms livingvillages treaty sign\|reject\|end <treatyUuid>` | `0` | Sign, reject, or end a Living Villages treaty |
| `/kingdoms livingvillages quiet on\|off` | `0` | Mute or unmute Living Villages announcements outside your realm |
