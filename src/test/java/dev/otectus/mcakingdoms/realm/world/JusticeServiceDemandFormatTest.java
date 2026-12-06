package dev.otectus.mcakingdoms.realm.world;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Arrest demands use plain white speaker attribution and grey spoken text with no angle brackets. */
class JusticeServiceDemandFormatTest {

    @Test
    void formatArrestDemandUsesPlainWhiteNameAndGrayBody() {
        Component text = JusticeService.formatArrestDemand(Component.literal("Alden"), "Stormhaven");
        String rendered = text.getString();
        assertFalse(rendered.contains("<") || rendered.contains(">"));
        assertTrue(rendered.startsWith("Alden: In the name of Stormhaven"), rendered);

        assertEquals(3, text.getSiblings().size());
        Component nameSibling = text.getSiblings().get(0);
        assertEquals("Alden", nameSibling.getString());
        assertNull(nameSibling.getStyle().getColor());
        assertFalse(nameSibling.getStyle().isBold());

        Component colonSibling = text.getSiblings().get(1);
        assertEquals(": ", colonSibling.getString());
        assertNull(colonSibling.getStyle().getColor());

        Component bodySibling = text.getSiblings().get(2);
        assertTrue(bodySibling.getString().startsWith("In the name of Stormhaven"));
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY), bodySibling.getStyle().getColor());
    }
}
