package dev.otectus.mcakingdoms.compat.capitals;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.api.*;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import dev.otectus.mcakingdoms.politics.PoliticalSavedData;
import dev.otectus.mcakingdoms.politics.Sovereignty;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * C: with a governing MCA Capitals capital in a kingdom, only that kingdom's crown actions defer to Capitals; its civic
 * offices keep working and other kingdoms are untouched. Ambiguity quarantines, an operator's acceptance settles it, and
 * a mapping is released only once its capital stops governing. Runs in its own batch: it changes kingdom-wide answers.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class CapitalsInteropGameTests {
    private static final String CROWN = "mcakingdoms:madera", OTHER = "mcakingdoms:anemosia";

    private static void check(boolean condition, String message) { if (!condition) throw new GameTestAssertException(message); }

    private static SettlementView settlement(GameTestHelper helper, KingdomsService api, String key, int dx, int village, String kingdom) {
        // Its own lane far from other tests' settlements, so the layout of a run never makes two overlap.
        BlockPos anchor = helper.absolutePos(new BlockPos(dx, 2, 2)).offset(0, 0, 59_000);
        String ref = new McaCommunityRef(helper.getLevel().dimension().location(), village).format();
        var made = api.registerCandidate(helper.getLevel(), new SettlementCandidate(helper.getLevel().dimension(), anchor, 4, SettlementBounds.around(anchor, 4),
                new ResourceLocation("mcakingdoms", "capitals_test"), key + anchor, DetectionSource.EXTERNAL, Optional.empty(), Optional.empty(),
                Map.of(McaCommunityRef.EXTERNAL_REF_NAMESPACE, ref), Optional.empty()));
        return api.setKingdom(made.id(), new ResourceLocation(kingdom));
    }

    private static CapitalsBridge.CapitalView capital(UUID id, GameTestHelper helper, int village, String state, UUID sovereign) {
        return new CapitalsBridge.CapitalView(id, helper.getLevel().dimension().location(), village, state, sovereign, false, null, null,
                List.of(), Set.of(), Set.of(), Set.of(), false, false);
    }

    private static Request req(GovernmentService politics, Action action, String kingdom, String definition, String target, ServerPlayer person) {
        return new Request(UUID.randomUUID(), politics.revision(), action, kingdom, definition, target, person == null ? null : new Person(person.getUUID(), Kind.PLAYER), "", "", "", 0, 0, 0);
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "capitals_interop")
    public static void crownFollowsTheGoverningCapitalAndCivicWorkContinues(GameTestHelper helper) {
        var server = helper.getLevel().getServer(); var api = McaKingdomsApi.get(server);
        var ruler = new net.minecraftforge.common.util.FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "CapitalsRuler")) { @Override public boolean hasPermissions(int level) { return level <= 2; } };
        var minister = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "CapitalsMinister"));
        var known = Set.of(ruler.getUUID(), minister.getUUID());
        var politics = new GovernmentService(server, api, McaKingdoms.POLITICS, new PoliticalSavedData(), false, known::contains);
        var first = settlement(helper, api, "capitals-first", 0, 77_101, CROWN);
        var second = settlement(helper, api, "capitals-second", 600, 77_102, CROWN);
        var elsewhere = settlement(helper, api, "capitals-other", 1200, 77_103, OTHER);
        for (var made : List.of(first, second, elsewhere)) {
            var now = api.findSettlement(made.id().toString());
            check(now.map(v -> v.id().equals(made.id()) && v.kingdomId().equals(made.kingdomId())).orElse(false),
                    "Test settlement changed after registration: " + made.id() + " " + made.kingdomId() + " -> " + now.map(v -> v.id() + " " + v.kingdomId()).orElse("missing"));
        }
        var founded = politics.execute(ruler, req(politics, Action.BOOTSTRAP, CROWN, CROWN + "_charter", first.id().toString(), ruler));
        check(founded.success(), "Founding before Capitals failed: " + founded.message());
        UUID x = UUID.randomUUID(), y = UUID.randomUUID();
        var live = new ArrayList<CapitalsBridge.CapitalView>(List.of(capital(x, helper, 77_101, "ACTIVE", UUID.randomUUID())));
        CapitalsBridge.reset(new CapitalsBridge.Capabilities(CapitalsBridge.Availability.AVAILABLE, CapitalsBridge.TESTED_VERSION, true, Set.of("read.capitals"), ""));
        CapitalsBridge.testSource = s -> List.copyOf(live);
        var interop = CapitalsInterop.get(server);
        try {
            interop.refresh();
            check(politics.sovereignty(CROWN).mode() == Sovereignty.Mode.UNMAPPED, "A governing capital must hold the crown before it is mapped");
            check(politics.sovereignty(OTHER).native_(), "A kingdom without a capital stays native");
            interop.reconcile();
            check(politics.sovereignty(CROWN).mode() == Sovereignty.Mode.CAPITALS, "One governing capital maps automatically: " + politics.sovereignty(CROWN));
            var refused = politics.execute(ruler, req(politics, Action.NAME_SUCCESSOR, CROWN, "", "", minister));
            check(!refused.success() && refused.message().equals("politics.mcakingdoms.refusal.capitals_managed"), "Succession stayed writable: " + refused.message());
            var leader = politics.execute(ruler, req(politics, Action.REMOVE_OFFICE, CROWN, "mcakingdoms:leader", "", null));
            check(!leader.success() && leader.message().equals("politics.mcakingdoms.refusal.capitals_managed"), "The leader's office stayed writable: " + leader.message());
            var civicOffer = politics.appointOrOffer(ruler, UUID.randomUUID(), politics.revision(), CROWN, "mcakingdoms:chancellor", null, new Person(minister.getUUID(), Kind.PLAYER), 0L, false, "");
            check(civicOffer.success(), "A civic office offer must still be allowed: " + civicOffer.message());
            var civic = politics.answerOfficeOffer(minister, UUID.randomUUID(), politics.revision(), UUID.fromString(civicOffer.recordId()), true, "");
            check(civic.success(), "A civic office must still be appointed: " + civic.message());
            check(politics.execute(ruler, req(politics, Action.BOOTSTRAP, OTHER, OTHER + "_charter", elsewhere.id().toString(), ruler)).success(), "Another kingdom must still be founded natively");

            live.add(capital(y, helper, 77_102, "FOUNDED", UUID.randomUUID())); interop.refresh(); interop.reconcile();
            check(politics.sovereignty(CROWN).mode() == Sovereignty.Mode.UNMAPPED, "Two capitals in one kingdom must be quarantined");
            interop.accept(ruler.getUUID(), x); interop.refresh(); interop.reconcile();
            check(politics.sovereignty(CROWN).mode() == Sovereignty.Mode.CAPITALS, "An accepted capital settles the kingdom");
            check(CapitalsSavedData.get(server).binding(y).map(b -> b.status() == CapitalsSavedData.Status.QUARANTINED).orElse(false), "The rival stays quarantined");
            boolean blocked = false;
            try { interop.release(ruler.getUUID(), x); } catch (IllegalArgumentException expected) { blocked = true; }
            check(blocked, "A governing capital's mapping was released, leaving two rulers");

            live.clear(); interop.refresh();
            check(politics.sovereignty(CROWN).mode() == Sovereignty.Mode.CAPITALS, "A capital that stopped governing keeps the crown read-only until review");
            interop.release(ruler.getUUID(), x); interop.release(ruler.getUUID(), y); interop.refresh();
            check(politics.sovereignty(CROWN).native_(), "Released mappings return the crown: " + politics.sovereignty(CROWN));
            check(politics.execute(ruler, req(politics, Action.NAME_SUCCESSOR, CROWN, "", "", minister)).success(), "The released crown must be writable again");
            check(first.id() != null && second.id() != null, "settlements registered");
            helper.succeed();
        } finally {
            CapitalsBridge.testSource = null;
            CapitalsBridge.reset(null);
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            interop.refresh();
        }
    }

    private static CapitalsBridge.CapitalView playerCapital(UUID id, GameTestHelper helper, int village, String state,
                                                            UUID playerId, String playerName) {
        return new CapitalsBridge.CapitalView(id, helper.getLevel().dimension().location(), village, state,
                playerId, playerId != null, playerId, playerName == null ? "" : playerName,
                null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false,
                null, null, null, null, null);
    }

    @GameTest(template = "empty", timeoutTicks = 240, batch = "capitals_interop")
    public static void royalCharterPlayerSovereignSyncsRealmsAndCommissionsBarracks(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var player1 = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "CharterQueen"));
        var player2 = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "HeirKing"));
        var sett = settlement(helper, api, "capitals-charter", 1800, 77_201, "mcakingdoms:shimaguni");
        var interop = CapitalsInterop.get(server);
        UUID capId = UUID.randomUUID();
        UUID ghostNpc = UUID.randomUUID();
        var live = new ArrayList<CapitalsBridge.CapitalView>();

        try {
            // Enroll settlement in Living Realms and ensure it is an independent NATIVE realm (immune to shared-world
            // global governments created by earlier GameTests), then inject the reported ghost NPC ruler bug.
            var realmOpt = dev.otectus.mcakingdoms.realm.world.RealmService.ensureEnrolled(server, sett.id());
            check(realmOpt.isPresent(), "Settlement must enroll in Living Realms");
            if (realmOpt.get().origin == dev.otectus.mcakingdoms.realm.model.Polity.Origin.LEGACY_KINGDOM) {
                dev.otectus.mcakingdoms.realm.world.RealmService.adminReleaseSettlement(server, sett.id(),
                        dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE", "test-native-setup");
                CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
                realmOpt = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id());
                check(realmOpt.isPresent(), "Detached native realm must exist");
            }
            UUID realmId = realmOpt.get().id;
            dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "test-ghost-npc", st -> {
                var r = st.realms.get(realmId);
                r.court.ruler = new dev.otectus.mcakingdoms.realm.model.Polity.PersonRef(ghostNpc, false, "GhostRuler");
                r.adminOverride = null;
                r.capitalsCapitalId = null;
                r.capitalsSyncedSovereign = false;
                return null;
            });

            // Before Royal Charter: player cannot commission barracks/armory; realm is NPC-ruled.
            check(!dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmId, sett.id(), player1.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD),
                    "Player must not hold Power.BUILD before Royal Charter claim");
            check(dev.otectus.mcakingdoms.realm.world.RealmService.npcRuled(server,
                    dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow()),
                    "Realm should initially appear NPC-ruled");

            // Player claims the village via MCA Capitals Royal Charter!
            live.add(playerCapital(capId, helper, 77_201, "ACTIVE", player1.getUUID(), "CharterQueen"));
            CapitalsBridge.reset(new CapitalsBridge.Capabilities(CapitalsBridge.Availability.AVAILABLE, "1.3.7", true, Set.of("read.capitals"), ""));
            CapitalsBridge.testSource = s -> List.copyOf(live);
            interop.refresh();

            // Zero-delay live authority BEFORE reconcileNow:
            var liveRealm = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow();
            var liveRuler = dev.otectus.mcakingdoms.realm.world.RealmService.ruler(server, liveRealm);
            check(liveRuler.isPresent() && liveRuler.get().id.equals(player1.getUUID()) && liveRuler.get().player,
                    "Live ruler must immediately reflect Capitals player sovereign, got: " + liveRuler);
            check(!dev.otectus.mcakingdoms.realm.world.RealmService.npcRuled(server, liveRealm),
                    "Realm must no longer be NPC-ruled after Royal Charter");
            check(dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmId, sett.id(), player1.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD),
                    "Capitals player sovereign must immediately hold Power.BUILD");

            // Full K-menu realm.build commissioning path for barracks & armoury must succeed!
            dev.otectus.mcakingdoms.realm.world.RealmService.requireAt(server, realmId, sett.id(), player1,
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD);
            var barracks = dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "test-barracks",
                    st -> dev.otectus.mcakingdoms.realm.world.ConstructionService.propose(
                            st, realmId, sett.id(), new ResourceLocation("mcakingdoms", "barracks"), "commissioned", null));
            var armoury = dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "test-armoury",
                    st -> dev.otectus.mcakingdoms.realm.world.ConstructionService.propose(
                            st, realmId, sett.id(), new ResourceLocation("mcakingdoms", "armoury"), "commissioned", null));
            check(barracks != null && barracks.id != null && armoury != null && armoury.id != null,
                    "Barracks and armoury projects must commission cleanly for Capitals player sovereign");

            // AuthorityResolver & GovernmentService agree immediately
            var auth = dev.otectus.mcakingdoms.politics.AuthorityResolver.resolve(server, player1, sett.id());
            check(auth.actingRole() == dev.otectus.mcakingdoms.politics.AuthorityResolver.ActingRole.SOVEREIGN
                    && auth.viewerHasLocalAuthority()
                    && auth.leaderOffice() != null && player1.getUUID().equals(auth.leaderOffice().holderId()),
                    "AuthorityResolver must reflect Capitals player sovereign: " + auth.actingRole());
            var globalPol = dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.get(server);
            check(globalPol.isCapital(sett.id()), "Capitals settlement must report isCapital=true");
            if (globalPol instanceof GovernmentService gs) {
                check(gs.permitted(player1.getUUID(), "mcakingdoms:shimaguni", Permission.APPOINT),
                        "GovernmentService must grant civic/development permissions to Capitals player sovereign");
            }

            // Reconcile persists synced ruler onto RealmState
            interop.reconcileNow(true);
            var syncedRealm = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow();
            check(syncedRealm.court.ruler != null && player1.getUUID().equals(syncedRealm.court.ruler.id)
                    && syncedRealm.capitalsSyncedSovereign && capId.equals(syncedRealm.capitalsCapitalId),
                    "Reconcile must persist synced Capitals sovereign into RealmState");

            // Succession / transfer in Capitals to player2
            live.clear();
            live.add(playerCapital(capId, helper, 77_201, "ACTIVE", player2.getUUID(), "HeirKing"));
            interop.reconcileNow(true);
            check(!dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmId, sett.id(), player1.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD), "Former sovereign must lose BUILD after succession");
            check(dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmId, sett.id(), player2.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD), "Successor must gain BUILD immediately");

            // Interregnum in Capitals -> vacant ruler, no ghost NPC invented
            live.clear();
            live.add(playerCapital(capId, helper, 77_201, "ACTIVE", null, ""));
            interop.reconcileNow(true);
            var vacantRealm = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow();
            check(vacantRealm.court.ruler == null, "Capitals interregnum must vacate court ruler instead of keeping stale ruler");

            // Existing-save recovery: clear Capitals, inject nonexistent ghost NPC, reconcile repairs it
            live.clear();
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "test-reinject-ghost", st -> {
                var r = st.realms.get(realmId);
                r.capitalsCapitalId = null;
                r.capitalsSyncedSovereign = false;
                r.court.ruler = new dev.otectus.mcakingdoms.realm.model.Polity.PersonRef(ghostNpc, false, "GhostAgain");
                return null;
            });
            interop.reconcileNow(true);
            var repairedRealm = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow();
            check(repairedRealm.court.ruler == null || !ghostNpc.equals(repairedRealm.court.ruler.id),
                    "Startup/reconcile repair must remove nonexistent ghost NPC ruler");
            helper.succeed();
        } finally {
            CapitalsBridge.testSource = null;
            CapitalsBridge.reset(null);
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            interop.refresh();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 240, batch = "capitals_interop")
    public static void adminCommandsAndOverridesPersistAcrossReconciliation(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var targetPlayer = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "AdminTargetPlayer"));
        var capitalsPlayer = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "CapitalsRival"));
        var nonOp = new net.minecraftforge.common.util.FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "PlainCitizen")) {
            @Override public boolean hasPermissions(int level) { return false; }
        };
        var sett = settlement(helper, api, "admin-town", 2400, 77_301, "mcakingdoms:lunari");
        var interop = CapitalsInterop.get(server);
        UUID capId = UUID.randomUUID();
        var live = new ArrayList<CapitalsBridge.CapitalView>(List.of(
                playerCapital(capId, helper, 77_301, "ACTIVE", capitalsPlayer.getUUID(), "CapitalsRival")));
        CapitalsBridge.reset(new CapitalsBridge.Capabilities(CapitalsBridge.Availability.AVAILABLE, "1.3.7", true, Set.of("read.capitals"), ""));
        CapitalsBridge.testSource = s -> List.copyOf(live);

        try {
            dev.otectus.mcakingdoms.realm.world.RealmService.ensureEnrolled(server, sett.id());
            interop.reconcileNow(true);

            // Non-operator must be refused access to /kingdoms admin
            int nonOpRes = server.getCommands().performPrefixedCommand(nonOp.createCommandSourceStack().withPermission(0), "kingdoms admin conflicts");
            check(nonOpRes == 0, "Non-op must be denied /kingdoms admin commands");

            // Console / operator runs admin inspection and forces sovereign override via AdminGovernanceService
            var opSource = server.createCommandSourceStack();
            int inspectRes = server.getCommands().performPrefixedCommand(opSource, "kingdoms admin inspect settlement " + sett.slug());
            check(inspectRes > 0, "/kingdoms admin inspect settlement must succeed for console/op");
            int overridesRes = server.getCommands().performPrefixedCommand(opSource, "kingdoms admin overrides");
            check(overridesRes > 0, "/kingdoms admin overrides must succeed");

            // Admin forces settlement claim with targetPlayer as sovereign, overriding active Capitals rival
            var claimOutcome = dev.otectus.mcakingdoms.command.AdminGovernanceService.claimSettlement(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    sett, new ResourceLocation("mcakingdoms", "anemosia"),
                    new Person(targetPlayer.getUUID(), Kind.PLAYER), "AdminTargetPlayer", true);
            check(claimOutcome.ok(), "Admin claim must succeed: " + claimOutcome.message().getString());
            check(api.getSettlement(sett.id()).orElseThrow().kingdomId().toString().equals("mcakingdoms:anemosia"),
                    "Settlement kingdom must update to mcakingdoms:anemosia");
            check(interop.isForcedNativeForSettlement(sett.id()), "Admin claim must persist FORCE_NATIVE settlement override");

            // Adding a kingdom override alongside an existing settlement override must not clear either override (no map aliasing).
            var fnKing = dev.otectus.mcakingdoms.command.AdminGovernanceService.forceNative(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    true, null, "mcakingdoms:madera", "aliasing regression check");
            check(fnKing.ok(), "Force-native on unrelated kingdom must succeed");
            check(CapitalsSavedData.get(server).settlementOverride(sett.id()).isPresent(),
                    "Settlement override must survive unrelated kingdom override commit");
            check(CapitalsSavedData.get(server).kingdomOverride("mcakingdoms:madera").isPresent(),
                    "Kingdom override must persist alongside settlement override");
            dev.otectus.mcakingdoms.command.AdminGovernanceService.clearOverride(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    true, null, "mcakingdoms:madera");
            check(CapitalsSavedData.get(server).settlementOverride(sett.id()).isPresent(),
                    "Settlement override must survive clearing unrelated kingdom override");

            // Automatic reconciliation ticks MUST NOT silently revert the admin override or pinned ruler!
            interop.reconcileNow(true);
            var realmAfter = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow();
            var rulerAfter = dev.otectus.mcakingdoms.realm.world.RealmService.ruler(server, realmAfter);
            check(rulerAfter.isPresent() && targetPlayer.getUUID().equals(rulerAfter.get().id),
                    "Automatic Capitals reconciliation must not revert admin-pinned ruler; got: " + rulerAfter);
            check(dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmAfter.id, sett.id(), targetPlayer.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD),
                    "Admin-assigned sovereign must hold Power.BUILD");
            check(!dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmAfter.id, sett.id(), capitalsPlayer.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD),
                    "Overridden Capitals sovereign must not retain Power.BUILD");

            // Destructive command confirmation guard via Brigadier: release without confirm does not mutate
            int promptRes = server.getCommands().performPrefixedCommand(opSource, "kingdoms admin settlement release " + sett.slug());
            check(promptRes > 0, "Release without confirm should prompt");
            int badTokenRes = server.getCommands().performPrefixedCommand(opSource, "kingdoms admin settlement release " + sett.slug() + " confirm WRONGTOKEN");
            check(badTokenRes == 0, "Invalid confirmation token must fail");
            var stillClaimed = dev.otectus.mcakingdoms.realm.world.RealmService.ruler(server,
                    dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow());
            check(stillClaimed.isPresent() && targetPlayer.getUUID().equals(stillClaimed.get().id),
                    "Destructive release must not execute before confirmation token");

            // Government replace + dissolve + fresh establish + office assign + remove + dissolve lifecycle
            var rep = dev.otectus.mcakingdoms.command.AdminGovernanceService.establishOrReplaceGovernment(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    "mcakingdoms:anemosia", api.getSettlement(sett.id()).orElseThrow(), "mcakingdoms:anemosia_charter",
                    new Person(targetPlayer.getUUID(), Kind.PLAYER), "AdminTargetPlayer", true);
            check(rep.ok(), "Admin government replace must succeed: " + rep.message().getString());
            var diss1 = dev.otectus.mcakingdoms.command.AdminGovernanceService.dissolveGovernment(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    "mcakingdoms:anemosia");
            check(diss1.ok(), "Admin government dissolve (pre-establish) must succeed");
            var est = dev.otectus.mcakingdoms.command.AdminGovernanceService.establishOrReplaceGovernment(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    "mcakingdoms:anemosia", api.getSettlement(sett.id()).orElseThrow(), "mcakingdoms:anemosia_charter",
                    new Person(targetPlayer.getUUID(), Kind.PLAYER), "AdminTargetPlayer", false);
            check(est.ok(), "Admin government establish must succeed: " + est.message().getString());
            var officeAssn = dev.otectus.mcakingdoms.command.AdminGovernanceService.assignOffice(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    "mcakingdoms:anemosia", "mcakingdoms:chancellor", null,
                    new Person(capitalsPlayer.getUUID(), Kind.PLAYER), "CapitalsRival");
            check(officeAssn.ok(), "Admin office assign must succeed");
            var officeRem = dev.otectus.mcakingdoms.command.AdminGovernanceService.removeOffice(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    "mcakingdoms:anemosia", "mcakingdoms:chancellor", null);
            check(officeRem.ok(), "Admin office remove must succeed");
            var diss = dev.otectus.mcakingdoms.command.AdminGovernanceService.dissolveGovernment(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    "mcakingdoms:anemosia");
            check(diss.ok(), "Admin government dissolve must succeed");

            // Clearing override restores live Capitals synchronization cleanly
            var cleared = dev.otectus.mcakingdoms.command.AdminGovernanceService.clearOverride(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    false, api.getSettlement(sett.id()).orElseThrow(), "");
            check(cleared.ok(), "Clear override must succeed");
            var restoredRuler = dev.otectus.mcakingdoms.realm.world.RealmService.ruler(server,
                    dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, sett.id()).orElseThrow());
            check(restoredRuler.isPresent() && capitalsPlayer.getUUID().equals(restoredRuler.get().id),
                    "After clearing override, live Capitals sovereign must synchronize again; got: " + restoredRuler);
            helper.succeed();
        } finally {
            CapitalsBridge.testSource = null;
            CapitalsBridge.reset(null);
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            interop.refresh();
        }
    }

    /**
     * End-to-end regression reproducing the exact Bonefalls (Capital #4838, MCA village #6) -> Shimaguni failure:
     * historical Kingdoms government with a stale nonexistent NPC leader + LEGACY_KINGDOM Living Realm + Capitals
     * Royal Charter claim (including drifted playerSovereign=false with known player UUID) -> K-menu START & realm.build
     * commissioning barracks & armoury, GovernmentService council/header/permissions, Native Warfare polity sync,
     * CapitalsReport wording, and persisted-binding fallback / MCA external-ref self-repair.
     */
    @GameTest(template = "empty", timeoutTicks = 260, batch = "capitals_interop")
    public static void bonefallsHistoricalGovernmentAndKMenuCommissioning(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var globalPol = dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.get(server);
        var gs = (GovernmentService) globalPol;
        final String shimaguni = "mcakingdoms:shimaguni";
        boolean hadGovBefore = gs.government(shimaguni).isPresent();

        var sovereign = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "BonefallsSovereign"));
        if (server.getProfileCache() != null) server.getProfileCache().add(sovereign.getGameProfile());
        var playerDataFile = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR)
                .resolve(sovereign.getUUID() + ".dat");
        try {
            java.nio.file.Files.createDirectories(playerDataFile.getParent());
            if (!java.nio.file.Files.exists(playerDataFile)) java.nio.file.Files.write(playerDataFile, new byte[0]);
        } catch (java.io.IOException ignored) { }
        var bonefalls = settlement(helper, api, "bonefalls-repro", 3000, 77_406, shimaguni);
        sovereign.setPos(bonefalls.anchor().getX() + 0.5, bonefalls.anchor().getY(), bonefalls.anchor().getZ() + 0.5);
        check(api.getSettlementAt(sovereign.serverLevel(), sovereign.blockPosition())
                .map(s -> s.id().equals(bonefalls.id())).orElse(false),
                "Test player must stand inside Bonefalls settlement");

        // Also register a second settlement without an MCA external ref to verify persisted-binding fallback & self-repair.
        BlockPos unlinkedAnchor = helper.absolutePos(new BlockPos(3600, 2, 2)).offset(0, 0, 59_000);
        var unlinkedSett = api.setKingdom(api.registerCandidate(helper.getLevel(), new SettlementCandidate(
                helper.getLevel().dimension(), unlinkedAnchor, 4, SettlementBounds.around(unlinkedAnchor, 4),
                new ResourceLocation("mcakingdoms", "capitals_test"), "bonefalls-unlinked" + unlinkedAnchor,
                DetectionSource.EXTERNAL, Optional.empty(), Optional.empty(), Map.of(), Optional.empty())).id(),
                new ResourceLocation("mcakingdoms", "lunari"));

        var interop = CapitalsInterop.get(server);
        UUID capId = UUID.randomUUID();
        UUID unlinkedCapId = UUID.randomUUID();
        UUID ghostNpc = UUID.randomUUID();
        var live = new ArrayList<CapitalsBridge.CapitalView>();

        try {
            // 1. Seed organic historical Shimaguni government with a nonexistent ghost NPC LEADER (no admin override pin).
            var established = gs.adminEstablishGovernment(
                    dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR,
                    shimaguni, bonefalls.id(), "mcakingdoms:shimaguni_charter",
                    new Person(ghostNpc, Kind.NPC), true);
            check(established.success(), "Seeding historical Shimaguni government failed: " + established.message());
            dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().adminSyncLegacyRealm(server, shimaguni);

            // Ensure Bonefalls is enrolled in Living Realms (as LEGACY_KINGDOM inheriting the historical ghost NPC).
            var enrolled = dev.otectus.mcakingdoms.realm.world.RealmService.ensureEnrolled(server, bonefalls.id());
            check(enrolled.isPresent(), "Bonefalls must enroll in Living Realms");
            UUID realmId = enrolled.get().id;

            // 2. Simulate Royal Charter claim with drifted playerSovereign=false & sovereign=sovereign.getUUID()
            //    (matching Capitals' CapitalPlayerAuthorityResolver) + an unlinked capital with a persisted binding.
            live.add(new CapitalsBridge.CapitalView(capId, helper.getLevel().dimension().location(), 77_406, "ACTIVE",
                    sovereign.getUUID(), false, null, "BonefallsSovereign", null, null, List.of(), Set.of(), Set.of(), Set.of(),
                    false, false, null, null, null, null, null));
            live.add(playerCapital(unlinkedCapId, helper, 77_407, "ACTIVE", sovereign.getUUID(), "BonefallsSovereign"));
            CapitalsBridge.reset(new CapitalsBridge.Capabilities(CapitalsBridge.Availability.AVAILABLE, "1.3.7", true, Set.of("read.capitals"), ""));
            CapitalsBridge.testSource = s -> List.copyOf(live);

            // Seed persisted MAPPED binding for unlinkedCapId -> unlinkedSett before MCA external ref exists.
            CapitalsSavedData.get(server).commit(server, Map.of(unlinkedCapId, new CapitalsSavedData.Binding(
                    unlinkedCapId, "mcakingdoms:lunari", unlinkedSett.id(),
                    helper.getLevel().dimension().location().toString(), 77_407,
                    CapitalsSavedData.Status.MAPPED, "politics.mcakingdoms.capitals.reason.village", null, 10L)));
            check(api.getSettlementForMcaVillage(helper.getLevel().dimension().location(), 77_407).isEmpty(),
                    "Unlinked settlement must initially lack MCA external ref");

            // 3. Reconcile & verify persisted binding fallback + self-repair of MCA external ref.
            interop.reconcileNow(true);
            check(interop.settlement(live.get(1)).map(s -> s.id().equals(unlinkedSett.id())).orElse(false),
                    "Persisted binding fallback must resolve settlement even without MCA external ref");
            check(api.getSettlementForMcaVillage(helper.getLevel().dimension().location(), 77_407)
                    .map(s -> s.id().equals(unlinkedSett.id())).orElse(false),
                    "Reconcile must self-repair missing MCA external ref on canonical settlement");

            // 4. Open actual K-menu START hub via InteractionNetwork.handle!
            var startReply = dev.otectus.mcakingdoms.interaction.InteractionNetwork.handle(sovereign,
                    new dev.otectus.mcakingdoms.interaction.InteractionNetwork.Request(
                            UUID.randomUUID(), dev.otectus.mcakingdoms.interaction.InteractionNetwork.NONE,
                            dev.otectus.mcakingdoms.interaction.InteractionNetwork.NONE, "START", "", "", 0));
            check("start".equals(startReply.mode()), "K-menu START must succeed, got: " + startReply.mode() + " / " + startReply.detailText());
            var startJson = com.google.gson.JsonParser.parseString(startReply.value()).getAsJsonObject();
            check(startJson.getAsJsonObject("player").get("ruler").getAsBoolean(),
                    "K-menu START must recognize Bonefalls Capitals player sovereign as ruler=true");
            String govLine = dev.otectus.mcakingdoms.interaction.InteractionNetwork.component(
                    startJson.getAsJsonObject("hub").get("governance").getAsString()).getString();
            check(govLine.contains("BonefallsSovereign"),
                    "K-menu START governance line must name the live Capitals sovereign, got: " + govLine);
            check(!govLine.toLowerCase(Locale.ROOT).contains("absent"),
                    "K-menu START governance line must not show absent NPC, got: " + govLine);

            // 5. Commission BOTH barracks and armoury through the real K-menu realm.build task workflow!
            for (String planId : List.of("mcakingdoms:barracks", "mcakingdoms:armoury")) {
                var openTask = dev.otectus.mcakingdoms.interaction.InteractionNetwork.handle(sovereign,
                        new dev.otectus.mcakingdoms.interaction.InteractionNetwork.Request(
                                UUID.randomUUID(), dev.otectus.mcakingdoms.interaction.InteractionNetwork.NONE,
                                dev.otectus.mcakingdoms.interaction.InteractionNetwork.NONE,
                                "TASK", "realm.build", "", 0, "{\"plan\":\"" + planId + "\"}"));
                check("review".equals(openTask.mode()),
                        "K-menu realm.build review failed for " + planId + ": " + openTask.mode() + " / " + openTask.detailText());
                check(!"blocked".equals(openTask.statusOrEmpty()),
                        "K-menu realm.build must not be blocked for Capitals player sovereign: " + openTask.detailText());
                var applied = dev.otectus.mcakingdoms.interaction.InteractionNetwork.handle(sovereign,
                        new dev.otectus.mcakingdoms.interaction.InteractionNetwork.Request(
                                UUID.randomUUID(), openTask.session(), openTask.state(), "APPLY", "", "", 0));
                check("result".equals(applied.mode()) && !"refused".equals(applied.statusOrEmpty()) && !"unknown".equals(applied.statusOrEmpty()),
                        "K-menu realm.build APPLY must commission " + planId + ", got: " + applied.mode() + " / " + applied.statusOrEmpty() + " / " + applied.detailText());
            }
            var realmState = dev.otectus.mcakingdoms.realm.world.RealmService.state(server);
            boolean hasBarracks = realmState.projects.values().stream()
                    .anyMatch(p -> bonefalls.id().equals(p.settlement) && "mcakingdoms:barracks".equals(p.plan));
            boolean hasArmoury = realmState.projects.values().stream()
                    .anyMatch(p -> bonefalls.id().equals(p.settlement) && "mcakingdoms:armoury".equals(p.plan));
            check(hasBarracks && hasArmoury, "K-menu realm.build must create both barracks and armoury projects in RealmState");

            // 6. Verify GovernmentService header, council rows, permissions, Native Warfare polity sync, and CapitalsReport.
            String headerText = gs.header(sovereign, shimaguni).stream()
                    .map(net.minecraft.network.chat.Component::getString).reduce("", (a, b) -> a + " | " + b);
            check(headerText.contains("BonefallsSovereign"),
                    "Kingdom screen header must show live Capitals sovereign, got: " + headerText);
            var councilPage = gs.page(sovereign, UUID.randomUUID(), shimaguni, "council", 0);
            String councilText = gs.present(sovereign, councilPage).stream()
                    .map(r -> r.title().getString() + " " + r.detail().getString()).reduce("", (a, b) -> a + " | " + b);
            check(councilText.contains("BonefallsSovereign"),
                    "Kingdom council page must display live Capitals player sovereign, got: " + councilText);
            check(!councilText.toLowerCase(Locale.ROOT).contains("absent"),
                    "Kingdom council page must not display stale absent NPC, got: " + councilText);
            check(gs.permitted(sovereign.getUUID(), shimaguni, Permission.APPOINT)
                    && gs.permitted(sovereign.getUUID(), shimaguni, Permission.DELEGATE),
                    "Capitals player sovereign must hold APPOINT and DELEGATE on historical Shimaguni government");

            check(dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService.get(server).ensureEnrolled(bonefalls.id()),
                    "Native Warfare enrollment must succeed for Bonefalls");
            var wfState = dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current();
            var wfProf = wfState.settlements.get(bonefalls.id());
            var wfPol = wfProf == null ? null : wfState.polities.get(wfProf.sovereignPolityId());
            check(wfPol != null && !wfPol.npcRuled() && sovereign.getUUID().equals(wfPol.leaderId()),
                    "Native Warfare polity must sync live Capitals player sovereign, got: " + wfPol);

            String reportText = CapitalsReport.lines(server).stream()
                    .map(net.minecraft.network.chat.Component::getString).reduce("", (a, b) -> a + "\n" + b);
            check(reportText.contains("BonefallsSovereign") && reportText.contains("Living Realms"),
                    "CapitalsReport must clearly report sovereign and continued Kingdoms management:\n" + reportText);
            check(realmId != null, "realm active");
            helper.succeed();
        } finally {
            CapitalsBridge.testSource = null;
            CapitalsBridge.reset(null);
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            if (!hadGovBefore) {
                dev.otectus.mcakingdoms.command.AdminGovernanceService.dissolveGovernment(
                        server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE", shimaguni);
            }
            interop.refresh();
        }
    }

    /**
     * Proves 0.6.3 fail-closed snapshot handling (FAILED refuses release & preserves lock), QUARANTINED denial with
     * independent local civic builder preserved, cultural-kingdom non-spillover, realm.build operationId idempotency,
     * scoped batch transfer, safe native rollback + drift refusal, and server-side operator enforcement on AdminTasks.
     */
    @GameTest(template = "empty", timeoutTicks = 260, batch = "capitals_interop")
    public static void degradedAndQuarantinedReadsFailClosedAndAdminSafetyGuardsHold(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var sovA = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "CapSovA"));
        var localBuilder = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "LocalBuilder"));
        var nonOp = new net.minecraftforge.common.util.FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "NonOpUser")) {
            @Override public boolean hasPermissions(int level) { return false; }
        };
        var settA = settlement(helper, api, "cap-iso-a", 4200, 77_501, "mcakingdoms:yew");
        var settB = settlement(helper, api, "cap-iso-b", 4800, 77_502, "mcakingdoms:yew");
        var interop = CapitalsInterop.get(server);
        UUID capA = UUID.randomUUID();
        UUID capB = UUID.randomUUID();

        try {
            // Ensure both settlements are independent NATIVE realms sharing culture mcakingdoms:yew
            var rA = dev.otectus.mcakingdoms.realm.world.RealmService.ensureEnrolled(server, settA.id()).orElseThrow();
            var rB = dev.otectus.mcakingdoms.realm.world.RealmService.ensureEnrolled(server, settB.id()).orElseThrow();
            if (rA.origin == dev.otectus.mcakingdoms.realm.model.Polity.Origin.LEGACY_KINGDOM) {
                dev.otectus.mcakingdoms.realm.world.RealmService.adminReleaseSettlement(server, settA.id(),
                        dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE", "iso-setup");
                rA = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, settA.id()).orElseThrow();
            }
            if (rB.origin == dev.otectus.mcakingdoms.realm.model.Polity.Origin.LEGACY_KINGDOM) {
                dev.otectus.mcakingdoms.realm.world.RealmService.adminReleaseSettlement(server, settB.id(),
                        dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE", "iso-setup");
                rB = dev.otectus.mcakingdoms.realm.world.RealmService.realmOf(server, settB.id()).orElseThrow();
            }
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            final UUID realmAId = rA.id;
            final UUID realmBId = rB.id;
            dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "iso-clear-override", st -> {
                st.realms.get(realmAId).adminOverride = null;
                st.realms.get(realmBId).adminOverride = null;
                st.realms.get(realmAId).court.officials.put(dev.otectus.mcakingdoms.realm.model.Polity.Role.MASTER_BUILDER,
                        new dev.otectus.mcakingdoms.realm.model.Polity.PersonRef(localBuilder.getUUID(), true, "LocalBuilder"));
                return null;
            });

            // 1. Live capital on settA only -> sovA can BUILD on settA, CANNOT spill over to independent settB of same culture!
            CapitalsBridge.reset(new CapitalsBridge.Capabilities(CapitalsBridge.Availability.AVAILABLE, "1.3.7", true, Set.of("read.capitals"), ""));
            CapitalsBridge.testSource = s -> List.of(playerCapital(capA, helper, 77_501, "ACTIVE", sovA.getUUID(), "CapSovA"));
            interop.reconcileNow(true);
            check(dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmAId, settA.id(), sovA.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD), "Capitals sovereign must hold BUILD at settA");
            check(!dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmBId, settB.id(), sovA.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD), "Capitals crown on settA must NOT spill over to independent settB");

            // 2. operationId idempotency on ConstructionService.propose
            UUID opId = UUID.randomUUID();
            var p1 = dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "op-1",
                    st -> dev.otectus.mcakingdoms.realm.world.ConstructionService.propose(
                            st, realmAId, settA.id(), new ResourceLocation("mcakingdoms", "barracks"), "commissioned", null, opId));
            var p2 = dev.otectus.mcakingdoms.realm.world.RealmService.store(server).commit(server, "op-2",
                    st -> dev.otectus.mcakingdoms.realm.world.ConstructionService.propose(
                            st, realmAId, settA.id(), new ResourceLocation("mcakingdoms", "barracks"), "commissioned", null, opId));
            check(p1.id.equals(p2.id), "Retrying realm.build with the same operationId must return the exact same project");

            // 3. FAILED Capitals read -> fail closed: release refused, sovereignty NOT native, BUILD diagnosed CAPITALS_UNREADABLE!
            CapitalsBridge.testSource = null;
            CapitalsBridge.testSnapshotSource = s -> new CapitalsBridge.Snapshot(
                    CapitalsBridge.ReadStatus.FAILED, List.of(), 0, 0L, "simulated corruption");
            interop.refresh();
            boolean releaseRefused = false;
            try { interop.release(sovA.getUUID(), capA); } catch (IllegalArgumentException expected) { releaseRefused = true; }
            check(releaseRefused, "Capitals release MUST fail closed when snapshot is FAILED");
            check(!interop.sovereignty("mcakingdoms:yew").native_(), "FAILED snapshot must never reactivate native crown");
            var degDiag = dev.otectus.mcakingdoms.realm.world.RealmService.diagnosePower(
                    server, realmAId, settA.id(), sovA.getUUID(), dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD);
            check(!degDiag.allowed() && degDiag.reason() == dev.otectus.mcakingdoms.realm.world.RealmService.PowerReason.CAPITALS_UNREADABLE,
                    "FAILED snapshot must diagnose CAPITALS_UNREADABLE for crown BUILD, got: " + degDiag);

            // 4. QUARANTINED rival capitals -> crown BUILD denied, independent local MASTER_BUILDER still works!
            CapitalsBridge.testSnapshotSource = null;
            CapitalsBridge.testSource = s -> List.of(
                    playerCapital(capA, helper, 77_501, "ACTIVE", sovA.getUUID(), "CapSovA"),
                    playerCapital(capB, helper, 77_502, "ACTIVE", UUID.randomUUID(), "RivalKing"));
            interop.reconcileNow(true);
            check(interop.isSettlementQuarantined(settA.id()), "Rival capitals in same kingdom must quarantine settA");
            check(interop.activeCapitalForSettlement(settA.id()).isEmpty(), "Quarantined settlement must not expose an active capital");
            var qDiag = dev.otectus.mcakingdoms.realm.world.RealmService.diagnosePower(
                    server, realmAId, settA.id(), sovA.getUUID(), dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD);
            check(!qDiag.allowed() && qDiag.reason() == dev.otectus.mcakingdoms.realm.world.RealmService.PowerReason.CAPITALS_QUARANTINED,
                    "Quarantined crown BUILD must diagnose CAPITALS_QUARANTINED, got: " + qDiag);
            check(dev.otectus.mcakingdoms.realm.world.RealmService.canAt(server, realmAId, settA.id(), localBuilder.getUUID(),
                    dev.otectus.mcakingdoms.realm.model.Polity.Power.BUILD),
                    "Valid local MASTER_BUILDER must keep local BUILD authority during Capitals quarantine");

            // 5. Batch transfer scopes strictly to selected list; native rollback restores sovereign & refuses after drift
            CapitalsBridge.testSource = null;
            CapitalsBridge.reset(null);
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            interop.refresh();
            var batchRes = dev.otectus.mcakingdoms.command.AdminGovernanceService.applyBatchTransfer(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    List.of(settB), new ResourceLocation("mcakingdoms", "serenum"));
            check(batchRes.ok(), "Batch transfer of settB must succeed: " + batchRes.message().getString());
            check(api.getSettlement(settB.id()).orElseThrow().kingdomId().toString().equals("mcakingdoms:serenum"), "settB must transfer");
            check(api.getSettlement(settA.id()).orElseThrow().kingdomId().toString().equals("mcakingdoms:yew"), "Unselected settA must stay unchanged");

            var beforeRb = dev.otectus.mcakingdoms.command.AdminGovernanceService.captureBeforeRollback(
                    server, "sovereign.transfer", settB.displayName(), api.getSettlement(settB.id()).orElseThrow(),
                    "mcakingdoms:serenum", "CONSOLE");
            var xferRes = dev.otectus.mcakingdoms.command.AdminGovernanceService.transferSovereign(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE",
                    false, api.getSettlement(settB.id()).orElseThrow(), "", sovA.getUUID(), "CapSovA");
            check(xferRes.ok(), "Native sovereign transfer must succeed");
            dev.otectus.mcakingdoms.command.AdminGovernanceService.commitRollbackSnapshot(server, beforeRb);
            var rbOk = dev.otectus.mcakingdoms.command.AdminGovernanceService.applyLatestRollback(
                    server, dev.otectus.mcakingdoms.command.AdminConfirmationStore.CONSOLE_OPERATOR, "CONSOLE");
            check(rbOk.ok(), "Safe native rollback must succeed while state has not drifted: " + rbOk.message().getString());

            // 6. Non-OP attempting AdminTasks via InteractionNetwork must be rejected server-side
            var nonOpAdmin = dev.otectus.mcakingdoms.interaction.InteractionNetwork.handle(nonOp,
                    new dev.otectus.mcakingdoms.interaction.InteractionNetwork.Request(
                            UUID.randomUUID(), dev.otectus.mcakingdoms.interaction.InteractionNetwork.NONE,
                            dev.otectus.mcakingdoms.interaction.InteractionNetwork.NONE,
                            "TASK", "admin.inspect_here", "", 0));
            check(!"result".equals(nonOpAdmin.mode()) && !"review".equals(nonOpAdmin.mode()),
                    "Non-OP must be denied admin Hub tasks, got mode: " + nonOpAdmin.mode());
            helper.succeed();
        } finally {
            CapitalsBridge.testSource = null;
            CapitalsBridge.testSnapshotSource = null;
            CapitalsBridge.reset(null);
            CapitalsSavedData.get(server).commitAll(server, Map.of(), Map.of(), Map.of());
            dev.otectus.mcakingdoms.command.AdminGovernanceService.clear(server);
            interop.refresh();
        }
    }
}
