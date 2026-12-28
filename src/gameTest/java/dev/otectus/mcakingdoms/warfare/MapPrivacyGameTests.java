package dev.otectus.mcakingdoms.warfare;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * T-03 (SPEC-02 / NW-02): verifies that a non-member requesting another polity's war map
 * receives no private intelligence, while an affiliated officer can view their own polity.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class MapPrivacyGameTests {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new GameTestAssertException(msg);
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "warfare")
    public static void t03_outsiderCannotInspectEnemyWarMap(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        WarfareStateData data = WarfareStateData.get(server);
        WarfareState next = data.snapshot();

        UUID secretPolity = UUID.randomUUID();
        UUID secretSeat = UUID.randomUUID();
        UUID leaderId = UUID.randomUUID();
        FakePlayer outsider = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "OutsiderSpy"));
        FakePlayer officer = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "PolityOfficer"));

        next.polities.put(secretPolity, new PolityModel.Polity(
                secretPolity, "SecretRealm", PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT,
                "mcakingdoms:madera", "", secretSeat, Set.of(secretSeat), leaderId, "Ruler", false,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), next.clock.simTick(), 1L));
        UUID grantId = UUID.randomUUID();
        next.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                grantId, officer.getUUID(), leaderId, secretPolity, AuthorityRules.Role.MARSHAL,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.MARSHAL),
                Set.of(), Set.of(), -1L, next.clock.simTick(), -1L, next.revision, false, 0L, ""));
        next.revision++;
        data.commit(server, next);

        var outsiderNull = FieldCommandNetwork.buildViewerMapSnapshot(outsider, null, false);
        var outsiderSpoof = FieldCommandNetwork.buildViewerMapSnapshot(outsider, secretPolity, false);
        check(outsiderSpoof.viewerPolityId() == null, "Outsider must not receive spoofed polity ID");
        check(outsiderNull.equals(outsiderSpoof), "Outsider must receive identical map whether preferredPolityId is null or crafted");

        var officerView = FieldCommandNetwork.buildViewerMapSnapshot(officer, secretPolity, false);
        check(secretPolity.equals(officerView.viewerPolityId()), "Affiliated officer must be able to view their own polity map");
        helper.succeed();
    }
}
