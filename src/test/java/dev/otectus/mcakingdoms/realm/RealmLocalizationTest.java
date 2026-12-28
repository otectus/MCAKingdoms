package dev.otectus.mcakingdoms.realm;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.interaction.PlayerWords;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.world.RealmText;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Living Realms localization regressions isolated under {@code realm/} so {@code standaloneTest}
 * remains free of optional realms classes.
 */
class RealmLocalizationTest {

    @Test
    void composedRealmRoleAndPetitionFamiliesExistInEnglish() throws IOException {
        JsonObject lang = JsonParser.parseString(
                Files.readString(Path.of("src/main/resources/assets/mcakingdoms/lang/en_us.json"))).getAsJsonObject();
        Set<String> missing = new TreeSet<>();
        for (Polity.Role role : Polity.Role.ORDINARY) {
            String id = role.name().toLowerCase(Locale.ROOT);
            String appointedKey = "realm.mcakingdoms.petition.granted.appointed." + id;
            if (!lang.has(appointedKey)) missing.add(appointedKey);
            String enumKey = "realm.mcakingdoms.enum.role." + id;
            if (!lang.has(enumKey)) missing.add(enumKey);
        }
        for (Conflict.PetitionKind kind : Conflict.PetitionKind.values()) {
            String key = "realm.mcakingdoms.petition." + kind.name().toLowerCase(Locale.ROOT);
            if (!lang.has(key)) missing.add(key);
        }
        assertTrue(missing.isEmpty(), "Missing Living Realms translation keys: " + missing);
    }

    @Test
    void realmTextResolvesPowerRefusalsAndStoredNewsArgumentsWithoutClientLanguage() {
        String formattedRefusal = PlayerWords.resolveComponent(
                RealmText.t(
                        "realm.mcakingdoms.refusal.power",
                        "You do not hold an office of this realm that may do this (%s).",
                        RealmText.label(Polity.Power.APPOINT)));
        assertFalse(formattedRefusal.contains("%s"), "Unresolved format placeholder leaked: " + formattedRefusal);
        assertFalse(formattedRefusal.contains("realm.mcakingdoms."), "Raw key leaked: " + formattedRefusal);

        String newsLine = PlayerWords.resolveComponent(
                RealmText.stored(
                        "realm.mcakingdoms.news.official_appointed",
                        List.of("Alice", "master_builder", "Serenum")));
        assertEquals("Alice was appointed Master builder of Serenum.", newsLine);
    }
}
