# Conversational Governance ActionRegistry Coverage Matrix (0.7.0)

Verified against initialized `ActionRegistry.all()` by `ConversationalTaskMatrixTest` on both Forge 1.20.1 and NeoForge 1.21.1.

- **Total registered tasks:** 330 (268 non-operator player tasks + 62 operator/administrative tasks).
- **Breakdown of 268 non-operator tasks:** **203 Speak** · **65 Explain** (also directly executable read-only in dialogue) · **0 Handoff** · **0 Excluded**.
- **Operator tasks (62):** Retained exclusively in Kingdom Hub / `/kingdoms` administrative commands (`TaskMeta.Audience.OPERATOR`, never projected to non-operators).

## Non-Operator Task Classification

| Task ID | Group | Mode | Tab / Entry | Notes & Ownership |
| --- | --- | --- | --- | --- |
| `citizen.move_residence` | Settlements | Speak | Local Affairs | Speak directly in Local Affairs -> Could I live here? (`residence_move`). |
| `citizen.register_residence` | Settlements | Speak | Local Affairs | Speak directly in Local Affairs -> Could I live here? (`residence_register`). |
| `citizen.residence_status` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `civic.appoint` | Guilds and service | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `civic.chapters` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `civic.charter` | Guilds and service | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `civic.commissions` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_commissions`). |
| `civic.dismiss` | Guilds and service | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `civic.explain` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `civic.hospitality` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_hospitality`). |
| `civic.institutions` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `civic.introduction` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_introduction`). |
| `civic.join` | Guilds and service | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `civic.leave` | Guilds and service | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `civic.qualify` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `civic.replace_contact` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_replace_contact`). |
| `civic.status` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `civic.workshop` | Guilds and service | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `covert.abort` | Conflict | Speak | Espionage | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `covert.act` | Conflict | Speak | Espionage | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `covert.plan` | Conflict | Speak | Espionage | Discretion-gated covert operation planning in Espionage via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `covert.scout` | Conflict | Speak | Espionage | In-dialogue settlement reconnaissance in Espionage via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.approve` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.cancel` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.contribute` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.opt_in` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.opt_out` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.pause` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.propose` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.protect_home` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.read` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `development.refunds` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.repair` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.resume` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.rollback` | Settlements | Speak | Local Affairs | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `development.status` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `documents.browse` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `documents.inspect` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `documents.recover` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `documents.revoke` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `documents.seal` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `drama.consent` | World events | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `drama.execute` | World events | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `drama.exit` | World events | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `drama.inspect` | World events | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `drama.negotiate` | World events | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `drama.overview` | World events | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `drama.propose` | World events | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `drama.recover` | World events | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.answer` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.answer_title` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.claim` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.confirm` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.court` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.decide` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.grant_title` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.law` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.renounce` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.resign_title` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.review` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.revoke_title` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `dynasty.withdraw` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `economy.designate` | Settlements | Speak | Treasury / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `economy.fund_purse` | Settlements | Speak | Treasury / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `economy.withdraw` | Settlements | Speak | Treasury / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `evolution.contract` | Evolution | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `evolution.contribute` | Evolution | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `evolution.digest` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `evolution.family` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `evolution.inspect` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `evolution.overview` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `evolution.release` | Evolution | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `evolution.resolve` | Evolution | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `evolution.retry` | Evolution | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `evolution.withdraw` | Evolution | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `external.here` | Settlements | Explain | Local Affairs | External settlement sovereignty (MineColonies/Millénaire) is explained read-only in Local Affairs -> Where am I?. Also directly runnable read-only via AudienceTaskRunner. |
| `external.pledge` | Settlements | Speak | Kingdom Hub | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `help.available` | Getting started | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `heraldry.colours` | Government | Speak | Kingdom Hub | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `jobs.accept` | Guilds and jobs | Speak | Work | Speak directly in Work -> Paid realm jobs (`job_accept`, exact job bound). |
| `jobs.claim` | Guilds and jobs | Speak | Work | Speak directly in Work -> Collect completed job rewards (`job_claim`). |
| `jobs.deliver` | Guilds and jobs | Speak | Work | Speak directly in Work -> Deliver supplies (`job_deliver`, or hands off to Quests if quest-owned). |
| `jobs.list` | Guilds and jobs | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `justice.bail` | Settlements | Speak | Justice | Speak directly in Justice -> Post bail (`justice_bail`). |
| `justice.surrender` | Settlements | Speak | Justice | Speak directly in Justice -> Lawful surrender (`justice_surrender`). |
| `kingdom.inspect` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `kingdom.list` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `market.buy` | Settlements | Speak | Treasury / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `market.price` | Settlements | Speak | Treasury / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `market.withdraw` | Settlements | Speak | Treasury / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.dissolve` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.found` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.lifecycle_inspect` | Organizations | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `organization.lifecycle_overview` | Organizations | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `organization.merge_consent` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.merge_finalize` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.merge_novate` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.merge_opt_out` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `organization.merge_propose` | Organizations | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.abdicate` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.agreement_draft` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Nonbinding drafts (`draft_create`, `draft_action`). |
| `politics.amend_offices` | Government | Speak | Politics | Speak directly via Politics -> Adopt local offices (`charter_amend`). |
| `politics.answer_offer` | Government | Speak | Politics | Speak directly via Politics -> I have come about an offer (`charter_offer_answer`). |
| `politics.appoint` | Government | Speak | Politics | Speak directly via Politics -> Would you serve? / Invite a player (`charter_appoint`). |
| `politics.appoint_regent` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.approve` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.bootstrap` | Government | Speak | Local Affairs / Politics | Speak directly in Could we form a government? (`found_government`). |
| `politics.decline` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.delegate` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.election_close` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.election_inspect` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.election_open` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.election_vote` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.end_regency` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.founding_status` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.honor` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.house` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.limited_assignment` | Government | Speak | Work | Speak directly via Local/Diplomacy introductions and Work -> Active local assignments (`limited_intro`, `assignment_resolve`). |
| `politics.name_successor` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.office_duty` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.petition_desk` | Government | Explain | Politics | Unified read-only petition desk across government charters, native councils and Living Realms courts. Also directly runnable read-only via AudienceTaskRunner. |
| `politics.petition_honor` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.petition_institution` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.petition_introduction` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Introduction petition (`diplomacy_intro_petition`). |
| `politics.propose` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Goal-based accord path (`diplomacy_propose`). |
| `politics.public_concerns` | Government | Speak | Local Affairs | Speak directly via Local Affairs -> Public concerns (`concern_raise`, `concern_sponsor`). |
| `politics.read_agreements` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.read_council` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.read_history` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.read_honors` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.read_institutions` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.read_overview` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.read_petitions` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `politics.recognize` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.reject` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.remove_office` | Government | Speak | Politics | Speak directly via Politics -> How is the post treating you? -> Relieve (`charter_dismiss`). |
| `politics.replace_office` | Government | Speak | Politics | Speak directly via Politics -> Replace incumbent / Transfer (`charter_replace`, `charter_transfer`). |
| `politics.resign_office` | Government | Speak | Politics | Speak directly via Politics -> Step down (`charter_resign`). |
| `politics.revalidate` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.review` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.revoke` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.revoke_honor` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.seat` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.sign` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Pending agreements (`diplomacy_sign`). |
| `politics.succeed` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.suspend_recognition` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.terminate` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.transfer_office` | Government | Speak | Politics | Speak directly via Politics -> How is the post treating you? -> Change your assignment (`charter_transfer`). |
| `politics.transition_rule` | Government | Speak | Politics | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.withdraw` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `politics.withdraw_offer` | Government | Speak | Politics | Speak directly via Politics -> Pending offers (`charter_offer_withdraw`). |
| `protection.contract` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `protection.exit` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `protection.fulfill` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `protection.inspect` | Protection | Explain | Diplomacy | Live read-only facts explained in Diplomacy (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `protection.overview` | Protection | Explain | Diplomacy | Live read-only facts explained in Diplomacy (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `protection.propose` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `protection.refuse` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `protection.request` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `protection.sign` | Protection | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.answer_offer` | Government | Speak | Politics | Speak directly in Politics -> Pending offers (`court_answer_offer`). |
| `realm.answer_trade` | Government | Speak | Treasury | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.pay_ransom` | Settlements | Speak | Justice | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.appoint_official` | Government | Speak | Politics | Speak directly in Politics for all 11 native court posts (`court_appoint`). |
| `realm.army_home` | Conflict | Speak | Defence | Speak directly in Defence -> Bring our people home (`realm_army_home`). |
| `realm.budget` | Settlements | Explain | Treasury | Live read-only facts explained in Treasury (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `realm.build` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.charter_end` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.charter_propose` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.charter_sign` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.clear_worksite` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.decide_petition` | Government | Speak | Politics | Speak directly in Politics -> Hear open requests (`petition_decide`). |
| `realm.dismiss_official` | Government | Speak | Politics | Speak directly in Politics with 3-day staffing hold (`court_dismiss`). |
| `realm.job` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.mark_worksite` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.muster` | Conflict | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.news` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `realm.order` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.overview` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `realm.petition` | Government | Speak | Politics | Speak directly in Politics -> Apply / File realm petition (`petition_file`). |
| `realm.preset` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `realm.release_staffing_hold` | Government | Speak | Politics | Speak directly in Politics -> Let the ruler choose (`court_release_hold`). |
| `realm.replace_official` | Government | Speak | Politics | Speak directly in Politics for atomic native court handover (`court_replace`). |
| `realm.resign_official` | Government | Speak | Politics | Speak directly in Politics -> Step down (`court_resign`). |
| `realm.withdraw_offer` | Government | Speak | Politics | Speak directly in Politics -> Pending offers (`court_withdraw_offer`). |
| `realm.withdraw_petition` | Government | Speak | Politics | Speak directly in Politics -> Withdraw petition (`petition_withdraw`). |
| `settlement.here` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `settlement.inspect` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `settlement.scan_here` | Settlements | Speak | Kingdom Hub | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `steward.briefing` | Government | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `steward.defer` | Government | Speak | Local Affairs | Speak directly via Local Affairs -> Give me the short version (`steward_defer`). |
| `steward.preferences` | Government | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `taxes.appeal` | Settlements | Speak | Treasury | Speak directly in Treasury -> Contest bill with factual grounds (`tax_appeal`). |
| `taxes.autopay` | Settlements | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `taxes.close` | Settlements | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `taxes.installments` | Settlements | Speak | Treasury | Speak directly in Treasury -> Arrange daily installments (`tax_installments`). |
| `taxes.pay` | Settlements | Speak | Treasury | Speak directly in Treasury -> Exact/partial bill payment (`tax_pay`). |
| `taxes.register` | Settlements | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `taxes.status` | Settlements | Explain | Treasury | Live read-only facts explained in Treasury (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `territory.here` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `territory.settlement` | Settlements | Explain | Local Affairs | Non-operator settlement homeland & border inspection (`AudienceAtlas` inspect target) without loading chunks. Also directly runnable read-only via AudienceTaskRunner. |
| `townstead.government` | Townstead villages | Explain | Local Affairs | Read-only Townstead local ownership status surfaced without overriding Townstead persona dialogue. Also directly runnable read-only via AudienceTaskRunner. |
| `townstead.life` | Townstead villages | Explain | Local Affairs | Read-only Townstead village life status; Townstead owns its own village/persona conversation flows. Also directly runnable read-only via AudienceTaskRunner. |
| `townstead.news` | Townstead villages | Explain | Local Affairs | Read-only Townstead news summary; Townstead owns its own village narrative. Also directly runnable read-only via AudienceTaskRunner. |
| `townstead.qualify` | Townstead villages | Explain | Work | Read-only Townstead career/guild qualification summary. Also directly runnable read-only via AudienceTaskRunner. |
| `townstead.work` | Townstead villages | Explain | Work | Read-only Townstead village work summary; Townstead owns its own villager work assignment UI. Also directly runnable read-only via AudienceTaskRunner. |
| `transfer.apply` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.cancel` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.confirm` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.consent` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.inspect` | Transfers | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `transfer.overview` | Transfers | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `transfer.propose` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.restore` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.revoke_destination` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `transfer.share_destination` | Transfers | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `villages.growth` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `villages.here` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `villages.join` | Living Villages | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `villages.open` | Living Villages | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `villages.quiet` | Living Villages | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `villages.realm` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `villages.settlement` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `villages.supply` | Living Villages | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.accord` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.accord_apply` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.accord_reject` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.accord_sign` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.bind_here` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.campaign_overview` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `warfare.campaigns` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `warfare.career` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.contract` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.declare` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.deployment_dismiss` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.deployment_recover` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.deployments` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `warfare.discharge` | Warfare | Speak | Defence | Speak directly in Defence -> Seek lawful discharge (`warfare_discharge`). |
| `warfare.drill` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.enlist` | Warfare | Speak | Defence | Speak directly in Defence -> Enlist in watch (`warfare_enlist`). |
| `warfare.answer_treaty` | Warfare | Speak | Diplomacy | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.declare_native_war` | Warfare | Speak | Diplomacy | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.disband_company` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.issue_demand` | Warfare | Speak | Diplomacy | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.launch_operation` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.propose_peace` | Warfare | Speak | Diplomacy | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.raise_company` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.recall_operation` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.here` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `warfare.inspect` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `warfare.map_here` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.muster` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.muster_nearby` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.realm_end` | Living Villages | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.realm_peace` | Living Villages | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.realm_reject` | Living Villages | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.realm_sign` | Living Villages | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.retry_campaign` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.return_equipment` | Warfare | Speak | Defence | Speak directly in Defence -> Return borrowed equipment (`warfare_return_equipment`). |
| `warfare.service_contract` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `warfare.withdraw` | Warfare | Speak | Defence | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `waystones.status` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). Also directly runnable read-only via AudienceTaskRunner. |
| `waystones.use_settlement_name` | Settlements | Speak | Politics / Work | In-dialogue reviewed workflow via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `world.encounters` | Exploration | Explain | Espionage | Live frontier encounter records in Espionage -> Frontier reconnaissance & routes (or Kingdom Hub detail view). Also directly runnable read-only via AudienceTaskRunner. |
| `world.resource` | Exploration | Speak | Espionage | In-dialogue frontier site access workflow in Espionage via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `world.route_start` | Exploration | Speak | Espionage | In-dialogue guided reconnaissance route workflow in Espionage via AudienceTaskRunner + TaskWorkflowService (zero mandatory GUI handoff in FULL mode). |
| `world.routes` | Exploration | Explain | Espionage | Live caravan & border route records in Espionage -> Frontier reconnaissance & routes (or Kingdom Hub detail view). Also directly runnable read-only via AudienceTaskRunner. |
| `world.sites` | Exploration | Explain | Espionage | Live scouted frontier site records in Espionage -> Frontier reconnaissance & routes (or Kingdom Hub detail view). Also directly runnable read-only via AudienceTaskRunner. |
