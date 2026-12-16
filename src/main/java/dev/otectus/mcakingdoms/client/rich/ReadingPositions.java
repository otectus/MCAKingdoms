package dev.otectus.mcakingdoms.client.rich;

import java.util.Arrays;
import java.util.Collection;
import java.util.NavigableSet;
import java.util.TreeSet;

/** Measured boundaries shared by painting, hit testing and every way of moving through a pane. */
final class ReadingPositions {
    private final int extent;
    private final int[] cuts;
    private final int[] pages;
    private final int limit;

    ReadingPositions(int extent, int content, Collection<Integer> preferred, Collection<Integer> fallback) {
        this.extent = Math.max(1, extent);
        NavigableSet<Integer> edges = new TreeSet<>(preferred);
        edges.add(0);
        edges.add(content);
        for (int start : edges.stream().mapToInt(Integer::intValue).toArray()) {
            Integer end = edges.higher(start);
            if (end != null && end - start > this.extent) {
                fallback.stream().filter(y -> y > start && y < end).forEach(edges::add);
            }
        }
        // Images and custom pieces can be taller than an entire viewport.
        for (int start : edges.stream().mapToInt(Integer::intValue).toArray()) {
            Integer end = edges.higher(start);
            if (end == null) break;
            for (int y = start + this.extent; y < end; y += this.extent) edges.add(y);
        }
        cuts = edges.stream().mapToInt(Integer::intValue).toArray();
        limit = ceil(Math.max(0, content - this.extent));
        var starts = new java.util.ArrayList<Integer>();
        starts.add(0);
        for (int top = 0; top < limit;) {
            top = Math.min(limit, bottom(top));
            starts.add(top);
        }
        pages = starts.stream().mapToInt(Integer::intValue).toArray();
    }

    int limit() { return limit; }
    int bottom(int top) { return floor(top + extent); }
    int pageCount() { return pages.length; }
    int pageIndex(int top) { return lowerIndex(pages, top); }
    int page(int top, int direction) {
        int index = pageIndex(top);
        if (direction > 0) index++;
        else if (top == pages[index]) index--;
        return pages[Math.max(0, Math.min(index, pages.length - 1))];
    }

    int next(int top, int delta) {
        if (delta > 0) return Math.min(limit, Math.max(higher(top), floor(top + delta)));
        if (delta < 0) return Math.max(0, Math.min(floor(top - 1), ceil(top + delta)));
        return top;
    }

    int nearest(int y) {
        int below = floor(y), above = ceil(y);
        return Math.min(limit, y - below <= above - y ? below : above);
    }

    int reveal(int top, int first, int last) {
        if (first >= top && last <= bottom(top)) return top;
        if (first < top) return Math.min(limit, floor(first));
        return Math.min(limit, ceil(ceil(last) - extent));
    }

    private int floor(int y) { return cuts[lowerIndex(cuts, y)]; }
    private int ceil(int y) {
        int index = lowerIndex(cuts, y);
        return cuts[index] >= y ? cuts[index] : cuts[Math.min(index + 1, cuts.length - 1)];
    }
    private int higher(int y) { return cuts[Math.min(lowerIndex(cuts, y) + 1, cuts.length - 1)]; }

    private static int lowerIndex(int[] values, int y) {
        int index = Arrays.binarySearch(values, y);
        return index >= 0 ? index : Math.max(0, -index - 2);
    }
}
