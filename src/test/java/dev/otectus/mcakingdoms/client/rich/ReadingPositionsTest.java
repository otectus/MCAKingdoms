package dev.otectus.mcakingdoms.client.rich;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ReadingPositionsTest {
    @Test void defersAnEntireRowAndRevealsTheLastControl() {
        var positions = new ReadingPositions(62, 110, List.of(11, 25, 48, 69, 72, 110), List.of());
        assertEquals(48, positions.bottom(0), "A viewport ending at 62 defers the entire 48–69 row");
        assertEquals(48, positions.limit());
        assertEquals(110, positions.bottom(positions.limit()));
        assertEquals(48, positions.reveal(0, 72, 110));
        assertEquals(2, positions.pageCount());
    }

    @Test void usesLineBreaksOnlyWhenAGroupCannotFit() {
        var compact = new ReadingPositions(35, 96, List.of(72), List.of(11, 22, 33, 44, 55, 66));
        assertEquals(33, compact.bottom(0));
        assertEquals(66, compact.limit());
        assertEquals(96, compact.bottom(compact.limit()));
        var wide = new ReadingPositions(80, 96, List.of(72), List.of(11, 22, 33, 44, 55, 66));
        assertEquals(72, wide.bottom(0));
    }

    @Test void pagingOverManyUnevenRowsLosesNoneAndClamps() {
        var cuts = IntStream.rangeClosed(1, 240).map(x -> 13 * x + (x % 2) * 4).boxed().toList();
        var positions = new ReadingPositions(154, cuts.get(cuts.size() - 1), cuts, List.of());
        int scroll = 0;
        for (int page = 1; page < positions.pageCount(); page++) {
            int next = positions.page(scroll, 1);
            assertTrue(next > scroll);
            assertTrue(next <= positions.bottom(scroll), "The next page cannot skip over deferred content");
            assertEquals(page, positions.pageIndex(next));
            scroll = next;
        }
        assertEquals(positions.limit(), scroll);
        assertEquals(scroll, positions.nearest(Integer.MAX_VALUE));
        assertEquals(0, positions.nearest(-1));
        assertEquals(0, new ReadingPositions(40, 40, List.of(20), List.of()).limit());
    }
}
