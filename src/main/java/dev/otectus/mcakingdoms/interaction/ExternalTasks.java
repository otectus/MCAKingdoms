package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireCultures;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireProvider;
import dev.otectus.mcakingdoms.compat.minecolonies.MinecoloniesProvider;
import dev.otectus.mcakingdoms.external.ExternalRuntime;
import dev.otectus.mcakingdoms.external.ExternalSettlementData;
import dev.otectus.mcakingdoms.external.ProviderStatus;
import dev.otectus.mcakingdoms.external.Settlements;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.*;

import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

/**
 * Kingdom Tasks for other mods' settlements (Millénaire villages, MineColonies colonies): which settlement governs the
 * place you stand, by any source, and pledging a colony you own to a kingdom. Nothing here changes the other mod.
 */
final class ExternalTasks {
    private ExternalTasks() {
    }

    static Component x(String key, String fallback, Object... args) {
        return tr("external.mcakingdoms." + key, fallback, args);
    }

    static Component provider(ResourceLocation id) {
        return x("provider_name." + id.getPath(), id.toString());
    }

    /** How an affiliation was decided, in players' words. */
    static Component how(ExternalSettlement.Affiliation affiliation) {
        return x("affiliation." + affiliation.name().toLowerCase(Locale.ROOT), switch (affiliation) {
            case NONE -> "no kingdom";
            case MAPPED -> "by its culture";
            case BIOME -> "by its land";
            case DECLARED -> "pledged";
            case OWNER -> "its owner's residence";
        });
    }

    static Component affiliation(net.minecraft.server.MinecraftServer server, ExternalSettlement settlement) {
        return settlement.kingdom().<Component>map(k -> x("affiliation.line", "%s (%s)", Names.kingdomName(server, k.toString()), how(settlement.affiliation())))
                .orElse(x("affiliation.none", "No kingdom"));
    }

    static void init() {
        add(new Task("external.here", "Settlements", "Settlement here, any source",
                "Which settlement governs where you stand, whichever mod keeps it (MCA: Kingdoms, Millénaire, MineColonies), with its kingdom, leaders and your reputation. Read-only.",
                false, false, List.of(), c -> "", c -> {
                    var lines = new ArrayList<Object>();
                    var here = Settlements.resolve(c.player.serverLevel(), c.player.blockPosition());
                    if (here.isEmpty()) { lines.add(x("here.none", "You are not inside any recognized settlement.")); return lines; }
                    var s = here.get();
                    Settlements.discover(c.player, s);
                    if (s.isNative()) {
                        lines.add(x("here.native", "%s, a settlement of %s, kept by MCA: Kingdoms.", s.displayName(), Names.kingdomName(c.server(), s.kingdom().orElseThrow().toString())));
                        return lines;
                    }
                    var e = s.external().orElseThrow();
                    lines.add(x("here.external", "%s, kept by %s.", e.displayName(), provider(e.provider())));
                    if (!e.kindLabel().isEmpty()) lines.add(x("here.kind", "People: %s.", e.kindLabel()));
                    lines.add(x("here.kingdom", "Kingdom: %s.", affiliation(c.server(), e)));
                    if (!e.leaders().isEmpty()) lines.add(x("here.leaders", "Leaders: %s.", String.join(", ", e.leaders())));
                    ExternalSettlementsApi.provider(e).ifPresent(p -> p.reputation(c.player, e).ifPresent(value -> lines.add(x("here.reputation", "Your reputation there: %s%s.", value,
                            p.reputationLabel(c.player, e).map(label -> (Object) Component.literal(" (").append(Component.translatableWithFallback(label, label)).append(")")).orElse("")))));
                    lines.add(x("here.autonomous", "Its own mod governs it: MCA: Kingdoms records it for names, the Ledger and maps, but recognizes no settlement, runs no government and builds nothing inside it."));
                    return lines;
                }));
        add(new Task("external.pledge", "Settlements", "Pledge a colony",
                "For the owner of the MineColonies colony you stand in (or an operator): choose its kingdom, or No kingdom. MineColonies is unchanged and the kingdom gains no authority over it.",
                false, true, List.of(pick("kingdom", "Kingdom", ExternalTasks::kingdoms)),
                c -> colony(c).flatMap(e -> ExternalSettlementData.get(c.server()).declaration(e.id())).map(d -> d.kingdom().toString()).orElse("none"),
                c -> {
                    var colony = colony(c).orElseThrow(() -> Keyed.refuse("external.mcakingdoms.refusal.no_colony", "Stand inside a MineColonies colony."));
                    var provider = MinecoloniesProvider.instance().orElseThrow(() -> Keyed.refuse("external.mcakingdoms.refusal.unavailable", "MineColonies colonies are not available on this server."));
                    Keyed.require(dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.on(dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.MINECOLONIES_DECLARED, true),
                            "external.mcakingdoms.refusal.pledges_off", "Pledging colonies is turned off on this server.");
                    Keyed.require(provider.owns(c.player, colony) || c.player.hasPermissions(2), "external.mcakingdoms.refusal.not_owner", "Only the colony's owner or an operator can pledge it.");
                    String value = c.text("kingdom");
                    Optional<ResourceLocation> kingdom = value.equals("none") ? Optional.empty() : Optional.of(c.id("kingdom"));
                    kingdom.ifPresent(k -> Keyed.require(McaKingdomsApi.get(c.server()).getKingdom(k).map(v -> v.defined()).orElse(false),
                            "external.mcakingdoms.refusal.unknown_kingdom", "That kingdom is not defined on this server."));
                    var data = ExternalSettlementData.get(c.server());
                    Keyed.require(data.declare(colony.id(), kingdom, c.player.getUUID(), c.server().overworld().getGameTime()),
                            "external.mcakingdoms.refusal.save_failed", "The pledge could not be recorded, so nothing changed.");
                    ExternalRuntime.invalidate();
                    return Outcome.applied(kingdom.isEmpty() ? x("pledge.withdrawn", "%s is no longer pledged to a kingdom.", colony.displayName())
                            : x("pledge.done", "%s is now pledged to %s.", colony.displayName(), c.choice("kingdom").shown()), colony.id().toString());
                }));
        effects("external.pledge", c -> colony(c).<List<Object>>map(e -> List.of(x("pledge.effect", "%s keeps its name, owner, officers and claim; only its kingdom affiliation in MCA: Kingdoms changes.", e.displayName())))
                .orElse(List.of(x("refusal_text.no_colony", "Stand inside a MineColonies colony."))));
    }

