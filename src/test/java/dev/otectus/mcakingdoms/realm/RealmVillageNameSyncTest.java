package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.world.RealmService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealmVillageNameSyncTest {
    @Test
    void renameUpdatesNativeRealmAndStoresWithoutTouchingLegacyKingdomRealm() {
        UUID settlementId = new UUID(11, 22);
        UUID otherSettlementId = new UUID(11, 99);

        RealmState realms = new RealmState();
        Polity.Realm nativeRealm = new Polity.Realm();
        nativeRealm.id = new UUID(77, 1);
        nativeRealm.origin = Polity.Origin.NATIVE;
        nativeRealm.name = "Oakwood";
        nativeRealm.capital = settlementId;
        nativeRealm.settlements.add(settlementId);
        realms.realms.put(nativeRealm.id, nativeRealm);

        Polity.Realm legacyRealm = new Polity.Realm();
        legacyRealm.id = new UUID(77, 2);
        legacyRealm.origin = Polity.Origin.LEGACY_KINGDOM;
        legacyRealm.name = "Serenum Crown";
        legacyRealm.capital = otherSettlementId;
        legacyRealm.settlements.add(otherSettlementId);
        realms.realms.put(legacyRealm.id, legacyRealm);

        Economy.Store general = new Economy.Store();
        general.id = new UUID(88, 1);
        general.kind = Economy.StoreKind.GENERAL;
        general.settlement = settlementId;
        general.name = "Oakwood";
        realms.stores.put(general.id, general);

        Economy.Store treasury = new Economy.Store();
        treasury.id = new UUID(88, 2);
        treasury.kind = Economy.StoreKind.TREASURY;
        treasury.settlement = settlementId;
        treasury.name = "Oakwood";
        realms.stores.put(treasury.id, treasury);

        assertTrue(RealmService.syncSettlementRename(realms, settlementId, "Oakwood", "Highwatch"));
        assertEquals("Highwatch", realms.realms.get(nativeRealm.id).name);
        assertEquals("Serenum Crown", realms.realms.get(legacyRealm.id).name);
        assertEquals("Highwatch", realms.stores.get(general.id).name);
        assertEquals("Highwatch", realms.stores.get(treasury.id).name);
        assertFalse(RealmService.syncSettlementRename(realms, settlementId, "Oakwood", "Highwatch"));
    }
}
