package dev.otectus.mcakingdoms.compat.mca;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.mixin.mca.McaMixinPlugin;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies R1-R3 MCA Blueprint rank policy computation, revocation reset, strict local ownership per-field
 * governance, canonical multi-ref resolution on merged settlements, and ASM mixin target verification.
 */
class McaBlueprintRankTest {
    private static final ResourceLocation KINGDOM_ID = ResourceLocation.tryParse("mcakingdoms:madera");

    private static SettlementView settlement(UUID id, String name) {
        return (SettlementView) Proxy.newProxyInstance(
                SettlementView.class.getClassLoader(),
                new Class<?>[]{SettlementView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> id;
                    case "displayName" -> name;
                    case "kingdomId" -> KINGDOM_ID;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Politics.Definition def(String id, Politics.Permission... perms) {
        return new Politics.Definition(1, "office", id, List.of(), Set.of(perms), List.of(), Set.of(), 720000L, 1, false, "");
    }

    private static AuthorityResolver.Snapshot officialSnapshot(
            UUID settlementId, UUID holderId, UUID viewerId, String officeDefId, boolean isPlayer, boolean localScope) {
        SettlementView s = settlement(settlementId, "Oakridge");
        Map<String, Politics.Office> offices = new LinkedHashMap<>();
        String key = localScope ? officeDefId + "@" + settlementId : officeDefId;
        offices.put(key, new Politics.Office(
                officeDefId,
                def(officeDefId, Politics.Permission.RECOGNIZE),
                new Politics.Person(holderId, isPlayer ? Politics.Kind.PLAYER : Politics.Kind.NPC),
                localScope ? settlementId : null,
                holderId,
                100L));
        offices.put(GovernmentActionPolicy.LEADER, new Politics.Office(
                GovernmentActionPolicy.LEADER,
                def(GovernmentActionPolicy.LEADER, Politics.Permission.values()),
                new Politics.Person(UUID.randomUUID(), Politics.Kind.PLAYER),
                null,
                UUID.randomUUID(),
                100L));
        Politics.Government gov = new Politics.Government(
                KINGDOM_ID.toString(), settlementId, "mcakingdoms:charter",
                def("mcakingdoms:charter"), Politics.State.ACTIVE, offices, Map.of(), null, 5L);
        return AuthorityResolver.resolveFromData(
                s, gov, true, null, 200L, false, "", true, k -> true, id -> id, UUID::toString,
                OptionalRealmsHook.RealmsAuthoritySnapshot.disabled(),
                viewerId);
    }

    private static AuthorityResolver.Snapshot directSnapshot(
            UUID seat,
            AuthorityResolver.ActingRole role,
            boolean regent,
            long regencyExpiresAt,
            boolean externalOwner,
            boolean localAuth,
            boolean realmAuth) {
        return new AuthorityResolver.Snapshot(
                AuthorityResolver.ResolutionState.KNOWN,
                true,
                seat,
                "Oakridge",
                KINGDOM_ID,
                Politics.State.ACTIVE,
                false,
                seat,
                externalOwner,
                externalOwner ? "Mayor" : "",
                null,
                List.of(),
                regent,
                regent ? UUID.randomUUID() : null,
                regent ? "Regent" : "",
                regencyExpiresAt,
                role,
                localAuth,
                realmAuth,
                true,
                OptionalRealmsHook.RealmsAuthoritySnapshot.disabled());
    }

    @Test
    void officeProgressionHigherNativePreservationAndRevocationReset() {
        UUID seat = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        Map<String, McaRankPolicy.McaRank> officeMap = McaRankPolicy.parseOfficeMap(List.of(
                "mcakingdoms:leader=MONARCH",
                "mcakingdoms:marshal=NOBLE",
                "mcakingdoms:merchant=MERCHANT",
                "mcakingdoms:local_steward=NOBLE"));

        // Local merchant starts at earned PEASANT -> raised to MERCHANT by office
        var merchantAuth = officialSnapshot(seat, player, player, "mcakingdoms:merchant", true, true);
        var merchantDecision = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, merchantAuth, officeMap, true, true, false, 1L);
        assertEquals(McaRankPolicy.McaRank.MERCHANT, merchantDecision.effectiveRank());
        assertEquals(McaRankPolicy.McaRank.MERCHANT, merchantDecision.officeRank());
        assertTrue(merchantDecision.recognizedByOffice());

        // Sovereign -> raised to MONARCH, can edit MARRIAGE even under strict local ownership
        var kingAuth = directSnapshot(seat, AuthorityResolver.ActingRole.SOVEREIGN, false, 0L, false, true, true);
        var kingDecision = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, kingAuth, officeMap, true, true, false, 2L);
        assertEquals(McaRankPolicy.McaRank.MONARCH, kingDecision.effectiveRank());
        assertTrue(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.MARRIAGE, kingDecision, true, kingAuth));

        // Demotion/appointment to marshal -> floor is NOBLE (can edit POPULATION & TAXES, not MARRIAGE)
        var marshalAuth = officialSnapshot(seat, player, player, "mcakingdoms:marshal", true, false);
        var marshalDecision = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, marshalAuth, officeMap, true, true, false, 3L);
        assertEquals(McaRankPolicy.McaRank.NOBLE, marshalDecision.effectiveRank());
        assertTrue(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.TAXES, marshalDecision, true, marshalAuth));
        assertTrue(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.POPULATION, marshalDecision, true, marshalAuth));
        assertFalse(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.MARRIAGE, marshalDecision, true, marshalAuth));

        // Higher native rank (MAYOR) is never demoted below native earned rank when allowNativeHigher is true
        var nativeMayor = McaRankPolicy.compute(McaRankPolicy.McaRank.MAYOR, merchantAuth, officeMap, true, true, false, 4L);
        assertEquals(McaRankPolicy.McaRank.MAYOR, nativeMayor.effectiveRank());
        assertFalse(nativeMayor.recognizedByOffice());

        // Abdication / stranger / no authority resets immediately back to earned PEASANT
        var strangerAuth = officialSnapshot(seat, player, UUID.randomUUID(), "mcakingdoms:marshal", true, true);
        var reset = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, strangerAuth, officeMap, true, true, false, 5L);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, strangerAuth.state());
        assertNull(reset.officeRank());
        assertEquals(McaRankPolicy.McaRank.PEASANT, reset.effectiveRank());
        assertFalse(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.TAXES, reset, true, strangerAuth));
    }

    @Test
    void outlawSanctionRegencyAndStrictLocalOwnership() {
        UUID seat = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        Map<String, McaRankPolicy.McaRank> officeMap = Map.of("mcakingdoms:local_steward", McaRankPolicy.McaRank.NOBLE);
        var localSteward = officialSnapshot(seat, player, player, "mcakingdoms:local_steward", true, true);

        // Outlaw withholding blocks office floor AND rule edits
        var outlaw = McaRankPolicy.compute(McaRankPolicy.McaRank.OUTLAW, localSteward, officeMap, true, true, false, 1L);
        assertEquals(McaRankPolicy.McaRank.OUTLAW, outlaw.effectiveRank());
        assertNull(outlaw.officeRank());
        assertTrue(outlaw.withheldForOutlaw());
        assertFalse(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.TAXES, outlaw, false, localSteward));

        // Local sanction withholding keeps earned rank PEASANT
        var sanctioned = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, localSteward, officeMap, true, true, true, 1L);
        assertEquals(McaRankPolicy.McaRank.PEASANT, sanctioned.effectiveRank());
        assertNull(sanctioned.officeRank());
        assertTrue(sanctioned.withheldForSanction());

        // Active regency confers MAYOR + expiry, withheld when external local owner owns settlement
        var regentAuth = directSnapshot(seat, AuthorityResolver.ActingRole.REGENT, true, 9000L, false, true, true);
        var regentDecision = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, regentAuth, officeMap, true, true, false, 1L);
        assertEquals(McaRankPolicy.McaRank.MAYOR, regentDecision.effectiveRank());
        assertEquals(9000L, regentDecision.expiresAt());

        var externalRegentAuth = directSnapshot(seat, AuthorityResolver.ActingRole.REGENT, true, 9000L, true, true, true);
        var blockedRegent = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, externalRegentAuth, officeMap, true, true, false, 1L);
        assertNull(blockedRegent.officeRank());
        assertEquals(McaRankPolicy.McaRank.PEASANT, blockedRegent.effectiveRank());

        // NPC holder yields NO_AUTHORITY & no rank floor
        var npcOfficial = officialSnapshot(seat, player, player, "mcakingdoms:marshal", false, true);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, npcOfficial.state());
        var npcDecision = McaRankPolicy.compute(McaRankPolicy.McaRank.PEASANT, npcOfficial, officeMap, true, true, false, 1L);
        assertNull(npcDecision.officeRank());

        // strictLocalOwnership blocks stranger with native MONARCH from editing taxes/marriage unless disabled
        var stranger = officialSnapshot(seat, player, UUID.randomUUID(), "mcakingdoms:marshal", true, true);
        var nativeMonarchStranger = McaRankPolicy.compute(McaRankPolicy.McaRank.MONARCH, stranger, officeMap, true, true, false, 1L);
        assertEquals(McaRankPolicy.McaRank.MONARCH, nativeMonarchStranger.effectiveRank());
        assertFalse(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.TAXES, nativeMonarchStranger, true, stranger));
        assertTrue(McaRankPolicy.mayEditField(McaRankPolicy.RuleField.TAXES, nativeMonarchStranger, false, stranger));
    }

    @Test
    void resolveUniqueCanonicalMatchHandlesMergedRefsAndRejectsConflicts() {
        UUID canonicalA = UUID.randomUUID();
        UUID canonicalB = UUID.randomUUID();
        String ref1 = "minecraft:overworld#1";
        String ref2 = "minecraft:overworld#2";

        // Merged settlement holds two MCA village refs -> resolves both cleanly to canonicalA
        Map<UUID, Set<String>> merged = Map.of(canonicalA, Set.of(ref1, ref2));
        assertEquals(Optional.of(canonicalA),
                McaBlueprintRankService.resolveUniqueCanonicalMatch(Optional.of(canonicalA), merged, ref1));
        assertEquals(Optional.of(canonicalA),
                McaBlueprintRankService.resolveUniqueCanonicalMatch(Optional.empty(), merged, ref2));

        // Ambiguous claim across two canonical settlements rejects cleanly
        Map<UUID, Set<String>> conflicting = Map.of(canonicalA, Set.of(ref1), canonicalB, Set.of(ref1));
        assertEquals(Optional.empty(),
                McaBlueprintRankService.resolveUniqueCanonicalMatch(Optional.of(canonicalA), conflicting, ref1));

        // Direct pointer disagrees with unique scan owner -> rejects cleanly
        assertEquals(Optional.empty(),
                McaBlueprintRankService.resolveUniqueCanonicalMatch(Optional.of(canonicalB), Map.of(canonicalA, Set.of(ref1)), ref1));
    }

    @Test
    void mixinPluginBytecodeVerificationChecksMethodAndDescriptorWithoutClassInit() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "synthetic/mca/Target", null, "java/lang/Object", null);
        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "sendResponse", "(Ljava/lang/String;)V", null, null).visitEnd();
        cw.visitEnd();
        byte[] bytes = cw.toByteArray();

        ClassLoader loader = new ClassLoader(null) {
            @Override
            public InputStream getResourceAsStream(String name) {
                if ("synthetic/mca/Target.class".equals(name)) {
                    return new ByteArrayInputStream(bytes);
                }
                return null;
            }
        };

        assertTrue(McaMixinPlugin.verifyTargetMethod(loader, "synthetic/mca/Target", "sendResponse", "(Ljava/lang/String;)V"));
        assertFalse(McaMixinPlugin.verifyTargetMethod(loader, "synthetic/mca/Target", "sendResponse", "()V"));
        assertFalse(McaMixinPlugin.verifyTargetMethod(loader, "synthetic/mca/Target", "other", "(Ljava/lang/String;)V"));
        assertFalse(McaMixinPlugin.verifyTargetMethod(loader, "synthetic/mca/Missing", "sendResponse", "(Ljava/lang/String;)V"));
    }

    @Test
    void evaluationFingerprintIgnoresGlobalRevisionAndDetectsRankChanges() {
        UUID sid = UUID.randomUUID();
        var dim = new ResourceLocation("minecraft", "overworld");
        var auth = directSnapshot(sid, AuthorityResolver.ActingRole.SOVEREIGN, false, 0L, false, true, true);
        var d1 = new McaRankPolicy.Decision(McaRankPolicy.McaRank.PEASANT, McaRankPolicy.McaRank.MONARCH,
                McaRankPolicy.McaRank.MONARCH, "office", "mcakingdoms:leader", false, false, 0L, 1L);
        var d2 = new McaRankPolicy.Decision(McaRankPolicy.McaRank.PEASANT, McaRankPolicy.McaRank.MONARCH,
                McaRankPolicy.McaRank.MONARCH, "office", "mcakingdoms:leader", false, false, 0L, 999L);
        var d3 = new McaRankPolicy.Decision(McaRankPolicy.McaRank.PEASANT, McaRankPolicy.McaRank.NOBLE,
                McaRankPolicy.McaRank.NOBLE, "office", "mcakingdoms:marshal", false, false, 0L, 999L);

        var e1 = new McaBlueprintRankService.Evaluation(dim, 1, sid, "Oakridge", "kingdom.mcakingdoms.madera", d1, auth, 50, true, Set.of());
        var e2 = new McaBlueprintRankService.Evaluation(dim, 1, sid, "Oakridge", "kingdom.mcakingdoms.madera", d2, auth, 50, true, Set.of());
        var e3 = new McaBlueprintRankService.Evaluation(dim, 1, sid, "Oakridge", "kingdom.mcakingdoms.madera", d3, auth, 50, true, Set.of());

        assertEquals(e1.fingerprint(), e2.fingerprint(), "Unrelated global revision bumps must not change Blueprint fingerprint");
        assertNotEquals(e1.fingerprint(), e3.fingerprint(), "Effective rank change must change Blueprint fingerprint");
        assertFalse(McaBlueprintRankService.isSessionExpired(100L, 100L + McaBlueprintRankService.VIEWER_TTL_TICKS));
        assertTrue(McaBlueprintRankService.isSessionExpired(100L, 100L + McaBlueprintRankService.VIEWER_TTL_TICKS + 1L));
    }

    @Test
    void resolveUniqueIndexedMatchMatchesSingleOwnerAndRejectsAmbiguity() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertEquals(Optional.of(a), McaBlueprintRankService.resolveUniqueIndexedMatch(Optional.of(a), Set.of(a)));
        assertEquals(Optional.of(a), McaBlueprintRankService.resolveUniqueIndexedMatch(Optional.empty(), Set.of(a)));
        assertEquals(Optional.empty(), McaBlueprintRankService.resolveUniqueIndexedMatch(Optional.of(a), Set.of(a, b)));
        assertEquals(Optional.empty(), McaBlueprintRankService.resolveUniqueIndexedMatch(Optional.of(b), Set.of(a)));
    }

    @Test
    void filterSafeSetPassesMcaPacketFilterWhereImmutableSetFails() throws Exception {
        // Mirrors MCA 7.7.2+ PacketFilter for GetVillageResponse: allows HashSet, Map.Entry[], Object[], String;
        // rejects java.util.CollSer / ImmutableCollections$Set12 / SetN (Set.of()).
        java.io.ObjectInputFilter mcaPacketFilter = info -> {
            Class<?> cls = info.serialClass();
            if (cls == null) return java.io.ObjectInputFilter.Status.UNDECIDED;
            if (cls == HashSet.class || cls == Map.Entry[].class || cls == Object[].class || cls == String.class) {
                return java.io.ObjectInputFilter.Status.ALLOWED;
            }
            return java.io.ObjectInputFilter.Status.REJECTED;
        };

        Set<String> immutable = Set.of("task_a", "task_b");
        assertThrows(java.io.InvalidClassException.class, () -> roundTripWithFilter(immutable, mcaPacketFilter));

        Set<String> safe = McaAccess.toFilterSafeSet(immutable);
        assertEquals(HashSet.class, safe.getClass());
        Object deserialized = roundTripWithFilter(safe, mcaPacketFilter);
        assertEquals(immutable, deserialized);

        Set<String> emptySafe = McaAccess.toFilterSafeSet(Set.of());
        assertEquals(HashSet.class, emptySafe.getClass());
        assertEquals(Set.of(), roundTripWithFilter(emptySafe, mcaPacketFilter));
    }

    private static Object roundTripWithFilter(Object value, java.io.ObjectInputFilter filter) throws Exception {
        var baos = new java.io.ByteArrayOutputStream();
        try (var oos = new java.io.ObjectOutputStream(baos)) {
            oos.writeObject(value);
        }
        try (var ois = new java.io.ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            ois.setObjectInputFilter(filter);
            return ois.readObject();
        }
    }

    @Test
    void dualRootMcaMixinPluginSelectsOnlyInstalledRoot() {
        ClassLoader modernLoader = syntheticMcaLoader("forge/net/conczin/mca");
        assertTrue(McaMixinPlugin.shouldApplyForLoader(modernLoader, "dev.otectus.mcakingdoms.mixin.mca.McaGetVillageRequestMixin", true, true));
        assertTrue(McaMixinPlugin.shouldApplyForLoader(modernLoader, "dev.otectus.mcakingdoms.mixin.mca.McaSaveVillageMessageMixin", true, true));
        assertTrue(McaMixinPlugin.shouldApplyForLoader(modernLoader, "dev.otectus.mcakingdoms.mixin.mca.McaBlueprintScreenMixin", true, true));
        assertFalse(McaMixinPlugin.shouldApplyForLoader(modernLoader, "dev.otectus.mcakingdoms.mixin.mca.McaBlueprintScreenMixin", true, false));
        assertFalse(McaMixinPlugin.shouldApplyForLoader(modernLoader, "dev.otectus.mcakingdoms.mixin.mca.McaLegacyGetVillageRequestMixin", true, true));
        assertFalse(McaMixinPlugin.shouldApplyForLoader(modernLoader, "dev.otectus.mcakingdoms.mixin.mca.McaLegacyBlueprintScreenMixin", true, true));

        ClassLoader legacyLoader = syntheticMcaLoader("forge/net/mca");
        assertTrue(McaMixinPlugin.shouldApplyForLoader(legacyLoader, "dev.otectus.mcakingdoms.mixin.mca.McaLegacyGetVillageRequestMixin", true, true));
        assertTrue(McaMixinPlugin.shouldApplyForLoader(legacyLoader, "dev.otectus.mcakingdoms.mixin.mca.McaLegacySaveVillageMessageMixin", true, true));
        assertTrue(McaMixinPlugin.shouldApplyForLoader(legacyLoader, "dev.otectus.mcakingdoms.mixin.mca.McaLegacyBlueprintScreenMixin", true, true));
        assertFalse(McaMixinPlugin.shouldApplyForLoader(legacyLoader, "dev.otectus.mcakingdoms.mixin.mca.McaGetVillageRequestMixin", true, true));
        assertFalse(McaMixinPlugin.shouldApplyForLoader(legacyLoader, "dev.otectus.mcakingdoms.mixin.mca.McaBlueprintScreenMixin", true, true));
    }

    private static ClassLoader syntheticMcaLoader(String root) {
        Map<String, byte[]> classes = new HashMap<>();
        classes.put(root + "/network/c2s/GetVillageRequest.class",
                singleMethodClass(root + "/network/c2s/GetVillageRequest", "receive", "(Lnet/minecraft/server/level/ServerPlayer;)V"));
        classes.put(root + "/network/c2s/SaveVillageMessage.class",
                singleMethodClass(root + "/network/c2s/SaveVillageMessage", "receive", "(Lnet/minecraft/server/level/ServerPlayer;)V"));
        classes.put(root + "/client/gui/BlueprintScreen.class",
                singleMethodClass(root + "/client/gui/BlueprintScreen", "renderTasks", "(Lnet/minecraft/client/gui/GuiGraphics;)V"));
        return new ClassLoader(null) {
            @Override
            public java.net.URL getResource(String name) {
                if (!classes.containsKey(name)) return null;
                try {
                    return new java.net.URL("file:/" + name);
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            public InputStream getResourceAsStream(String name) {
                byte[] bytes = classes.get(name);
                return bytes == null ? null : new ByteArrayInputStream(bytes);
            }
        };
    }

    private static byte[] singleMethodClass(String internalName, String methodName, String desc) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cw.visitMethod(Opcodes.ACC_PUBLIC, methodName, desc, null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    public static final class UnreadableManagerStub {
        private final boolean unreadable;
        UnreadableManagerStub(boolean unreadable) { this.unreadable = unreadable; }
        public boolean hasUnreadableSavedData() { return unreadable; }
    }

    @Test
    void unreadableSavedDataGuardDetectsCorruptMcaVillageManager() throws Throwable {
        var mh = java.lang.invoke.MethodHandles.publicLookup()
                .unreflect(UnreadableManagerStub.class.getMethod("hasUnreadableSavedData"));
        assertTrue(McaAccess.checkUnreadableSavedData(new UnreadableManagerStub(true), mh));
        assertFalse(McaAccess.checkUnreadableSavedData(new UnreadableManagerStub(false), mh));
        assertFalse(McaAccess.checkUnreadableSavedData(new UnreadableManagerStub(true), null));
    }

    @Test
    void stagedUpstreamMca776JarMatchesMixinAndProbeBytecode() throws Exception {
        java.nio.file.Path jar = java.nio.file.Path.of(
                "/home/otectus/.gemini/antigravity-cli/brain/0d0dc4a2-ee77-4e7a-89b0-81db2567bfee/scratch/upstream-mca/jars/minecraft-comes-alive-7.7.6+1.20.1-universal.jar");
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(jar));
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{jar.toUri().toURL()}, null)) {
            assertTrue(McaMixinPlugin.shouldApplyForLoader(loader, "dev.otectus.mcakingdoms.mixin.mca.McaGetVillageRequestMixin", true, true));
            assertTrue(McaMixinPlugin.shouldApplyForLoader(loader, "dev.otectus.mcakingdoms.mixin.mca.McaSaveVillageMessageMixin", true, true));
            assertTrue(McaMixinPlugin.shouldApplyForLoader(loader, "dev.otectus.mcakingdoms.mixin.mca.McaBlueprintScreenMixin", true, true));
            assertFalse(McaMixinPlugin.shouldApplyForLoader(loader, "dev.otectus.mcakingdoms.mixin.mca.McaLegacyGetVillageRequestMixin", true, true));
            assertTrue(McaMixinPlugin.verifyTargetMethod(loader, "forge/net/conczin/mca/client/gui/BlueprintScreen", "setPage", "(Ljava/lang/String;)V"));
        }
    }

    @Test
    void blueprintSaveRejectedAndResyncedWhenPlayerLacksBlueprint() {
        var resynced = new java.util.concurrent.atomic.AtomicInteger();
        assertFalse(McaBlueprintRankService.allowBlueprintSave(false, resynced::incrementAndGet));
        assertEquals(1, resynced.get(), "Rejected save without Blueprint must resync client to saved village rules");

        assertTrue(McaBlueprintRankService.allowBlueprintSave(true, resynced::incrementAndGet));
        assertEquals(1, resynced.get(), "Authorized Blueprint save must not trigger rejection resync");
    }
}
