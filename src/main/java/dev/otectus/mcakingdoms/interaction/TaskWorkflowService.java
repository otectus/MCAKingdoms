package dev.otectus.mcakingdoms.interaction;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Presentation-independent server workflow shared by Kingdom Hub ({@link InteractionNetwork}) and the 0.6.0
 * conversational audience engine ({@code conversation/}) (0.6.0 §9.2).
 *
 * <p>Validates {@link TaskMeta#availability}, binds named choices from live providers, evaluates
 * {@link ActionRegistry#requirements} and {@link ActionRegistry#effects}, snapshots the task's review version, mints
 * one stable {@code operationId} per review, revalidates on commit, and runs read-only {@link ActionRegistry#probe}
 * checks without ever executing a handler twice or mutating state during preview.
 */
public final class TaskWorkflowService {
    public record ReviewSnapshot(String taskId, UUID operationId, String version, TaskMeta.Availability availability,
                                 Map<String, String> values, Map<String, ActionRegistry.Choice> selected,
                                 List<ActionRegistry.Requirement> requirements, List<Component> effects,
                                 Component applyLabel, boolean ready) { }

    public record ExecutionResult(ActionRegistry.Outcome.State state, Component message, String operation,
                                  UUID operationId, Optional<ActionRegistry.NextStep> next,
                                  boolean stale, List<String> changedParts) {
        public boolean applied() { return state == ActionRegistry.Outcome.State.APPLIED; }
    }

    private TaskWorkflowService() { }

    /**
     * Prepares a strictly read-only review snapshot for {@code taskId} with explicit {@code rawValues}. Never mutates
     * world state, never reserves stock, never consumes favours or marks briefings read.
     */
    public static ReviewSnapshot prepareReview(ServerPlayer player, String taskId, Map<String, String> rawValues) {
        InteractionTasks.init();
        ActionRegistry.Task task = ActionRegistry.task(taskId, player);
        TaskMeta.Availability avail = TaskMeta.availability(task, player.getServer());
        UUID operationId = UUID.randomUUID();
        if (!avail.usable()) {
            return new ReviewSnapshot(taskId, operationId, "", avail, Map.of(), Map.of(),
                    List.of(), List.of(), ActionRegistry.applyLabel(task, new ActionRegistry.Context(player, Map.of(), Map.of(), operationId)), false);
        }
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, ActionRegistry.Choice> selected = new LinkedHashMap<>();
        for (ActionRegistry.Field field : task.fields()) {
            String raw = rawValues == null ? "" : rawValues.getOrDefault(field.key(), field.initial());
            ActionRegistry.Context partial = new ActionRegistry.Context(player, values, selected, operationId);
            if (field.kind() == ActionRegistry.Kind.CHOICE) {
                if (raw.isEmpty() && field.optional()) {
                    values.put(field.key(), "");
                } else {
                    List<ActionRegistry.Choice> options = field.options().apply(partial);
                    ActionRegistry.Choice match = options.stream()
                            .filter(ch -> ch.value().equals(raw) && !ch.metadata().containsKey(ActionRegistry.UNAVAILABLE))
                            .findFirst().orElse(null);
                    if (match != null) {
                        values.put(field.key(), match.value());
                        selected.put(field.key(), match);
                    } else if (!raw.isEmpty()) {
                        values.put(field.key(), raw);
                    }
                }
            } else if (field.kind() == ActionRegistry.Kind.MULTI) {
                if (raw.isEmpty() && field.optional()) {
                    values.put(field.key(), "");
                } else if (!raw.isEmpty()) {
                    List<ActionRegistry.Choice> options = field.options().apply(partial);
                    Set<String> permitted = options.stream()
                            .filter(ch -> !ch.metadata().containsKey(ActionRegistry.UNAVAILABLE))
                            .map(ActionRegistry.Choice::value)
                            .collect(java.util.stream.Collectors.toSet());
                    List<String> kept = new ArrayList<>();
                    for (String part : raw.split(",")) {
                        String trimmed = part.strip();
                        if (!trimmed.isEmpty() && permitted.contains(trimmed) && !kept.contains(trimmed)) {
                            kept.add(trimmed);
                        }
                    }
                    values.put(field.key(), String.join(",", kept));
                }
            } else {
                values.put(field.key(), raw == null ? "" : raw.strip());
            }
        }
        ActionRegistry.Context ctx = new ActionRegistry.Context(player, values, selected, operationId);
        List<ActionRegistry.Requirement> reqs = ActionRegistry.requirements(task, ctx);
        List<Component> effects = ActionRegistry.effects(task, ctx).stream()
                .map(obj -> PlayerWords.component(obj, ctx)).toList();
        Component label = ActionRegistry.applyLabel(task, ctx);
        String version = task.version().apply(ctx);
        boolean allFieldsPresent = fieldsSatisfied(task, values, selected, ctx);
        boolean noUnmet = reqs.stream().noneMatch(r -> r.check() == ActionRegistry.Requirement.Check.UNMET);
        boolean ready = allFieldsPresent && (!task.consequential() || noUnmet);
        return new ReviewSnapshot(taskId, operationId, version, avail, Map.copyOf(values), Map.copyOf(selected),
                reqs, effects, label, ready);
    }

    /**
     * Revalidates {@code review} from current server state and executes the task's handler once using the exact
     * {@code operationId} minted during review. Returns {@code stale = true} without executing if the reviewed version
     * drifted.
     */
    public static ExecutionResult commit(ServerPlayer player, ReviewSnapshot review) {
        Objects.requireNonNull(player);
        Objects.requireNonNull(review);
        InteractionTasks.init();
        try {
            ActionRegistry.Task task = ActionRegistry.task(review.taskId(), player);
            TaskMeta.Availability avail = TaskMeta.availability(task, player.getServer());
            if (!avail.usable()) {
                return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED, avail.reason(), "", review.operationId(),
                        Optional.empty(), false, List.of());
            }
            // Re-bind choices afresh against live records so stale targets cannot execute.
            Map<String, String> values = new LinkedHashMap<>();
            Map<String, ActionRegistry.Choice> selected = new LinkedHashMap<>();
            for (ActionRegistry.Field field : task.fields()) {
                String raw = review.values().getOrDefault(field.key(), "");
                ActionRegistry.Context partial = new ActionRegistry.Context(player, values, selected, review.operationId());
                if (field.kind() == ActionRegistry.Kind.CHOICE) {
                    if (raw.isEmpty() && field.optional()) {
                        values.put(field.key(), "");
                        continue;
                    }
                    List<ActionRegistry.Choice> options = field.options().apply(partial);
                    ActionRegistry.Choice match = options.stream()
                            .filter(ch -> ch.value().equals(raw) && !ch.metadata().containsKey(ActionRegistry.UNAVAILABLE))
                            .findFirst().orElse(null);
                    if (match == null) {
                        return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED,
                                ActionRegistry.tr("interaction.mcakingdoms.error.choice", "That choice is no longer valid. Pick it again."),
                                "", review.operationId(), Optional.empty(), true, List.of(field.key()));
                    }
                    values.put(field.key(), match.value());
                    selected.put(field.key(), match);
                } else if (field.kind() == ActionRegistry.Kind.MULTI) {
                    if (raw.isEmpty() && field.optional()) {
                        values.put(field.key(), "");
                        continue;
                    }
                    if (raw.isBlank()) {
                        return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED,
                                ActionRegistry.tr("interaction.mcakingdoms.multi.empty", "Select at least one choice."),
                                "", review.operationId(), Optional.empty(), false, List.of());
                    }
                    List<ActionRegistry.Choice> options = field.options().apply(partial);
                    Set<String> permitted = options.stream()
                            .filter(ch -> !ch.metadata().containsKey(ActionRegistry.UNAVAILABLE))
                            .map(ActionRegistry.Choice::value)
                            .collect(java.util.stream.Collectors.toSet());
                    List<String> kept = new ArrayList<>();
                    for (String part : raw.split(",")) {
                        String trimmed = part.strip();
                        if (trimmed.isEmpty()) continue;
                        if (!permitted.contains(trimmed)) {
                            return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED,
                                    ActionRegistry.tr("interaction.mcakingdoms.error.choice", "That choice is no longer valid. Pick it again."),
                                    "", review.operationId(), Optional.empty(), true, List.of(field.key()));
                        }
                        if (!kept.contains(trimmed)) kept.add(trimmed);
                    }
                    if (kept.isEmpty() && !field.optional()) {
                        return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED,
                                ActionRegistry.tr("interaction.mcakingdoms.multi.empty", "Select at least one choice."),
                                "", review.operationId(), Optional.empty(), false, List.of());
                    }
                    values.put(field.key(), String.join(",", kept));
                } else {
                    if (!field.optional() && raw.isBlank()) {
                        return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED,
                                ActionRegistry.tr("interaction.mcakingdoms.text.empty", "Enter %s.", field.label()),
                                "", review.operationId(), Optional.empty(), false, List.of());
                    }
                    values.put(field.key(), raw.strip());
                }
            }
            ActionRegistry.Context ctx = new ActionRegistry.Context(player, values, selected, review.operationId());
            if (task.consequential()) {
                List<ActionRegistry.Requirement> reqs = ActionRegistry.requirements(task, ctx);
                Optional<ActionRegistry.Requirement> failed = reqs.stream()
                        .filter(r -> r.check() == ActionRegistry.Requirement.Check.UNMET).findFirst();
                if (failed.isPresent()) {
                    return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED, failed.get().line(), "",
                            review.operationId(), Optional.empty(), false, List.of());
                }
            }
            String liveVersion = task.version().apply(ctx);
            if (!review.version().equals(liveVersion)) {
                List<String> parts = Review.changed(review.version(), liveVersion);
                return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED,
                        ActionRegistry.tr("interaction.mcakingdoms.apply.stale", "The record changed since your review. Review its new state below, then apply."),
                        "", review.operationId(), Optional.empty(), true, parts);
            }
            Object raw = task.handler().run(ctx);
            if (raw instanceof ActionRegistry.Outcome outcome) {
                ActionRegistry.Outcome.State state = outcome.state() == ActionRegistry.Outcome.State.APPLIED && !task.consequential()
                        ? ActionRegistry.Outcome.State.READ : outcome.state();
                return new ExecutionResult(state, PlayerWords.component(outcome.message(), ctx), outcome.operation(),
                        review.operationId(), outcome.next(), false, List.of());
            }
            return new ExecutionResult(task.consequential() ? ActionRegistry.Outcome.State.APPLIED : ActionRegistry.Outcome.State.READ,
                    PlayerWords.component(raw, ctx), "", review.operationId(),
                    ActionRegistry.nextStep(task, ctx, null), false, List.of());
        } catch (IllegalArgumentException | IllegalStateException refused) {
            Component msg = refused instanceof InteractionNetwork.FormException fe ? fe.component
                    : refused instanceof Keyed keyed ? keyed.component()
                    : PlayerWords.component(refused.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : refused.getMessage());
            return new ExecutionResult(ActionRegistry.Outcome.State.REFUSED, msg, "", review.operationId(),
                    Optional.empty(), false, List.of());
        } catch (Exception unexpected) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] TaskWorkflowService commit failed for {}", review.taskId(), unexpected);
            return new ExecutionResult(ActionRegistry.Outcome.State.UNKNOWN,
                    ActionRegistry.tr("interaction.mcakingdoms.error.unexpected", "Something went wrong. Check the current status before trying again."),
                    "", review.operationId(), Optional.empty(), false, List.of());
        }
    }

    /** Strictly read-only status re-check through the task's registered {@link ActionRegistry.Probe}. */
    public static Optional<ActionRegistry.Outcome> check(ServerPlayer player, String taskId, String operationRef) {
        InteractionTasks.init();
        if (operationRef == null || operationRef.isBlank()) return Optional.empty();
        Optional<ActionRegistry.Task> task = ActionRegistry.find(taskId);
        if (task.isEmpty()) return Optional.empty();
        if (task.get().operator() && !player.hasPermissions(2)) return Optional.empty();
        return ActionRegistry.probe(task.get(), new ActionRegistry.Context(player, Map.of(), Map.of()), operationRef);
    }

    private static boolean fieldsSatisfied(ActionRegistry.Task task, Map<String, String> values,
                                           Map<String, ActionRegistry.Choice> selected, ActionRegistry.Context ctx) {
        for (ActionRegistry.Field field : task.fields()) {
            String value = values.getOrDefault(field.key(), "");
            if (field.kind() == ActionRegistry.Kind.CHOICE) {
                if (!field.optional() && !selected.containsKey(field.key())) return false;
            } else if (field.kind() == ActionRegistry.Kind.NUMBER) {
                if (!field.optional() && value.isBlank()) return false;
                if (!value.isBlank()) {
                    try {
                        long n = Long.parseLong(value);
                        ActionRegistry.Constraint bounds = field.constraint(ctx);
                        if (bounds != null && (n < bounds.min() || n > bounds.max())) return false;
                    } catch (NumberFormatException invalid) {
                        return false;
                    }
                }
            } else if (field.kind() == ActionRegistry.Kind.MULTI) {
                if (!field.optional() && value.isBlank()) return false;
            } else {
                if (!field.optional() && value.isBlank()) return false;
            }
        }
        return true;
    }
}
