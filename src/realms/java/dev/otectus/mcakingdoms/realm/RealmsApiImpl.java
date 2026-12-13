package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.api.realms.*;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Stores;
import dev.otectus.mcakingdoms.realm.world.CustodyService;
import dev.otectus.mcakingdoms.realm.world.RealmPetitions;
import dev.otectus.mcakingdoms.realm.world.RealmService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/** The {@link LivingRealms} implementation: snapshots of the realm records and the petition request through the owning service. */
final class RealmsApiImpl implements LivingRealms {
    private final MinecraftServer server;

    RealmsApiImpl(MinecraftServer server) {
        this.server = server;
    }

    RealmState state() {
        return RealmStore.get(server).read();
    }

    static RealmSnapshot snapshot(Polity.Realm r) {
        return new RealmSnapshot(r.id, r.name, r.culture, r.origin.name().toLowerCase(Locale.ROOT), r.legacyKingdom, r.capital, r.settlements, r.liege,
                r.legitimacy, r.warWeariness, r.revision);
    }

    static MajorEventView view(Conflict.MajorEvent e) {
        BlockPos c = BlockPos.of(e.center);
        return new MajorEventView(e.id, e.kind.name().toLowerCase(Locale.ROOT), e.status.name().toLowerCase(Locale.ROOT), e.parties, e.dimension,
                c.getX(), c.getY(), c.getZ(), e.admission == null ? null : e.admission.player, e.outcome);
    }

    @Override public List<RealmSnapshot> realms() { return state().realms.values().stream().map(RealmsApiImpl::snapshot).toList(); }
    @Override public Optional<RealmSnapshot> realm(UUID realm) { return Optional.ofNullable(state().realms.get(realm)).map(RealmsApiImpl::snapshot); }
    @Override public Optional<RealmSnapshot> realmOfSettlement(UUID settlement) { return RealmService.realmOf(server, settlement).map(RealmsApiImpl::snapshot); }
    @Override public Optional<MajorEventView> event(UUID event) { return Optional.ofNullable(state().events.get(event)).map(RealmsApiImpl::view); }
    @Override public List<MajorEventView> waitingEvents() {
        return state().events.values().stream().filter(e -> e.status == Conflict.EventStatus.WAITING).map(RealmsApiImpl::view).toList();
    }

    @Override public OperationStatus operation(UUID operation) {
        var pending = CustodyService.pending(server, operation);
        if (pending.isPresent()) return new OperationStatus(operation, OperationStatus.State.PENDING_ACKNOWLEDGEMENT, pending.get().toLowerCase(Locale.ROOT));
        RealmState s = state();
        var petition = s.petitions.get(operation);
        if (petition != null) return new OperationStatus(operation, switch (petition.status) {
            case GRANTED -> OperationStatus.State.COMMITTED;
            case REFUSED, WITHDRAWN -> OperationStatus.State.REJECTED;
            case OPEN -> OperationStatus.State.PENDING_ACKNOWLEDGEMENT;
        }, petition.reason);
        var travel = s.travel.values().stream().filter(t -> operation.equals(t.operation)).findFirst();
        if (travel.isPresent() && !travel.get().reason.isEmpty() && travel.get().reason.startsWith("arrival failed"))
            return new OperationStatus(operation, OperationStatus.State.RECOVERY_REQUIRED, travel.get().reason);
        for (var p : s.payments.values()) if (operation.equals(p.operation)) return new OperationStatus(operation, OperationStatus.State.COMMITTED, "payment");
        return new OperationStatus(operation, OperationStatus.State.UNKNOWN, "");
    }

    @Override public RequestResult petition(ServerPlayer player, UUID realm, String kind, String text) {
        Conflict.PetitionKind k;
        try { k = Conflict.PetitionKind.valueOf(kind.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException unknown) { return new RequestResult(null, OperationStatus.State.REJECTED, "realm.mcakingdoms.api.unknown_kind"); }
        try {
            var p = RealmStore.get(server).commit(server, "api-petition", s -> RealmPetitions.file(server, s, realm, player, k, text));
            return new RequestResult(p.id, switch (p.status) {
                case GRANTED -> OperationStatus.State.COMMITTED;
                case REFUSED, WITHDRAWN -> OperationStatus.State.REJECTED;
                case OPEN -> OperationStatus.State.PENDING_ACKNOWLEDGEMENT;
            }, p.reason);
        } catch (Stores.Refusal refusal) {
            return new RequestResult(null, OperationStatus.State.REJECTED, refusal.key);
        } catch (IllegalStateException unwritable) {
            return new RequestResult(null, OperationStatus.State.BLOCKED, "realm.mcakingdoms.store.read_only");
        }
    }
}
