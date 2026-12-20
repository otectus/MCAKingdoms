# Conversational Governance ActionRegistry Coverage Matrix (0.6.0)

Verified against initialized `ActionRegistry.all()` by `ConversationalTaskMatrixTest` on both Forge 1.20.1 and NeoForge 1.21.1.

- **Total registered tasks:** 316 (254 non-operator player tasks + 62 operator/administrative tasks).
- **Breakdown of 254 non-operator tasks:** **44 Speak** · **63 Explain** · **144 Handoff** · **3 Excluded**.
- **Operator tasks (62):** Retained exclusively in Kingdom Hub / `/kingdoms` administrative commands (`TaskMeta.Audience.OPERATOR`, never projected to non-operators).

## Non-Operator Task Classification

| Task ID | Group | Mode | Tab / Entry | Notes & Ownership |
| --- | --- | --- | --- | --- |
| `citizen.move_residence` | Settlements | Speak | Local Affairs | Speak directly in Local Affairs -> Could I live here? (`residence_move`). |
| `citizen.register_residence` | Settlements | Speak | Local Affairs | Speak directly in Local Affairs -> Could I live here? (`residence_register`). |
| `citizen.residence_status` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `civic.appoint` | Guilds and service | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `civic.chapters` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). |
| `civic.charter` | Guilds and service | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `civic.commissions` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_commissions`). |
| `civic.dismiss` | Guilds and service | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `civic.explain` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). |
| `civic.hospitality` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_hospitality`). |
| `civic.institutions` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). |
| `civic.introduction` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_introduction`). |
| `civic.join` | Guilds and service | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `civic.leave` | Guilds and service | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `civic.qualify` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). |
| `civic.replace_contact` | Guilds and service | Speak | Work | Speak directly with verified chapter contact (`civic_replace_contact`). |
| `civic.status` | Guilds and service | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). |
| `civic.workshop` | Guilds and service | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `covert.abort` | Conflict | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `covert.act` | Conflict | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `covert.plan` | Conflict | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `covert.scout` | Conflict | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `development.approve` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.cancel` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.contribute` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.opt_in` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.opt_out` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.pause` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.propose` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.protect_home` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.read` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `development.refunds` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.repair` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.resume` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.rollback` | Settlements | Handoff | Local Affairs | Construction survey, plot protection, or rollback controls; handed off to exact Kingdom Hub task with return path. |
| `development.status` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `documents.browse` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `documents.inspect` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `documents.recover` | Government | Handoff | Politics | Physical blank charter & Seal Press verification; handed off to exact task preserving inventory/block custody. |
| `documents.revoke` | Government | Handoff | Politics | Physical blank charter & Seal Press verification; handed off to exact task preserving inventory/block custody. |
| `documents.seal` | Government | Handoff | Politics | Physical blank charter & Seal Press verification; handed off to exact task preserving inventory/block custody. |
| `drama.consent` | World events | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `drama.execute` | World events | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `drama.exit` | World events | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `drama.inspect` | World events | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `drama.negotiate` | World events | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `drama.overview` | World events | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `drama.propose` | World events | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `drama.recover` | World events | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `dynasty.answer` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.answer_title` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.claim` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.confirm` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.court` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.decide` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.grant_title` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.law` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.renounce` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.resign_title` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.review` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.revoke_title` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `dynasty.withdraw` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `economy.designate` | Settlements | Handoff | Treasury / Work | Physical storehouse, stall, purse, or multi-stack price grid; explained in dialogue and handed off to owning specialist screen. |
| `economy.fund_purse` | Settlements | Handoff | Treasury / Work | Physical storehouse, stall, purse, or multi-stack price grid; explained in dialogue and handed off to owning specialist screen. |
| `economy.withdraw` | Settlements | Handoff | Treasury / Work | Physical storehouse, stall, purse, or multi-stack price grid; explained in dialogue and handed off to owning specialist screen. |
| `evolution.contract` | Evolution | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `evolution.contribute` | Evolution | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `evolution.digest` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `evolution.family` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `evolution.inspect` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `evolution.overview` | Evolution | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `evolution.release` | Evolution | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `evolution.resolve` | Evolution | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `evolution.retry` | Evolution | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `evolution.withdraw` | Evolution | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `external.here` | Settlements | Explain | Local Affairs | External settlement sovereignty (MineColonies/Millénaire) is explained read-only in Local Affairs -> Where am I?. |
| `external.pledge` | Settlements | Excluded | Kingdom Hub | Deliberately excluded from villager dialogue: pledging an external mod settlement requires verified external-mod ownership outside MCA villagers. |
| `help.available` | Getting started | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `heraldry.colours` | Government | Excluded | Kingdom Hub | Deliberately excluded from villager dialogue: visual heraldry colour customization belongs in the Heraldry/Book UI. |
| `jobs.accept` | Guilds and jobs | Speak | Work | Speak directly in Work -> Paid realm jobs (`job_accept`, exact job bound). |
| `jobs.claim` | Guilds and jobs | Speak | Work | Speak directly in Work -> Collect completed job rewards (`job_claim`). |
| `jobs.deliver` | Guilds and jobs | Speak | Work | Speak directly in Work -> Deliver supplies (`job_deliver`, or hands off to Quests if quest-owned). |
| `jobs.list` | Guilds and jobs | Explain | Work | Live read-only facts explained in Work (or Kingdom Hub detail view when browsing full archives). |
| `justice.bail` | Settlements | Speak | Justice | Speak directly in Justice -> Post bail (`justice_bail`). |
| `justice.surrender` | Settlements | Speak | Justice | Speak directly in Justice -> Lawful surrender (`justice_surrender`). |
| `kingdom.inspect` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `kingdom.list` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `market.buy` | Settlements | Handoff | Treasury / Work | Physical storehouse, stall, purse, or multi-stack price grid; explained in dialogue and handed off to owning specialist screen. |
| `market.price` | Settlements | Handoff | Treasury / Work | Physical storehouse, stall, purse, or multi-stack price grid; explained in dialogue and handed off to owning specialist screen. |
| `market.withdraw` | Settlements | Handoff | Treasury / Work | Physical storehouse, stall, purse, or multi-stack price grid; explained in dialogue and handed off to owning specialist screen. |
| `organization.dissolve` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `organization.found` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `organization.lifecycle_inspect` | Organizations | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `organization.lifecycle_overview` | Organizations | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `organization.merge_consent` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `organization.merge_finalize` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `organization.merge_novate` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `organization.merge_opt_out` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `organization.merge_propose` | Organizations | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.abdicate` | Government | Handoff | Politics | Crown abdication stays on the dedicated succession review screen (§3.3 / §6.1). |
| `politics.agreement_draft` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Nonbinding drafts (`draft_create`, `draft_action`). |
| `politics.amend_offices` | Government | Speak | Politics | Speak directly via Politics -> Adopt local offices (`charter_amend`). |
| `politics.answer_offer` | Government | Speak | Politics | Speak directly via Politics -> I have come about an offer (`charter_offer_answer`). |
| `politics.appoint` | Government | Speak | Politics | Speak directly via Politics -> Would you serve? / Invite a player (`charter_appoint`). |
| `politics.appoint_regent` | Government | Handoff | Politics | Regency appointment stays on the dedicated constitutional transition task (§3.3 / §6.1). |
| `politics.approve` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.bootstrap` | Government | Speak | Local Affairs / Politics | Speak directly in Could we form a government? (`found_government`). |
| `politics.decline` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.delegate` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.election_close` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `politics.election_inspect` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.election_open` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `politics.election_vote` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `politics.end_regency` | Government | Handoff | Politics | Ending a regency stays on the dedicated constitutional transition task (§3.3 / §6.1). |
| `politics.founding_status` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.honor` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.house` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `politics.limited_assignment` | Government | Speak | Work | Speak directly via Local/Diplomacy introductions and Work -> Active local assignments (`limited_intro`, `assignment_resolve`). |
| `politics.name_successor` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.office_duty` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.petition_honor` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.petition_institution` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.petition_introduction` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Introduction petition (`diplomacy_intro_petition`). |
| `politics.propose` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Goal-based accord path (`diplomacy_propose`). |
| `politics.public_concerns` | Government | Speak | Local Affairs | Speak directly via Local Affairs -> Public concerns (`concern_raise`, `concern_sponsor`). |
| `politics.read_agreements` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.read_council` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.read_history` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.read_honors` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.read_institutions` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.read_overview` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.read_petitions` | Government | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `politics.recognize` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.reject` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.remove_office` | Government | Speak | Politics | Speak directly via Politics -> How is the post treating you? -> Relieve (`charter_dismiss`). |
| `politics.replace_office` | Government | Speak | Politics | Speak directly via Politics -> Replace incumbent / Transfer (`charter_replace`, `charter_transfer`). |
| `politics.resign_office` | Government | Speak | Politics | Speak directly via Politics -> Step down (`charter_resign`). |
| `politics.revalidate` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.review` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.revoke` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.revoke_honor` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.seat` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `politics.sign` | Government | Speak | Diplomacy | Speak directly via Diplomacy -> Pending agreements (`diplomacy_sign`). |
| `politics.succeed` | Government | Handoff | Politics | Crown succession confirmation stays on the dedicated succession workflow (§3.3 / §6.1). |
| `politics.suspend_recognition` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.terminate` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.transfer_office` | Government | Speak | Politics | Speak directly via Politics -> How is the post treating you? -> Change your assignment (`charter_transfer`). |
| `politics.transition_rule` | Government | Handoff | Politics | Succession, regency, multi-candidate election setup, or ceremonial title workflow; handed off to exact reviewed task. |
| `politics.withdraw` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `politics.withdraw_offer` | Government | Speak | Politics | Speak directly via Politics -> Pending offers (`charter_offer_withdraw`). |
| `protection.contract` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `protection.exit` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `protection.fulfill` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `protection.inspect` | Protection | Explain | Diplomacy | Live read-only facts explained in Diplomacy (or Kingdom Hub detail view when browsing full archives). |
| `protection.overview` | Protection | Explain | Diplomacy | Live read-only facts explained in Diplomacy (or Kingdom Hub detail view when browsing full archives). |
| `protection.propose` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `protection.refuse` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `protection.request` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `protection.sign` | Protection | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.answer_offer` | Government | Speak | Politics | Speak directly in Politics -> Pending offers (`court_answer_offer`). |
| `realm.appoint_official` | Government | Speak | Politics | Speak directly in Politics for all 11 native court posts (`court_appoint`). |
| `realm.army_home` | Conflict | Speak | Defence | Speak directly in Defence -> Bring our people home (`realm_army_home`). |
| `realm.budget` | Settlements | Explain | Treasury | Live read-only facts explained in Treasury (or Kingdom Hub detail view when browsing full archives). |
| `realm.build` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.charter_end` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.charter_propose` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.charter_sign` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.decide_petition` | Government | Speak | Politics | Speak directly in Politics -> Hear open requests (`petition_decide`). |
| `realm.dismiss_official` | Government | Speak | Politics | Speak directly in Politics with 3-day staffing hold (`court_dismiss`). |
| `realm.job` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.muster` | Conflict | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `realm.news` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `realm.order` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.overview` | Settlements | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `realm.petition` | Government | Speak | Politics | Speak directly in Politics -> Apply / File realm petition (`petition_file`). |
| `realm.preset` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `realm.release_staffing_hold` | Government | Speak | Politics | Speak directly in Politics -> Let the ruler choose (`court_release_hold`). |
| `realm.replace_official` | Government | Speak | Politics | Speak directly in Politics for atomic native court handover (`court_replace`). |
| `realm.resign_official` | Government | Speak | Politics | Speak directly in Politics -> Step down (`court_resign`). |
| `realm.withdraw_offer` | Government | Speak | Politics | Speak directly in Politics -> Pending offers (`court_withdraw_offer`). |
| `realm.withdraw_petition` | Government | Speak | Politics | Speak directly in Politics -> Withdraw petition (`petition_withdraw`). |
| `settlement.here` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `settlement.inspect` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `settlement.scan_here` | Settlements | Excluded | Kingdom Hub | Deliberately excluded from villager dialogue: manual chunk/POI discovery utility belongs in Kingdom Hub. |
| `steward.briefing` | Government | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `steward.defer` | Government | Speak | Local Affairs | Speak directly via Local Affairs -> Give me the short version (`steward_defer`). |
| `steward.preferences` | Government | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `taxes.appeal` | Settlements | Speak | Treasury | Speak directly in Treasury -> Contest bill with factual grounds (`tax_appeal`). |
| `taxes.autopay` | Settlements | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `taxes.close` | Settlements | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `taxes.installments` | Settlements | Speak | Treasury | Speak directly in Treasury -> Arrange daily installments (`tax_installments`). |
| `taxes.pay` | Settlements | Speak | Treasury | Speak directly in Treasury -> Exact/partial bill payment (`tax_pay`). |
| `taxes.register` | Settlements | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `taxes.status` | Settlements | Explain | Treasury | Live read-only facts explained in Treasury (or Kingdom Hub detail view when browsing full archives). |
| `territory.here` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `townstead.government` | Townstead villages | Explain | Local Affairs | Read-only Townstead local ownership status surfaced without overriding Townstead persona dialogue. |
| `townstead.life` | Townstead villages | Explain | Local Affairs | Read-only Townstead village life status; Townstead owns its own village/persona conversation flows. |
| `townstead.news` | Townstead villages | Explain | Local Affairs | Read-only Townstead news summary; Townstead owns its own village narrative. |
| `townstead.qualify` | Townstead villages | Explain | Work | Read-only Townstead career/guild qualification summary. |
| `townstead.work` | Townstead villages | Explain | Work | Read-only Townstead village work summary; Townstead owns its own villager work assignment UI. |
| `transfer.apply` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.cancel` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.confirm` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.consent` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.inspect` | Transfers | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `transfer.overview` | Transfers | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `transfer.propose` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.restore` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.revoke_destination` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `transfer.share_destination` | Transfers | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `villages.growth` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `villages.here` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `villages.join` | Living Villages | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `villages.open` | Living Villages | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `villages.quiet` | Living Villages | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `villages.realm` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `villages.settlement` | Living Villages | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `villages.supply` | Living Villages | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `warfare.accord` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.accord_apply` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.accord_reject` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.accord_sign` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.bind_here` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.campaign_overview` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). |
| `warfare.campaigns` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). |
| `warfare.career` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.contract` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.declare` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.deployment_dismiss` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.deployment_recover` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.deployments` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). |
| `warfare.discharge` | Warfare | Speak | Defence | Speak directly in Defence -> Seek lawful discharge (`warfare_discharge`). |
| `warfare.drill` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.enlist` | Warfare | Speak | Defence | Speak directly in Defence -> Enlist in watch (`warfare_enlist`). |
| `warfare.here` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). |
| `warfare.inspect` | Warfare | Explain | Defence | Live read-only facts explained in Defence (or Kingdom Hub detail view when browsing full archives). |
| `warfare.map_here` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.muster` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.muster_nearby` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.realm_end` | Living Villages | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.realm_peace` | Living Villages | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.realm_reject` | Living Villages | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.realm_sign` | Living Villages | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.retry_campaign` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.return_equipment` | Warfare | Speak | Defence | Speak directly in Defence -> Return borrowed equipment (`warfare_return_equipment`). |
| `warfare.service_contract` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `warfare.withdraw` | Warfare | Handoff | Defence | Tactical orders, covert operations, or field deployments; explained in Defence and handed off to War Room / exact task with parent return. |
| `waystones.status` | Settlements | Explain | Local Affairs | Live read-only facts explained in Local Affairs (or Kingdom Hub detail view when browsing full archives). |
| `waystones.use_settlement_name` | Settlements | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `world.encounters` | Exploration | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `world.resource` | Exploration | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `world.route_start` | Exploration | Handoff | Politics / Work | Contextual specialist form handoff via ClientDynamicAudienceState.openKingdomsSpecialist with parent InteractScreen return. |
| `world.routes` | Exploration | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
| `world.sites` | Exploration | Explain | Politics | Live read-only facts explained in Politics (or Kingdom Hub detail view when browsing full archives). |
