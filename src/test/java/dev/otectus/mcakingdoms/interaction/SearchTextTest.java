package dev.otectus.mcakingdoms.interaction;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class SearchTextTest {

    @Test
    void wordPrefixPreventsFalsePositiveSubstringMatches() {
        var warTokens = SearchText.tokens("war");
        assertFalse(SearchText.matches(warTokens, SearchText.normalize("Collect job rewards")));
        assertFalse(SearchText.matches(warTokens, SearchText.normalize("Steward of the hall")));
        assertTrue(SearchText.matches(warTokens, SearchText.normalize("Declare war")));
        assertTrue(SearchText.matches(warTokens, SearchText.normalize("Warfare campaigns")));
    }

    @Test
    void lightStemmingMatchesInflectionsAndPlurals() {
        assertTrue(SearchText.matches(SearchText.tokens("taxes"), SearchText.normalize("My tax bill")));
        assertTrue(SearchText.matches(SearchText.tokens("tax"), SearchText.normalize("Property taxation")));
        assertTrue(SearchText.matches(SearchText.tokens("armies"), SearchText.normalize("Muster army")));
        assertTrue(SearchText.matches(SearchText.tokens("building"), SearchText.normalize("Build a bridge")));
        assertTrue(SearchText.matches(SearchText.tokens("impuestos"), SearchText.normalize("Pagar impuesto")));
        assertTrue(SearchText.matches(SearchText.tokens("impostos"), SearchText.normalize("Pagar tributo e imposto")));
        assertTrue(SearchText.matches(SearchText.tokens("eleições"), SearchText.normalize("Abrir eleicao e voto")));
    }

    @Test
    void operatorIdsAndCjkSubstringsRemainSearchable() {
        assertTrue(SearchText.matches(SearchText.tokens("jobs.list"), SearchText.normalize("jobs.list")));
        assertTrue(SearchText.matches(SearchText.tokens("钱袋"), SearchText.normalize("管理你的钱箱与钱袋")));
        assertTrue(SearchText.matches(SearchText.tokens("bed"), SearchText.normalize("Register your residence")));
    }

    @Test
    void ranksTitleAheadOfAliasAheadOfCategoryAndAnywhere() {
        assertEquals(SearchText.Rank.TITLE, SearchText.rank(
                SearchText.tokens("taxes"),
                List.of("My taxes"),
                List.of("pay duty"),
                List.of("Places"),
                List.of("Settle bills")));
        assertEquals(SearchText.Rank.ALIAS, SearchText.rank(
                SearchText.tokens("purse"),
                List.of("Fund settlement chest"),
                List.of("purse, strongbox"),
                List.of("Places"),
                List.of("Deposit coins")));
    }
}