    private static List<Choice> kingdoms(Context c) {
        var out = new ArrayList<Choice>();
        out.add(Choice.of("none", x("affiliation.none", "No kingdom")));
        out.addAll(c.choices("kingdom"));
        return out;
    }

    private static Optional<ExternalSettlement> colony(Context c) {
        return MinecoloniesProvider.instance().filter(p -> p.available())
                .flatMap(p -> p.at(c.player.serverLevel(), c.player.blockPosition()));
    }

    private static Component status(ProviderStatus status, String name) {
        return switch (status.readiness()) {
            case ABSENT -> x("health.absent", "%s: not installed.", name);
            case READY -> status.reason().isEmpty() ? x("health.ready", "%s %s: its settlements are read.", name, status.version())
                    : x("health.ready_note", "%s %s: its settlements are read (%s).", name, status.version(), status.reason());
            case DISABLED -> x("health.disabled", "%s %s: turned off (%s).", name, status.version(), status.reason());
            case UNSUPPORTED -> x("health.unsupported", "%s %s: unavailable: %s.", name, status.version(), status.reason());
        };
    }

    /** Operator lines for Server health: each provider's state, counts, the culture mapping and skipped recognitions. */
    static List<Component> health(net.minecraft.server.MinecraftServer server) {
        var lines = new ArrayList<Component>();
        lines.add(status(MillenaireProvider.status(), "Millénaire"));
        lines.add(status(MinecoloniesProvider.status(), "MineColonies"));
        lines.add(status(dev.otectus.mcakingdoms.compat.valarian.ValarianProvider.status(), "Valarian Conquest"));
        var wn = dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge.status(server);
        lines.add(switch (wn.availability()) {
            case ABSENT -> x("health.absent", "%s: not installed.", "Warring Nations");
            case READY -> x("health.warringnations.ready", "Warring Nations %s: read-only political context active (%s nation(s), %s active war(s)).",
                    wn.version(), dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge.nations(server).size(),
                    dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge.activeWars(server).size());
            case DISABLED -> x("health.disabled", "%s %s: turned off (%s).", "Warring Nations", wn.version(), wn.diagnostic());
            default -> x("health.unsupported", "%s %s: unavailable: %s.", "Warring Nations", wn.version().isEmpty() ? "-" : wn.version(), wn.diagnostic());
        });
        int count = 0;
        for (var level : server.getAllLevels()) count += ExternalSettlementsApi.all(level).size();
        if (!ExternalSettlementsApi.providers().isEmpty())
            lines.add(x("health.counts", "Other peoples' settlements known: %s; automatic recognitions left to their own mods since start: %s.", count, Settlements.vetoedCount()));
        var mapping = MillenaireCultures.INSTANCE.current();
        if (MillenaireProvider.status().readiness() != ProviderStatus.Readiness.ABSENT)
            lines.add(x("health.cultures", "Millénaire culture mappings: %s cultures, %s village types; %s skipped file(s).", mapping.cultures().size(), mapping.villageTypes().size(), mapping.problems().size()));
        return lines;
    }
}
