package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.FiscalModel;

/**
 * Combines a realm's published fiscal ordinance with the server's live law limits (SPEC-10 / LR-10).
 * Seizure, arrest and outlawry require both the ordinance and the server configuration to allow them,
 * so changing a server switch takes effect immediately across every realm without rewriting ordinances.
 */
public final class LawPolicy {
    private LawPolicy() {
    }

    public record Effective(boolean seizure, boolean arrest, boolean outlawry) { }

    public static Effective effective(FiscalModel.Ordinance ordinance) {
        return effective(
                ordinance,
                RealmConfig.get(RealmConfig.SEIZURE, true),
                RealmConfig.get(RealmConfig.ARREST, true),
                RealmConfig.get(RealmConfig.OUTLAWRY, true));
    }

    public static Effective effective(FiscalModel.Ordinance ordinance,
                                      boolean configSeizure,
                                      boolean configArrest,
                                      boolean configOutlawry) {
        boolean seizure = (ordinance == null || ordinance.seizure) && configSeizure;
        boolean arrest = (ordinance == null || ordinance.arrest) && configArrest;
        boolean outlawry = (ordinance == null || ordinance.outlawry) && configOutlawry;
        return new Effective(seizure, arrest, outlawry);
    }
}
