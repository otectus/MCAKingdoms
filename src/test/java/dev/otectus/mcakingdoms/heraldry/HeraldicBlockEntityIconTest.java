package dev.otectus.mcakingdoms.heraldry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class HeraldicBlockEntityIconTest {

    @Test
    void normalizesShortSigilAndLegacyTexturePath() {
        assertEquals("mcakingdoms:crown", HeraldicBlockEntity.normalizeIcon("mcakingdoms:crown"));
        assertEquals("mcakingdoms:crown", HeraldicBlockEntity.normalizeIcon("mcakingdoms:textures/gui/heraldry/crown.png"));
        assertEquals("custom:oak_crest-2", HeraldicBlockEntity.normalizeIcon("custom:textures/gui/heraldry/oak_crest-2.png"));
    }

    @Test
    void rejectsTraversalAndMalformedPaths() {
        assertEquals("", HeraldicBlockEntity.normalizeIcon(null));
        assertEquals("", HeraldicBlockEntity.normalizeIcon(""));
        assertEquals("", HeraldicBlockEntity.normalizeIcon("mcakingdoms:textures/gui/heraldry/../crown.png"));
        assertEquals("", HeraldicBlockEntity.normalizeIcon("mcakingdoms:textures/item/crown.png"));
        assertEquals("", HeraldicBlockEntity.normalizeIcon("mcakingdoms:InvalidStem"));
    }
}
