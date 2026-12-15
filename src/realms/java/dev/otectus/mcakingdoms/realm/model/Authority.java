package dev.otectus.mcakingdoms.realm.model;

import dev.otectus.mcakingdoms.realm.model.Polity.Power;
import dev.otectus.mcakingdoms.realm.model.Polity.Role;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who may do what (handoff 5.3). Every role has distinct powers and a spending limit: a clerk may prepare an assessment
 * but cannot invent taxes; a marshal cannot spend the relief reserve; a spymaster cannot pardon. The ruler holds every
 * power. Datapack {@code official_roles} may replace the defaults; {@link #powers} reads the active table.
 */
public final class Authority {
    private Authority() {
    }

    /** One role's powers and daily spending limit (minor units; -1 = unlimited within appropriations). */
    public record RoleTerms(Set<Power> powers, long dailyLimit, java.util.List<String> legacyOffices) { }

    private static volatile Map<Role, RoleTerms> table = defaults();

    public static Map<Role, RoleTerms> defaults() {
        Map<Role, RoleTerms> t = new EnumMap<>(Role.class);
        t.put(Role.RULER, new RoleTerms(EnumSet.allOf(Power.class), -1, java.util.List.of("mcakingdoms:leader")));
        t.put(Role.REGENT, new RoleTerms(EnumSet.complementOf(EnumSet.of(Power.VASSALAGE, Power.PARDON)), -1, java.util.List.of()));
        t.put(Role.STEWARD, new RoleTerms(EnumSet.of(Power.FISCAL_POLICY, Power.ASSESS, Power.APPROPRIATE, Power.STORE_MANAGE, Power.TRADE, Power.SPEND_RELIEF), 64,
                java.util.List.of("mcakingdoms:chancellor", "mcakingdoms:local_steward")));
        t.put(Role.TREASURER, new RoleTerms(EnumSet.of(Power.APPROPRIATE, Power.STORE_MANAGE, Power.COLLECT), 32, java.util.List.of()));
        t.put(Role.CLERK, new RoleTerms(EnumSet.of(Power.ASSESS), 0, java.util.List.of("mcakingdoms:keeper_of_records", "mcakingdoms:herald")));
        t.put(Role.COLLECTOR, new RoleTerms(EnumSet.of(Power.COLLECT, Power.ENFORCE), 0, java.util.List.of()));
        t.put(Role.QUARTERMASTER, new RoleTerms(EnumSet.of(Power.STORE_MANAGE, Power.TRADE), 48, java.util.List.of()));
        t.put(Role.MARSHAL, new RoleTerms(EnumSet.of(Power.MILITARY, Power.DETAIN), 48, java.util.List.of()));
        t.put(Role.ENVOY, new RoleTerms(EnumSet.of(Power.DIPLOMACY), 16, java.util.List.of("mcakingdoms:envoy")));
        t.put(Role.SPYMASTER, new RoleTerms(EnumSet.of(Power.INTELLIGENCE), 32, java.util.List.of()));
        t.put(Role.MAGISTRATE, new RoleTerms(EnumSet.of(Power.JUSTICE, Power.ENFORCE, Power.DETAIN), 16, java.util.List.of()));
        t.put(Role.MASTER_BUILDER, new RoleTerms(EnumSet.of(Power.BUILD, Power.STORE_MANAGE), 64, java.util.List.of()));
        t.put(Role.WARDEN, new RoleTerms(EnumSet.of(Power.DETAIN), 0, java.util.List.of()));
        return t;
    }

    public static void install(Map<Role, RoleTerms> replacement) {
        Map<Role, RoleTerms> merged = new EnumMap<>(defaults());
        merged.putAll(replacement);
        table = merged;
    }

    public static Map<Role, RoleTerms> table() {
        return table;
    }

    public static Set<Power> powers(Role role) {
        RoleTerms terms = table.get(role);
        return terms == null ? Set.of() : terms.powers();
    }

    /** The native-court roles {@code person} holds in {@code realm}. */
    public static Set<Role> courtRoles(Polity.Realm realm, UUID person) {
        Set<Role> out = EnumSet.noneOf(Role.class);
        if (person == null) return out;
        var court = realm.court;
        if (court.ruler != null && person.equals(court.ruler.id)) out.add(Role.RULER);
        if (court.regent != null && person.equals(court.regent.id)) out.add(Role.REGENT);
        for (var e : court.officials.entrySet()) if (e.getValue() != null && person.equals(e.getValue().id)) out.add(e.getKey());
        return out;
    }

    public static Set<Power> powersOf(Set<Role> roles) {
        Set<Power> out = EnumSet.noneOf(Power.class);
        for (Role r : roles) out.addAll(powers(r));
        return out;
    }

    /** The role a legacy (0.3.1) office definition maps to, or null. */
    public static Role legacyRole(String officeDefinition) {
        for (var e : table.entrySet()) if (e.getValue().legacyOffices().contains(officeDefinition)) return e.getKey();
        return null;
    }

    /** Which role is responsible for a power when the court must name someone (falls back to the ruler). */
    public static Role responsible(Power power) {
        Map<Power, Role> preferred = new LinkedHashMap<>();
        preferred.put(Power.ASSESS, Role.CLERK);
        preferred.put(Power.COLLECT, Role.COLLECTOR);
        preferred.put(Power.ENFORCE, Role.COLLECTOR);
        preferred.put(Power.FISCAL_POLICY, Role.STEWARD);
        preferred.put(Power.APPROPRIATE, Role.TREASURER);
        preferred.put(Power.STORE_MANAGE, Role.QUARTERMASTER);
        preferred.put(Power.TRADE, Role.QUARTERMASTER);
        preferred.put(Power.BUILD, Role.MASTER_BUILDER);
        preferred.put(Power.MILITARY, Role.MARSHAL);
        preferred.put(Power.DIPLOMACY, Role.ENVOY);
        preferred.put(Power.INTELLIGENCE, Role.SPYMASTER);
        preferred.put(Power.JUSTICE, Role.MAGISTRATE);
        preferred.put(Power.DETAIN, Role.WARDEN);
        return preferred.getOrDefault(power, Role.RULER);
    }
}
