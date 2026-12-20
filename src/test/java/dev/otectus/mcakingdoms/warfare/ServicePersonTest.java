package dev.otectus.mcakingdoms.warfare;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ServicePersonTest {
    @Test void preServicePayloadKeepsRosterAndWorldOwnershipThroughSecondLoad() {
        var b = AlderfordFixture.create(2, 1, 100000);
        var old = WarfareStateData.encode(b.state());
        var json = JsonParser.parseString(old.getString("Payload")).getAsJsonObject();
        json.remove("servicePeople");
        old.putString("Payload", json.toString());
        var data = WarfareStateData.load(old);
        assertTrue(data.writable());
        var next = data.snapshot();
        assertTrue(next.servicePeople.isEmpty());
        assertEquals(b.state().soldiers, next.soldiers);
        assertEquals(b.state().companies, next.companies);
        UUID first = b.attackerSoldierIds().get(0), second = b.attackerSoldierIds().get(1);
        var live = new WarfareState.ServicePerson(UUID.randomUUID(), "", 4);
        next.servicePeople.put(first, live);
        next.servicePeople.put(second, new WarfareState.ServicePerson(UUID.randomUUID(), "{Health:18.0f}", 5));
        assertTrue(data.current().servicePeople.isEmpty());
        var loaded = WarfareStateData.load(WarfareStateData.encode(next));
        assertTrue(loaded.writable());
        assertEquals(next.servicePeople, loaded.snapshot().servicePeople);
        next.servicePeople.put(second, live);
        assertThrows(IllegalArgumentException.class, next::validate);
    }

    @Test void protectedAndServingAdultsReduceCapacityAndDrillsDoNotRestoreDepartures() {
        assertEquals(0, SupplyEngine.maxAdditionalResidentLeases(10, 3, 1));
        assertEquals(1, SupplyEngine.maxAdditionalResidentLeases(10, 2, 1));
        var b = AlderfordFixture.create(3, 1, 100000);
        var state = b.state();
        int i = 0;
        for (var status : List.of(ForceModel.SoldierStatus.DEAD, ForceModel.SoldierStatus.CAPTURED,
                ForceModel.SoldierStatus.DISCHARGED)) {
            var id = b.attackerSoldierIds().get(i++);
            state.soldiers.put(id, state.soldiers.get(id).withStatusAndMetrics(status, 40, 40, 10, 40, 0.4, "fixture"));
        }
        var before = state.snapshot();
        assertEquals(0, ServiceEngine.executeRepeatableDrill(state, b.alderfordCompanyId(),
                ServiceEngine.DrillKind.FORMATION_MANEUVER));
        assertEquals(before.soldiers, state.soldiers);
    }

    @Test void outfitsHaveValidBonesUvCoverageTierAndKingdomDetails() throws Exception {
        var dir = Path.of("src/main/resources/assets/mcakingdoms/textures/entity/warfare");
        var bones = Set.of("head", "body", "left_arm", "right_arm", "left_leg", "right_leg");
        int combinations = 0;
        for (var role : RoleCatalog.RoleFamily.values()) {
            var image = ImageIO.read(dir.resolve("role_" + role.key + ".png").toFile());
            assertEquals(128, image.getWidth());
            assertEquals(128, image.getHeight());
            var parts = JsonParser.parseString(Files.readString(dir.resolve(role.key + ".json"))).getAsJsonArray();
            for (var land : List.of("serenum","lunari","madera","anemosia","yew","shimaguni")) {
                int previous = 0;
                for (int tier = 1; tier <= 3; tier++) {
                    var selected = new HashSet<String>();
                    int count = 0, local = 0;
                    for (var element : parts) {
                        var p = element.getAsJsonArray();
                        if (p.get(11).getAsInt() > tier) continue;
                        String filter = p.get(12).getAsString();
                        if (land.equals(filter)) local++;
                        else if (!filter.isEmpty()) continue;
                        count++;
                        selected.add(p.get(0).getAsString());
                        int u = p.get(2).getAsInt(), v = p.get(3).getAsInt();
                        int w = p.get(7).getAsInt(), h = p.get(8).getAsInt(), depth = p.get(9).getAsInt();
                        assertTrue(u >= 0 && v >= 0 && u + 2*(w+depth) <= 128 && v + depth + h <= 128);
                        assertNotEquals(0, image.getRGB(u + depth, v + depth) >>> 24);
                    }
                    assertTrue(bones.containsAll(selected) && selected.contains("body"));
                    assertTrue(local > 0 && count > previous, role.key + " " + land + " " + tier);
                    previous = count;
                    combinations++;
                }
            }
        }
        assertEquals(162, combinations);
        assertEquals(RoleCatalog.RoleFamily.LOCAL_WATCH, RoleCatalog.familyOf("mcakingdoms:militia_spearman"));
        assertEquals(RoleCatalog.RoleFamily.LINE_GUARD, RoleCatalog.familyOf("mcakingdoms:levy_infantry"));
    }
}
