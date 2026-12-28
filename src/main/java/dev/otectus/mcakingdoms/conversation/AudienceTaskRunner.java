package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.interaction.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Universal in-dialogue runner over every enabled player-facing {@link ActionRegistry.Task} via
 * {@link TaskWorkflowService}.
 *
 * <p>Guarantees 100% conversational parity with Kingdom Hub, Village Ledger, Guild, and War Room
 * workflows in {@code FULL} mode with zero mandatory GUI handoffs:
 * <ul>
 *   <li>Collects {@code CHOICE}, {@code MULTI}, {@code NUMBER}, and {@code TEXT} fields cleanly inside
 *       the 8-row page budget with pagination, search, duplicate-name disambiguation, and back-one-step revision.</li>
 *   <li>Auto-fills unambiguous conversation context ({@code settlement}, {@code kingdom}, {@code realm})
 *       and {@link ActionRegistry#AUTOMATIC} fields while always letting the player edit any answer on review.</li>
 *   <li>Builds an explicit, strictly read-only {@link TaskWorkflowService.ReviewSnapshot} before every commit,
 *       showing parties, requirements, effects, and costs, and refuses consequential commits in {@code READ_ONLY}.</li>
 *   <li>Revalidates live state on commit, catches stale version drift with an explicit refresh, enforces
 *       one-shot {@code operationId} deduplication, records live {@link ActionRegistry.Probe} checks, and offers
 *       server-validated {@link ActionRegistry.NextStep} follow-ups directly in dialogue.</li>
 * </ul>
 */
final class AudienceTaskRunner {
    private static final int CHOICES_PER_PAGE = 4;
    private static final int TASKS_PER_PAGE = 4;

    private static final Map<String, String> KEYWORD_SYNONYMS = Map.ofEntries(
            Map.entry("capital", "seat move capital"),
            Map.entry("tax", "taxes fiscal preset bill pay appeal installments autopay"),
            Map.entry("money", "treasury budget economy market taxes"),
            Map.entry("bread", "job deliver supply work"),
            Map.entry("supply", "job deliver development contribute order"),
            Map.entry("heir", "dynasty successor succession crown abdicate"),
            Map.entry("treaty", "diplomacy propose sign accord charter protection"),
            Map.entry("vassal", "realm charter overlord independence"),
            Map.entry("guild", "civic organization chapter commission hospitality workshop"),
            Map.entry("bail", "justice surrender warrant custody"),
            Map.entry("army", "warfare muster campaign deploy army_home"),
            Map.entry("war", "warfare declare withdraw campaign accord muster"),
            Map.entry("banner", "heraldry colours seal documents"),
            Map.entry("charter", "documents seal realm.charter civic.charter"),
            Map.entry("title", "dynasty honor"),
            Map.entry("delegate", "politics delegate revoke"),
            Map.entry("build", "development realm.build propose approve"),
            Map.entry("waystone", "waystones"),
            Map.entry("village", "settlement townstead villages"),
            Map.entry("spy", "covert"),
            Map.entry("map", "territory settlement world"),
            Map.entry("route", "world routes sites"),
            Map.entry("recruit", "transfer warfare muster")
    );

    private AudienceTaskRunner() { }

    static boolean isTaskUsable(MinecraftServer server, ServerPlayer viewer, String taskId) {
        InteractionTasks.init();
        Optional<ActionRegistry.Task> taskOpt = ActionRegistry.find(taskId);
        if (taskOpt.isEmpty()) return false;
        ActionRegistry.Task task = taskOpt.get();
        if (task.operator()) return false;
        return TaskMeta.availability(task, server).usable();
    }

    static List<ActionRegistry.Task> usablePlayerTasks(MinecraftServer server, ServerPlayer viewer) {
        InteractionTasks.init();
        List<ActionRegistry.Task> out = new ArrayList<>();
        for (ActionRegistry.Task task : ActionRegistry.tasks(viewer)) {
            if (task.operator()) continue;
            if (TaskMeta.availability(task, server).usable()) {
                out.add(task);
            }
        }
        return out;
    }

    /**
     * Starts an in-dialogue task flow, pre-populating explicit prefill and unambiguous conversation context.
     * For zero-field non-consequential read tasks, executes immediately and presents the read result.
     */
    static Map<String, Object> startTask(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                         String categoryId, String taskId, Map<String, String> explicitPrefill,
                                         List<Map<String, Object>> categories) {
        InteractionTasks.init();
        Optional<ActionRegistry.Task> taskOpt = ActionRegistry.find(taskId);
        if (taskOpt.isEmpty() || taskOpt.get().operator()) {
            return engine.renderResultPage(ctx, session, categoryId, "REFUSED",
                    AudienceVoice.refusalLineComponent(ctx.voiceRegister(), "That matter isn't available here."),
                    null, categories, Map.of());
        }
        ActionRegistry.Task task = taskOpt.get();
        TaskMeta.Availability avail = TaskMeta.availability(task, ctx.server());
        if (!avail.usable()) {
            return engine.renderResultPage(ctx, session, categoryId, "REFUSED",
                    AudienceVoice.refusalLineComponent(ctx.voiceRegister(), PlayerWords.resolveComponent(avail.reason())),
                    null, categories, Map.of());
        }
        boolean readOnly = McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.READ_ONLY;
        if (readOnly && task.consequential()) {
            return engine.renderResultPage(ctx, session, categoryId, "REFUSED",
                    AudienceVoice.refusalLineComponent(ctx.voiceRegister(),
                            "This server keeps conversational governance read-only, so \"" + taskTitle(task) + "\" cannot be committed here."),
                    null, categories, Map.of());
        }

        Map<String, String> prefill = new LinkedHashMap<>();
        if (explicitPrefill != null) {
            for (var e : explicitPrefill.entrySet()) {
                if (!e.getKey().startsWith("_") && e.getValue() != null && !e.getValue().isBlank()) {
                    prefill.put(e.getKey(), e.getValue());
                }
            }
        }
        autoFillContextFields(ctx, task, prefill);

        AudienceSessionStore.TaskDraft draft = new AudienceSessionStore.TaskDraft(
                taskId, categoryId, session.activeSubjectKey, prefill);
        session.activeTask = draft;

        // Advance past already-filled valid fields and AUTOMATIC single-option fields.
        advanceDraftToNextNeededField(ctx, task, draft);

        // Zero-field read tasks (e.g., warfare.here, taxes.status, realm.overview) run immediately on open!
        if (!task.consequential() && draft.fieldIndex >= task.fields().size()) {
            TaskWorkflowService.ReviewSnapshot snap = TaskWorkflowService.prepareReview(ctx.viewer(), task.id(), draft.values);
            if (snap.ready()) {
                return executeAndRenderTaskResult(engine, ctx, session, categoryId, task, draft, snap, categories);
            }
        }
        return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
    }

    static Map<String, Object> handleAction(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                            AudienceSessionStore.BoundChoice bound, String cleanInput,
                                            List<Map<String, Object>> categories) {
        String action = bound.actionKind();
        String categoryId = bound.categoryId();
        Map<String, String> p = bound.params();

        if ("task_start".equals(action)) {
            String taskId = p.getOrDefault("taskId", "");
            Map<String, String> prefill = new LinkedHashMap<>();
            for (var e : p.entrySet()) {
                if (e.getKey().startsWith("pf_")) {
                    prefill.put(e.getKey().substring(3), e.getValue());
                }
            }
            return startTask(engine, ctx, session, categoryId, taskId, prefill, categories);
        }

        AudienceSessionStore.TaskDraft draft = session.activeTask;
        if (draft == null) {
            engine.store().recordStale();
            return engine.renderSubject(ctx, session, categoryId, "root", Map.of(),
                    "That draft is no longer active.", categories);
        }
        Optional<ActionRegistry.Task> taskOpt = ActionRegistry.find(draft.taskId);
        if (taskOpt.isEmpty()) {
            session.activeTask = null;
            return engine.renderSubject(ctx, session, categoryId, "root", Map.of(), "", categories);
        }
        ActionRegistry.Task task = taskOpt.get();

        switch (action) {
            case "task_cancel" -> {
                String retCat = draft.returnCategoryId.isBlank() ? categoryId : draft.returnCategoryId;
                session.activeTask = null;
                return engine.renderSubject(ctx, session, retCat, "root", Map.of(),
                        "Cancelled \"" + taskTitle(task) + "\" — nothing was changed.", categories);
            }
            case "task_pick" -> {
                String key = p.getOrDefault("fieldKey", "");
                String value = p.getOrDefault("value", "");
                clearDependentFields(task, draft, key);
                draft.values.put(key, value);
                draft.search = "";
                draft.page = 0;
                draft.review = null;
                if (draft.editingSingleField) {
                    draft.editingSingleField = false;
                    draft.fieldIndex = task.fields().size();
                    advanceDraftToNextNeededField(ctx, task, draft);
                } else {
                    draft.fieldIndex++;
                    advanceDraftToNextNeededField(ctx, task, draft);
                }
                if (!task.consequential() && draft.fieldIndex >= task.fields().size()) {
                    TaskWorkflowService.ReviewSnapshot snap = TaskWorkflowService.prepareReview(ctx.viewer(), task.id(), draft.values);
                    if (snap.ready()) {
                        return executeAndRenderTaskResult(engine, ctx, session, categoryId, task, draft, snap, categories);
                    }
                }
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_multi_toggle" -> {
                String value = p.getOrDefault("value", "");
                if (!draft.multiSelection.add(value)) {
                    draft.multiSelection.remove(value);
                }
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_multi_done" -> {
                ActionRegistry.Field field = task.fields().get(Math.min(draft.fieldIndex, task.fields().size() - 1));
                if (draft.multiSelection.isEmpty() && !field.optional()) {
                    return renderDraft(engine, ctx, session, categoryId, task, draft,
                            "Choose at least one option before continuing.", categories);
                }
                clearDependentFields(task, draft, field.key());
                draft.values.put(field.key(), String.join(",", draft.multiSelection));
                draft.multiSelection.clear();
                draft.search = "";
                draft.page = 0;
                draft.review = null;
                if (draft.editingSingleField) {
                    draft.editingSingleField = false;
                    draft.fieldIndex = task.fields().size();
                } else {
                    draft.fieldIndex++;
                }
                advanceDraftToNextNeededField(ctx, task, draft);
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_input" -> {
                ActionRegistry.Field field = task.fields().get(Math.min(draft.fieldIndex, task.fields().size() - 1));
                String submitted = !cleanInput.isEmpty() ? cleanInput : p.getOrDefault("preset", "");
                if (field.kind() == ActionRegistry.Kind.NUMBER) {
                    if (submitted.isBlank() && !field.optional()) {
                        return renderDraft(engine, ctx, session, categoryId, task, draft,
                                "Enter a whole number.", categories);
                    }
                    if (!submitted.isBlank()) {
                        try {
                            long n = Long.parseLong(submitted.strip());
                            ActionRegistry.Context partial = partialContext(ctx, task, draft);
                            ActionRegistry.Constraint c = field.constraint(partial);
                            if (c != null && (n < c.min() || n > c.max())) {
                                return renderDraft(engine, ctx, session, categoryId, task, draft,
                                        "Enter a number from " + c.min() + " to " + c.max() + ".", categories);
                            }
                            submitted = Long.toString(n);
                        } catch (NumberFormatException bad) {
                            return renderDraft(engine, ctx, session, categoryId, task, draft,
                                    "Enter a whole number using digits only.", categories);
                        }
                    }
                } else if (field.kind() == ActionRegistry.Kind.TEXT) {
                    if (submitted.isBlank() && !field.optional()) {
                        return renderDraft(engine, ctx, session, categoryId, task, draft,
                                "Enter " + field.label() + " to continue.", categories);
                    }
                }
                clearDependentFields(task, draft, field.key());
                draft.values.put(field.key(), submitted.strip());
                draft.search = "";
                draft.page = 0;
                draft.review = null;
                if (draft.editingSingleField) {
                    draft.editingSingleField = false;
                    draft.fieldIndex = task.fields().size();
                } else {
                    draft.fieldIndex++;
                }
                advanceDraftToNextNeededField(ctx, task, draft);
                if (!task.consequential() && draft.fieldIndex >= task.fields().size()) {
                    TaskWorkflowService.ReviewSnapshot snap = TaskWorkflowService.prepareReview(ctx.viewer(), task.id(), draft.values);
                    if (snap.ready()) {
                        return executeAndRenderTaskResult(engine, ctx, session, categoryId, task, draft, snap, categories);
                    }
                }
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_search" -> {
                draft.search = cleanInput;
                draft.page = 0;
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_page" -> {
                draft.page = Math.max(0, parseInt(p.get("page"), 0));
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_prev" -> {
                draft.search = "";
                draft.page = 0;
                draft.multiSelection.clear();
                draft.review = null;
                if (draft.editingSingleField) {
                    draft.editingSingleField = false;
                    draft.fieldIndex = task.fields().size();
                } else if (draft.fieldIndex > 0) {
                    draft.fieldIndex--;
                }
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_edit_list" -> {
                return renderEditFieldList(engine, ctx, session, categoryId, task, draft, parseInt(p.get("page"), 0), categories);
            }
            case "task_edit_field" -> {
                int idx = parseInt(p.get("index"), 0);
                draft.fieldIndex = Math.max(0, Math.min(idx, Math.max(0, task.fields().size() - 1)));
                draft.editingSingleField = true;
                draft.search = "";
                draft.page = 0;
                draft.review = null;
                draft.multiSelection.clear();
                ActionRegistry.Field f = task.fields().get(draft.fieldIndex);
                if (f.kind() == ActionRegistry.Kind.MULTI) {
                    String existing = draft.values.getOrDefault(f.key(), "");
                    for (String part : existing.split(",")) {
                        if (!part.isBlank()) draft.multiSelection.add(part.strip());
                    }
                }
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
            case "task_commit" -> {
                boolean readOnly = McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.READ_ONLY;
                if (readOnly && task.consequential()) {
                    engine.store().recordRefusal();
                    return engine.renderResultPage(ctx, session, categoryId, "REFUSED",
                            AudienceVoice.refusalLineComponent(ctx.voiceRegister(), "Conversational governance is read-only on this server."),
                            null, categories, Map.of());
                }
                TaskWorkflowService.ReviewSnapshot snap = bound.review() != null ? bound.review() : draft.review;
                if (snap == null) {
                    engine.store().recordStale();
                    return renderDraft(engine, ctx, session, categoryId, task, draft,
                            "Review expired; review the current record below before confirming.", categories);
                }
                if (!session.markCommitted(snap.operationId())) {
                    engine.store().recordStale();
                    return engine.renderResultPage(ctx, session, categoryId, "REFUSED",
                            AudienceVoice.refusalLineComponent(ctx.voiceRegister(), "That decision was already submitted."),
                            snap.operationId(), categories, Map.of());
                }
                return executeAndRenderTaskResult(engine, ctx, session, categoryId, task, draft, snap, categories);
            }
            default -> {
                return renderDraft(engine, ctx, session, categoryId, task, draft, "", categories);
            }
        }
    }

    private static Map<String, Object> executeAndRenderTaskResult(AudienceEngine engine, AudienceContext ctx,
                                                                  AudienceSessionStore.Session session, String categoryId,
                                                                  ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft,
                                                                  TaskWorkflowService.ReviewSnapshot snap,
                                                                  List<Map<String, Object>> categories) {
        TaskWorkflowService.ExecutionResult result = TaskWorkflowService.commit(ctx.viewer(), snap);
        if (result.stale()) {
            engine.store().recordStale();
            draft.review = null;
            String diff = result.changedParts().isEmpty() ? ""
                    : " Changed: " + String.join(", ", result.changedParts()) + ".";
            return renderDraft(engine, ctx, session, categoryId, task, draft,
                    "Records changed while you were reviewing." + diff + " Review the updated terms below before confirming.",
                    categories);
        }

        session.activeTask = null;
        String outcome = result.state().name();
        String msg = PlayerWords.resolveComponent(result.message());
        if (result.state() == ActionRegistry.Outcome.State.APPLIED || result.state() == ActionRegistry.Outcome.State.PENDING) {
            engine.store().recordCommit();
            engine.store().recordCheck(new AudienceSessionStore.CheckHandle(
                    result.operationId(), ctx.viewer().getUUID(), "task:" + task.id(),
                    task.id(), result.operation(), msg));
        } else if (result.state() == ActionRegistry.Outcome.State.REFUSED) {
            engine.store().recordRefusal();
        }
        Component voicedComp = switch (result.state()) {
            case APPLIED -> AudienceVoice.committedSuccessComponent(ctx.voiceRegister(), msg);
            case PENDING -> AudienceVoice.committedPendingComponent(ctx.voiceRegister(), msg);
            case READ -> result.message();
            default -> AudienceVoice.refusalLineComponent(ctx.voiceRegister(), msg);
        };

        AudienceContext fresh = AudienceContext.resolve(ctx.viewer(), ctx.speaker(), session.focusedSettlementId);
        List<Map<String, Object>> freshCats = engine.qualifyCategories(fresh);
        Map<String, String> extra = new LinkedHashMap<>();
        if (!result.operation().isBlank()
                && (result.state() == ActionRegistry.Outcome.State.APPLIED
                || result.state() == ActionRegistry.Outcome.State.PENDING)) {
            extra.put("_commitRef", result.operation());
        }
        if (result.next().isPresent() && isTaskUsable(ctx.server(), ctx.viewer(), result.next().get().task())) {
            extra.put("_nextTask", result.next().get().task());
            for (var e : result.next().get().prefill().entrySet()) {
                extra.put("_nextPf_" + e.getKey(), e.getValue());
            }
        }
        UUID opForCheck = (result.state() == ActionRegistry.Outcome.State.APPLIED
                || result.state() == ActionRegistry.Outcome.State.PENDING
                || result.state() == ActionRegistry.Outcome.State.UNKNOWN)
                ? result.operationId() : null;
        return engine.renderResultPage(fresh, session, categoryId, outcome, voicedComp, opForCheck, freshCats, extra);
    }

    private static Map<String, Object> renderDraft(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                                   String categoryId, ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft,
                                                   String banner, List<Map<String, Object>> categories) {
        if (draft.fieldIndex >= task.fields().size()) {
            return renderReview(engine, ctx, session, categoryId, task, draft, banner, categories);
        }
        return renderFieldStep(engine, ctx, session, categoryId, task, draft, banner, categories);
    }

    private static Map<String, Object> renderFieldStep(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                                       String categoryId, ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft,
                                                       String banner, List<Map<String, Object>> categories) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = "task_field";
        session.activeParams = Map.of("taskId", task.id());
        session.choices.clear();
        session.prevSwitchRevision = -1L;
        session.prevSwitchChoices.clear();

        ActionRegistry.Field field = task.fields().get(draft.fieldIndex);
        ActionRegistry.Context partial = partialContext(ctx, task, draft);
        List<Map<String, Object>> rows = new ArrayList<>();
        String title = taskTitle(task);
        String stepLine = title + " (" + (draft.fieldIndex + 1) + "/" + task.fields().size() + ") — " + field.label();
        StringBuilder speaker = new StringBuilder();
        if (banner != null && !banner.isBlank()) speaker.append(banner).append(" ");

        if (field.kind() == ActionRegistry.Kind.CHOICE || field.kind() == ActionRegistry.Kind.MULTI) {
            List<ActionRegistry.Choice> allOptions = safeOptions(field, partial);
            String query = draft.search == null ? "" : draft.search.trim().toLowerCase(Locale.ROOT);
            List<ActionRegistry.Choice> filtered = new ArrayList<>();
            for (ActionRegistry.Choice ch : allOptions) {
                if (query.isEmpty()
                        || PlayerWords.resolveComponent(ch.shown()).toLowerCase(Locale.ROOT).contains(query)
                        || PlayerWords.resolveComponent(ch.shownDetail()).toLowerCase(Locale.ROOT).contains(query)) {
                    filtered.add(ch);
                }
            }

            if (filtered.isEmpty()) {
                String hint = "";
                if (!field.targetKind().isBlank()) {
                    hint = ActionRegistry.targetHint(field.targetKind(), partial)
                            .map(h -> PlayerWords.resolveComponent(PlayerWords.component(h, partial))).orElse("");
                }
                speaker.append(query.isEmpty()
                        ? (hint.isBlank() ? "No choices are currently available for " + field.label() + "." : hint)
                        : "No options match \"" + query + "\" for " + field.label() + ".");
                if (!query.isEmpty()) {
                    rows.add(engine.addNavChoice(session, categoryId, "task_search", Map.of(),
                            "Show all options", "Clear search filter", false, false, false));
                }
                if (field.optional()) {
                    rows.add(engine.addNavChoice(session, categoryId, "task_pick",
                            Map.of("fieldKey", field.key(), "value", ""),
                            "Skip (" + field.label() + ")", "Optional field", false, false, false));
                }
            } else {
                // Disambiguate duplicate labels cleanly.
                Map<String, Integer> counts = new HashMap<>();
                for (ActionRegistry.Choice ch : filtered) {
                    counts.merge(PlayerWords.resolveComponent(ch.shown()).toLowerCase(Locale.ROOT), 1, Integer::sum);
                }
                int perPage = field.kind() == ActionRegistry.Kind.MULTI ? 3 : CHOICES_PER_PAGE;
                int totalPages = Math.max(1, (filtered.size() + perPage - 1) / perPage);
                int clampedPage = Math.max(0, Math.min(draft.page, totalPages - 1));
                draft.page = clampedPage;
                int start = clampedPage * perPage;
                int end = Math.min(filtered.size(), start + perPage);

                for (int i = start; i < end; i++) {
                    ActionRegistry.Choice ch = filtered.get(i);
                    String shown = PlayerWords.resolveComponent(ch.shown());
                    String detail = PlayerWords.resolveComponent(ch.shownDetail());
                    boolean unavailable = ch.metadata().containsKey(ActionRegistry.UNAVAILABLE);
                    boolean dup = counts.getOrDefault(shown.toLowerCase(Locale.ROOT), 0) > 1;
                    String label = shown + (dup && !detail.isBlank() ? " (" + trim(detail, 28) + ")" : "");
                    if (field.kind() == ActionRegistry.Kind.MULTI) {
                        boolean picked = draft.multiSelection.contains(ch.value());
                        label = (picked ? "[x] " : "[ ] ") + label;
                        rows.add(engine.addTaskChoiceRow(session, categoryId, "task_multi_toggle",
                                Map.of("fieldKey", field.key(), "value", ch.value()),
                                label, detail, !unavailable, unavailable ? detail : "", picked));
                    } else {
                        rows.add(engine.addTaskChoiceRow(session, categoryId, "task_pick",
                                Map.of("fieldKey", field.key(), "value", ch.value()),
                                label, detail, !unavailable, unavailable ? detail : "", i == start && !unavailable));
                    }
                }
                if (field.kind() == ActionRegistry.Kind.MULTI) {
                    rows.add(engine.addNavChoice(session, categoryId, "task_multi_done", Map.of(),
                            "Continue (" + draft.multiSelection.size() + " selected)",
                            "Finish selecting " + field.label(), !draft.multiSelection.isEmpty(), false, false));
                }
                if (clampedPage + 1 < totalPages) {
                    rows.add(engine.addNavChoice(session, categoryId, "task_page", Map.of("page", String.valueOf(clampedPage + 1)),
                            "More options (" + (clampedPage + 2) + "/" + totalPages + ")", "Next page", false, false, false));
                } else if (clampedPage > 0) {
                    rows.add(engine.addNavChoice(session, categoryId, "task_page", Map.of("page", String.valueOf(clampedPage - 1)),
                            "Previous options (" + clampedPage + "/" + totalPages + ")", "Earlier page", false, false, false));
                }
                if (allOptions.size() > perPage || !query.isEmpty()) {
                    rows.add(engine.addInputNavChoice(session, categoryId, "task_search", Map.of(),
                            query.isEmpty() ? "Filter options" : "Filter: \"" + query + "\"",
                            "Type part of a name to narrow choices", "search", 64, "Search " + field.label() + "..."));
                }
                if (field.optional() && field.kind() == ActionRegistry.Kind.CHOICE && rows.size() < 6) {
                    rows.add(engine.addNavChoice(session, categoryId, "task_pick",
                            Map.of("fieldKey", field.key(), "value", ""),
                            "Skip (" + field.label() + ")", "Leave optional field blank", false, false, false));
                }
                speaker.append(field.kind() == ActionRegistry.Kind.MULTI
                        ? "Toggle your choices for " + field.label() + ", then select Continue."
                        : "Choose " + field.label() + " for " + title + ".");
            }
        } else if (field.kind() == ActionRegistry.Kind.NUMBER) {
            ActionRegistry.Constraint bounds = field.constraint(partial);
            String current = draft.values.getOrDefault(field.key(), field.initial());
            String rangeDesc = bounds != null ? PlayerWords.resolveComponent(bounds.describe()) : "Enter a whole number.";
            speaker.append("Enter ").append(field.label()).append(" for ").append(title).append(". ").append(rangeDesc);

            rows.add(engine.addInputNavChoice(session, categoryId, "task_input", Map.of("fieldKey", field.key()),
                    "Enter " + field.label(), rangeDesc, "number", 16,
                    bounds != null && !bounds.example().isBlank() ? "e.g. " + bounds.example() : "Enter number..."));

            // Helpful one-click numeric presets inside the exact server bounds.
            List<Long> presets = buildNumericPresets(current, bounds);
            for (long preset : presets) {
                if (rows.size() >= 5) break;
                String unitSuffix = bounds != null && !bounds.unit().isBlank() ? " " + bounds.unit() : "";
                rows.add(engine.addNavChoice(session, categoryId, "task_input",
                        Map.of("fieldKey", field.key(), "preset", Long.toString(preset)),
                        "Use " + preset + unitSuffix, "Suggested value within allowed range", false, false, false));
            }
            if (field.optional() && rows.size() < 6) {
                rows.add(engine.addNavChoice(session, categoryId, "task_input",
                        Map.of("fieldKey", field.key(), "preset", ""),
                        "Leave blank", "Optional field", false, false, false));
            }
        } else {
            // TEXT field
            String helpText = PlayerWords.resolveComponent(PlayerWords.component(field.help(), partial));
            speaker.append("Enter ").append(field.label()).append(" for ").append(title).append(".");
            if (!helpText.isBlank()) speaker.append(" ").append(helpText);
            rows.add(engine.addInputNavChoice(session, categoryId, "task_input", Map.of("fieldKey", field.key()),
                    "Enter " + field.label(), field.optional() ? "Type text (optional)" : "Type text and press Enter",
                    "text", 120, "Enter " + field.label() + "..."));
            if (!field.initial().isBlank()) {
                rows.add(engine.addNavChoice(session, categoryId, "task_input",
                        Map.of("fieldKey", field.key(), "preset", field.initial()),
                        "Use default: " + trim(field.initial(), 32), "Default value", false, false, false));
            }
            if (field.optional()) {
                rows.add(engine.addNavChoice(session, categoryId, "task_input",
                        Map.of("fieldKey", field.key(), "preset", ""),
                        "Skip (leave blank)", "Optional field", false, false, false));
            }
        }

        // Enforce 8-row cap including Back/Previous and Cancel.
        while (rows.size() > AudienceEngine.MAX_ROWS_PER_PAGE - 2) {
            rows.remove(rows.size() - 1);
        }
        String backHandle = null;
        if (draft.fieldIndex > 0 || draft.editingSingleField) {
            Map<String, Object> prevRow = engine.addNavChoice(session, categoryId, "task_prev", Map.of(),
                    draft.editingSingleField ? "Back to review" : "Previous step", "Revise earlier answer", false, true, false);
            backHandle = String.valueOf(prevRow.get("handle"));
            rows.add(prevRow);
        }
        rows.add(engine.addNavChoice(session, categoryId, "task_cancel", Map.of(),
                "Cancel", "Leave " + title + " unchanged", false, false, false));

        engine.populateCategoryOptions(ctx, session, categoryId, rows, categories);
        return engine.buildPagePublic(ctx, session, categoryId, "task_field", speaker.toString().trim(),
                stepLine, "", categories, rows, backHandle != null, backHandle, false, "READ", "");
    }

    private static Map<String, Object> renderReview(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                                    String categoryId, ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft,
                                                    String banner, List<Map<String, Object>> categories) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = "task_review";
        session.activeParams = Map.of("taskId", task.id());
        session.choices.clear();
        session.prevSwitchRevision = -1L;
        session.prevSwitchChoices.clear();

        TaskWorkflowService.ReviewSnapshot snap = TaskWorkflowService.prepareReview(ctx.viewer(), task.id(), draft.values);
        draft.review = snap;
        boolean readOnly = McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.READ_ONLY;

        String title = taskTitle(task);
        StringBuilder summary = new StringBuilder();
        summary.append(title);
        if (!task.fields().isEmpty()) {
            for (ActionRegistry.Field f : task.fields()) {
                String val = snap.values().getOrDefault(f.key(), "");
                String shown = snap.selected().containsKey(f.key())
                        ? PlayerWords.resolveComponent(snap.selected().get(f.key()).shown())
                        : (val.isBlank() ? "(none)" : val);
                summary.append("\n").append(f.label()).append(": ").append(shown);
            }
        }
        for (ActionRegistry.Requirement req : snap.requirements()) {
            summary.append("\n").append(PlayerWords.resolveComponent(req.line()));
        }
        for (Component eff : snap.effects()) {
            String line = PlayerWords.resolveComponent(eff);
            if (!line.isBlank()) summary.append("\n• ").append(line);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        StringBuilder speaker = new StringBuilder();
        if (banner != null && !banner.isBlank()) speaker.append(banner).append(" ");

        if (readOnly && task.consequential()) {
            speaker.append("Here's the current review for ").append(title)
                    .append(". Conversational governance is read-only on this server, so this cannot be committed here.");
            rows.add(engine.addTaskChoiceRow(session, categoryId, "task_commit", Map.of(),
                    PlayerWords.resolveComponent(snap.applyLabel()), "Read-only mode active", false,
                    "Conversational governance is read-only on this server.", false));
        } else if (snap.ready()) {
            speaker.append(task.consequential()
                    ? "Review the terms for " + title + " carefully before I record it."
                    : "Ready to check " + title + ".");
            UUID handle = UUID.randomUUID();
            session.choices.put(handle, new AudienceSessionStore.BoundChoice(
                    handle, categoryId, "task_commit", Map.of("taskId", task.id()), snap, snap.operationId(), task.consequential()));
            rows.add(engine.rowMapPublic(handle, categoryId, snap.applyLabel(),
                    task.consequential() ? "Confirm reviewed terms" : "Read current records", "",
                    true, true, task.consequential() ? "Confirm" : "", "", 0, "",
                    task.consequential(), false, false));
        } else {
            Optional<ActionRegistry.Requirement> firstUnmet = snap.requirements().stream()
                    .filter(r -> r.check() == ActionRegistry.Requirement.Check.UNMET).findFirst();
            speaker.append("Cannot record ").append(title).append(" yet: ")
                    .append(firstUnmet.map(r -> PlayerWords.resolveComponent(r.line())).orElse("some requirements or answers are incomplete."));
        }

        if (!task.fields().isEmpty()) {
            rows.add(engine.addNavChoice(session, categoryId, "task_edit_list", Map.of("page", "0"),
                    "Change an earlier answer", "Edit any field before confirming", false, false, false));
        }
        Map<String, Object> cancelRow = engine.addNavChoice(session, categoryId, "task_cancel", Map.of(),
                "Cancel", "Leave records untouched", false, true, false);
        rows.add(cancelRow);

        engine.populateCategoryOptions(ctx, session, categoryId, rows, categories);
        return engine.buildPagePublic(ctx, session, categoryId, "task_review", speaker.toString().trim(),
                title + " — Review", summary.toString(), categories, rows,
                true, String.valueOf(cancelRow.get("handle")), false, "READ", "");
    }

    private static Map<String, Object> renderEditFieldList(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                                           String categoryId, ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft,
                                                           int page, List<Map<String, Object>> categories) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = "task_edit_list";
        session.choices.clear();
        session.prevSwitchRevision = -1L;
        session.prevSwitchChoices.clear();

        List<ActionRegistry.Field> fields = task.fields();
        int totalPages = Math.max(1, (fields.size() + CHOICES_PER_PAGE - 1) / CHOICES_PER_PAGE);
        int clamped = Math.max(0, Math.min(page, totalPages - 1));
        int start = clamped * CHOICES_PER_PAGE;
        int end = Math.min(fields.size(), start + CHOICES_PER_PAGE);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = start; i < end; i++) {
            ActionRegistry.Field f = fields.get(i);
            String cur = draft.values.getOrDefault(f.key(), "(not set)");
            rows.add(engine.addNavChoice(session, categoryId, "task_edit_field", Map.of("index", String.valueOf(i)),
                    "Edit: " + f.label(), "Current: " + trim(cur, 36), false, false, false));
        }
        if (clamped + 1 < totalPages) {
            rows.add(engine.addNavChoice(session, categoryId, "task_edit_list", Map.of("page", String.valueOf(clamped + 1)),
                    "More fields...", "Page " + (clamped + 2) + "/" + totalPages, false, false, false));
        }
        Map<String, Object> backRow = engine.addNavChoice(session, categoryId, "task_prev", Map.of(),
                "Back to review", "Return to review page", false, true, false);
        draft.editingSingleField = true;
        rows.add(backRow);

        engine.populateCategoryOptions(ctx, session, categoryId, rows, categories);
        return engine.buildPagePublic(ctx, session, categoryId, "task_edit_list",
                "Which answer for " + taskTitle(task) + " would you like to change?",
                taskTitle(task) + " — Edit answers", "", categories, rows,
                true, String.valueOf(backRow.get("handle")), false, "READ", "");
    }

    /**
     * Searchable, group-filterable directory of every enabled player-facing {@link ActionRegistry.Task},
     * ensuring 100% of Kingdom Hub / Village Ledger / Guild / War Room actions are reachable in dialogue.
     */
    static String buildTaskDirectory(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                     String categoryId, Map<String, String> params, List<Map<String, Object>> rows) {
        String groupFilter = params.getOrDefault("group", "").trim().toUpperCase(Locale.ROOT);
        String prefixFilter = params.getOrDefault("prefix", "").trim().toLowerCase(Locale.ROOT);
        String query = params.getOrDefault("input", params.getOrDefault("query", "")).trim().toLowerCase(Locale.ROOT);
        int page = parseInt(params.get("page"), 0);
        boolean readOnly = McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.READ_ONLY;

        List<ActionRegistry.Task> all = usablePlayerTasks(ctx.server(), ctx.viewer());
        List<ActionRegistry.Task> matching = new ArrayList<>();
        String expandedQuery = expandQuery(query);
        for (ActionRegistry.Task t : all) {
            if (!groupFilter.isEmpty() && !TaskMeta.group(t).name().equals(groupFilter)) continue;
            if (!prefixFilter.isEmpty()) {
                boolean matchedPrefix = false;
                for (String pref : prefixFilter.split(",")) {
                    if (!pref.isBlank() && t.id().startsWith(pref.trim())) {
                        matchedPrefix = true;
                        break;
                    }
                }
                if (!matchedPrefix) continue;
            }
            if (!query.isEmpty()) {
                String hay = (t.id() + " " + t.title() + " " + t.help() + " " + t.category() + " "
                        + TaskMeta.group(t).english).toLowerCase(Locale.ROOT);
                boolean hit = true;
                for (String tok : query.split("\\s+")) {
                    if (tok.isBlank()) continue;
                    if (!hay.contains(tok) && !matchesExpanded(hay, tok, expandedQuery)) {
                        hit = false;
                        break;
                    }
                }
                if (!hit) continue;
            }
            matching.add(t);
        }

        // In READ_ONLY mode, list read-only inspections first and consequential tasks clearly marked read-only.
        matching.sort(Comparator
                .comparingInt((ActionRegistry.Task t) -> (readOnly && t.consequential()) ? 1 : 0)
                .thenComparing(ActionRegistry.Task::title, String.CASE_INSENSITIVE_ORDER));

        if (matching.isEmpty()) {
            Map<String, String> searchP = new LinkedHashMap<>();
            searchP.put("category", categoryId);
            searchP.put("subject", "task_directory");
            rows.add(engine.addInputNavChoice(session, categoryId, "nav", searchP,
                    "Search all kingdom business", "Try another keyword (capital, tax, heir, muster, guild...)",
                    "search", 64, "What do you want to handle?"));
            return query.isEmpty()
                    ? "No actions in that group are enabled on this server right now."
                    : "Nothing enabled matches \"" + query + "\". Try a shorter word like capital, tax, treaty, heir, guild, or muster.";
        }

        int totalPages = Math.max(1, (matching.size() + TASKS_PER_PAGE - 1) / TASKS_PER_PAGE);
        int clamped = Math.max(0, Math.min(page, totalPages - 1));
        int start = clamped * TASKS_PER_PAGE;
        int end = Math.min(matching.size(), start + TASKS_PER_PAGE);

        for (int i = start; i < end; i++) {
            ActionRegistry.Task t = matching.get(i);
            boolean blockedByReadOnly = readOnly && t.consequential();
            String label = taskTitle(t);
            String detail = blockedByReadOnly ? "Read-only mode (cannot commit)" : trim(taskHelp(t), 52);
            rows.add(engine.addTaskStartRow(session, categoryId, t.id(), Map.of(), label, detail,
                    !blockedByReadOnly, blockedByReadOnly ? "Conversational governance is read-only on this server." : "", false));
        }

        if (clamped + 1 < totalPages) {
            Map<String, String> nextP = new LinkedHashMap<>(params);
            nextP.put("category", categoryId);
            nextP.put("subject", "task_directory");
            nextP.put("query", query);
            nextP.put("page", String.valueOf(clamped + 1));
            rows.add(engine.addNavChoice(session, categoryId, "nav", nextP,
                    "More matters (" + (clamped + 2) + "/" + totalPages + ")", "Next page", false, false, false));
        } else if (clamped > 0) {
            Map<String, String> prevP = new LinkedHashMap<>(params);
            prevP.put("category", categoryId);
            prevP.put("subject", "task_directory");
            prevP.put("query", query);
            prevP.put("page", String.valueOf(clamped - 1));
            rows.add(engine.addNavChoice(session, categoryId, "nav", prevP,
                    "Previous page (" + clamped + "/" + totalPages + ")", "Earlier page", false, false, false));
        }

        Map<String, String> searchP = new LinkedHashMap<>();
        searchP.put("category", categoryId);
        searchP.put("subject", "task_directory");
        if (!groupFilter.isEmpty()) searchP.put("group", groupFilter);
        if (!prefixFilter.isEmpty()) searchP.put("prefix", prefixFilter);
        rows.add(engine.addInputNavChoice(session, categoryId, "nav", searchP,
                query.isEmpty() ? "Search by keyword" : "Search: \"" + query + "\"",
                "Find any enabled kingdom action in dialogue", "search", 64, "Type topic (e.g. capital, heir, seal)..."));

        String heading = !params.getOrDefault("heading", "").isBlank()
                ? params.get("heading")
                : !groupFilter.isEmpty() ? ActionRegistry.words(groupFilter)
                : "Kingdom records & actions";
        return heading + " (" + matching.size() + " available). Pick one to review and complete right here.";
    }

    // --------------------------------------------------------------------------------------------- Internals

    private static void autoFillContextFields(AudienceContext ctx, ActionRegistry.Task task, Map<String, String> prefill) {
        for (ActionRegistry.Field f : task.fields()) {
            if (prefill.containsKey(f.key()) && !prefill.get(f.key()).isBlank()) continue;
            if (f.kind() != ActionRegistry.Kind.CHOICE) continue;
            String k = f.key();
            if (("settlement".equals(k) || "place".equals(k)) && ctx.contextSettlement() != null) {
                prefill.put(k, ctx.contextSettlement().id().toString());
            } else if ("kingdom".equals(k) && !ctx.actingKingdomId().isBlank()) {
                prefill.put(k, ctx.actingKingdomId());
            } else if ("realm".equals(k) && ctx.realms().present() && ctx.realms().realmId() != null) {
                prefill.put(k, ctx.realms().realmId().toString());
            }
        }
    }

    private static void advanceDraftToNextNeededField(AudienceContext ctx, ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft) {
        while (draft.fieldIndex < task.fields().size()) {
            ActionRegistry.Field f = task.fields().get(draft.fieldIndex);
            ActionRegistry.Context partial = partialContext(ctx, task, draft);
            if (f.kind() == ActionRegistry.Kind.CHOICE) {
                List<ActionRegistry.Choice> options = safeOptions(f, partial);
                String existing = draft.values.getOrDefault(f.key(), "");
                if (!existing.isBlank()) {
                    boolean valid = options.stream().anyMatch(ch -> ch.value().equals(existing)
                            && !ch.metadata().containsKey(ActionRegistry.UNAVAILABLE));
                    if (valid) {
                        draft.fieldIndex++;
                        continue;
                    }
                    draft.values.remove(f.key());
                }
                // Honor ActionRegistry.AUTOMATIC single-option fields just like Kingdom Hub!
                if (options.size() == 1 && options.get(0).metadata().containsKey(ActionRegistry.AUTOMATIC)
                        && !options.get(0).metadata().containsKey(ActionRegistry.UNAVAILABLE)) {
                    draft.values.put(f.key(), options.get(0).value());
                    draft.fieldIndex++;
                    continue;
                }
                break;
            }
            if (draft.values.containsKey(f.key()) && (!draft.values.get(f.key()).isBlank() || f.optional())) {
                draft.fieldIndex++;
                continue;
            }
            break;
        }
    }

    private static void clearDependentFields(ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft, String changedKey) {
        for (ActionRegistry.Field f : task.fields()) {
            if (f.dependsOn().contains(changedKey)) {
                draft.values.remove(f.key());
            }
        }
    }

    private static ActionRegistry.Context partialContext(AudienceContext ctx, ActionRegistry.Task task, AudienceSessionStore.TaskDraft draft) {
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, ActionRegistry.Choice> selected = new LinkedHashMap<>();
        for (ActionRegistry.Field f : task.fields()) {
            String raw = draft.values.getOrDefault(f.key(), "");
            if (raw.isBlank()) continue;
            values.put(f.key(), raw);
            if (f.kind() == ActionRegistry.Kind.CHOICE) {
                ActionRegistry.Context cur = new ActionRegistry.Context(ctx.viewer(), values, selected);
                safeOptions(f, cur).stream()
                        .filter(ch -> ch.value().equals(raw))
                        .findFirst()
                        .ifPresent(ch -> selected.put(f.key(), ch));
            }
        }
        return new ActionRegistry.Context(ctx.viewer(), values, selected);
    }

    private static List<ActionRegistry.Choice> safeOptions(ActionRegistry.Field field, ActionRegistry.Context ctx) {
        try {
            List<ActionRegistry.Choice> list = field.options().apply(ctx);
            return list == null ? List.of() : list;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private static List<Long> buildNumericPresets(String current, ActionRegistry.Constraint bounds) {
        Set<Long> set = new LinkedHashSet<>();
        long init = parseLong(current, bounds == null ? 1L : bounds.min());
        if (bounds == null) {
            if (init > 0) set.add(init);
            set.add(1L);
            set.add(10L);
            return new ArrayList<>(set);
        }
        if (init >= bounds.min() && init <= bounds.max()) set.add(init);
        if (!bounds.example().isBlank()) {
            long ex = parseLong(bounds.example(), init);
            if (ex >= bounds.min() && ex <= bounds.max()) set.add(ex);
        }
        set.add(bounds.min());
        if (bounds.max() - bounds.min() >= 2 && bounds.max() <= 1_000_000L) {
            long mid = bounds.min() + (bounds.max() - bounds.min()) / 2;
            set.add(mid);
        }
        if (bounds.max() <= 100L) {
            set.add(bounds.max());
        }
        return new ArrayList<>(set);
    }

    private static String expandQuery(String query) {
        if (query.isBlank()) return "";
        StringBuilder sb = new StringBuilder();
        for (String tok : query.split("\\s+")) {
            String syn = KEYWORD_SYNONYMS.get(tok);
            if (syn != null) sb.append(' ').append(syn);
        }
        return sb.toString();
    }

    private static boolean matchesExpanded(String hay, String tok, String expanded) {
        String syn = KEYWORD_SYNONYMS.get(tok);
        if (syn == null) return false;
        for (String alt : syn.split("\\s+")) {
            if (!alt.isBlank() && hay.contains(alt)) return true;
        }
        return false;
    }

    static String taskTitle(ActionRegistry.Task task) {
        return PlayerWords.resolveComponent(Component.translatableWithFallback(task.titleKey(), task.title()));
    }

    static String taskHelp(ActionRegistry.Task task) {
        return PlayerWords.resolveComponent(Component.translatableWithFallback(task.helpKey(), task.help()));
    }

    private static String trim(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, Math.max(0, max - 1)) + "…";
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Integer.parseInt(raw.strip()); } catch (NumberFormatException ignored) { return fallback; }
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Long.parseLong(raw.strip()); } catch (NumberFormatException ignored) { return fallback; }
    }
}
