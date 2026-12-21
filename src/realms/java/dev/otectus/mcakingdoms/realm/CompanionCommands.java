package dev.otectus.mcakingdoms.realm;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.otectus.mcakingdoms.realm.model.Companions;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import dev.otectus.mcakingdoms.realm.world.RealmItems;
import dev.otectus.mcakingdoms.realm.world.RealmService;
import dev.otectus.mcakingdoms.realm.world.WorkerJobs;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * {@code /kingdoms realm workers ...}: realm production run by Villager Workers (assign, list, status, cancel). The
 * same checks apply as anywhere else: only a worker's owner lends it, only a realm official with store management
 * places it, and every refusal says why.
 */
public final class CompanionCommands {
    private CompanionCommands() {
    }

    interface Action { int run(CommandContext<CommandSourceStack> c) throws Exception; }

    static int guarded(CommandContext<CommandSourceStack> c, Action action) {
        try {
            return action.run(c);
        } catch (Stores.Refusal refused) {
            c.getSource().sendFailure(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args));
            return 0;
        } catch (Exception failure) {
            c.getSource().sendFailure(Component.literal(failure.getMessage() == null ? failure.toString() : failure.getMessage()));
            return 0;
        }
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var workers = Commands.literal("workers");
        workers.then(Commands.literal("assign").then(Commands.argument("chain", ResourceLocationArgument.id())
                .executes(c -> guarded(c, x -> assigned(x, WorkerJobs.assignNearby(x.getSource().getPlayerOrException(), ResourceLocationArgument.getId(x, "chain"), -1))))
                .then(Commands.argument("cycles", IntegerArgumentType.integer(1, 10_000))
                        .executes(c -> guarded(c, x -> assigned(x, WorkerJobs.assignNearby(x.getSource().getPlayerOrException(), ResourceLocationArgument.getId(x, "chain"),
                                IntegerArgumentType.getInteger(x, "cycles"))))))
                .then(Commands.argument("worker", UuidArgument.uuid()).then(Commands.argument("area", UuidArgument.uuid()).then(Commands.argument("storage", UuidArgument.uuid())
                        .executes(c -> guarded(c, x -> assigned(x, WorkerJobs.assign(x.getSource().getPlayerOrException(), UuidArgument.getUuid(x, "worker"),
                                UuidArgument.getUuid(x, "area"), UuidArgument.getUuid(x, "storage"), ResourceLocationArgument.getId(x, "chain"), -1)))))))));
        workers.then(Commands.literal("list").executes(c -> guarded(c, x -> {
            var player = x.getSource().getPlayerOrException();
            var server = x.getSource().getServer();
            var offices = RealmService.officeRealms(server, player.getUUID());
            List<Component> out = new ArrayList<>();
            for (var j : RealmService.state(server).workerJobs.values())
                if (player.getUUID().equals(j.owner) || offices.contains(j.realm) || x.getSource().hasPermission(2)) out.add(line(j));
            if (out.isEmpty()) out.add(Component.translatableWithFallback("realm.mcakingdoms.workers.none", "No realm worker jobs you can see."));
            return RealmCommands.lines(x.getSource(), out);
        })));
        workers.then(Commands.literal("status").then(Commands.argument("job", UuidArgument.uuid()).executes(c -> guarded(c, x -> {
            var j = WorkerJobs.query(x.getSource().getServer(), UuidArgument.getUuid(x, "job"))
                    .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.workers.no_job", "There is no such realm worker job."));
            List<Component> out = new ArrayList<>();
            out.add(line(j));
            out.add(Component.translatableWithFallback("realm.mcakingdoms.workers.collected", "Collected: %s", RealmItems.describe(j.collected)));
            out.add(Component.translatableWithFallback("realm.mcakingdoms.workers.supplied", "Supplied: %s", RealmItems.describe(j.supplied)));
            long pending = RealmService.state(x.getSource().getServer()).custodyTransfers.values().stream()
                    .filter(t -> j.id.equals(t.job) && t.state == Companions.TransferState.PENDING).count();
            out.add(Component.translatableWithFallback("realm.mcakingdoms.workers.transfers_waiting", "Transfers waiting for the next save: %s", pending));
            return RealmCommands.lines(x.getSource(), out);
        }))));
        workers.then(Commands.literal("cancel").then(Commands.argument("job", UuidArgument.uuid()).executes(c -> guarded(c, x -> {
            var j = WorkerJobs.cancel(x.getSource().getServer(), x.getSource().getPlayer(), UuidArgument.getUuid(x, "job"), "cancelled by " + x.getSource().getTextName());
            return RealmCommands.lines(x.getSource(), List.of(line(j)));
        }))));
        var recruits = Commands.literal("recruits");
        recruits.then(Commands.literal("lend").then(Commands.argument("army", UuidArgument.uuid()).executes(c -> guarded(c, x -> {
            int n = dev.otectus.mcakingdoms.realm.world.RecruitsRealms.lend(x.getSource().getPlayerOrException(), UuidArgument.getUuid(x, "army"));
            return RealmCommands.lines(x.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.recruits.lent",
                    "%s of your soldiers joined the realm army. They still follow your orders; the realm counts them in battle.", n)));
        }))));
        recruits.then(Commands.literal("recall").then(Commands.argument("army", UuidArgument.uuid()).executes(c -> guarded(c, x -> {
            int n = dev.otectus.mcakingdoms.realm.world.RecruitsRealms.recall(x.getSource().getPlayerOrException(), UuidArgument.getUuid(x, "army"));
            return RealmCommands.lines(x.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.recruits.recalled",
                    "%s of your soldiers left the realm army.", n)));
        }))));
        recruits.then(Commands.literal("hire").then(Commands.argument("army", UuidArgument.uuid()).then(Commands.argument("count", IntegerArgumentType.integer(0, 64))
                .executes(c -> guarded(c, x -> {
                    dev.otectus.mcakingdoms.realm.world.RecruitsRealms.want(x.getSource().getPlayerOrException(), UuidArgument.getUuid(x, "army"), IntegerArgumentType.getInteger(x, "count"));
                    return RealmCommands.lines(x.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.recruits.wanted",
                            "The army asks the Governor of its home settlement for %s soldier(s) at the next daily check.", IntegerArgumentType.getInteger(x, "count"))));
                })))));
        recruits.then(Commands.literal("fund").then(Commands.argument("claim", UuidArgument.uuid()).then(Commands.argument("amount", com.mojang.brigadier.arguments.LongArgumentType.longArg(1, 1_000_000))
                .executes(c -> guarded(c, x -> {
                    dev.otectus.mcakingdoms.realm.world.RecruitsRealms.fund(x.getSource().getPlayerOrException(), UuidArgument.getUuid(x, "claim"),
                            com.mojang.brigadier.arguments.LongArgumentType.getLong(x, "amount"));
                    return RealmCommands.lines(x.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.recruits.fund_queued",
                            "The money moves into the Governor's treasury the next time its chest is loaded.")));
                })))));
        recruits.then(Commands.literal("claims").executes(c -> guarded(c, x -> {
            List<Component> out = new ArrayList<>();
            for (var claim : RealmService.state(x.getSource().getServer()).governedClaims.values())
                out.add(Component.translatableWithFallback("command.mcakingdoms.realm.recruits.claim_line",
                        "%s %s %s%s, hired %s, funded %s, pending %s",
                        claim.claim.toString(), claim.name, claim.state,
                        claim.reason.isEmpty() ? "" : " (" + claim.reason + ")",
                        claim.hired, claim.funded, claim.fundPending));
            if (out.isEmpty()) out.add(Component.translatableWithFallback("realm.mcakingdoms.recruits.no_claims", "No Recruits claim is bound to a realm."));
            out.add(Component.literal(dev.otectus.mcakingdoms.realm.world.RecruitsRealms.status(x.getSource().getServer())));
            return RealmCommands.lines(x.getSource(), out);
        })));
        event.getDispatcher().register(Commands.literal("kingdoms").then(Commands.literal("realm").then(workers).then(recruits)));
    }

    static int assigned(CommandContext<CommandSourceStack> c, Companions.WorkerJob j) {
        return RealmCommands.lines(c.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.workers.assigned",
                "Your worker now runs %s for the realm (job %s). Keep the job's inputs flowing into the storage area; outputs are collected into the settlement's stores.",
                j.chain, j.id.toString())));
    }

    static Component line(Companions.WorkerJob j) {
        String cycles = j.cyclesWanted > 0 ? j.cyclesCredited + "/" + j.cyclesWanted : String.valueOf(j.cyclesCredited);
        return Component.translatableWithFallback("command.mcakingdoms.realm.workers.job_line",
                "%s %s %s%s, cycles %s, collected %s",
                j.id.toString(), j.chain, j.state.name(),
                j.reason.isEmpty() ? "" : " (" + j.reason + ")",
                cycles, Stack.totalCount(j.collected));
    }
}
