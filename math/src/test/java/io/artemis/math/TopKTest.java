package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TopKTest {

    @Test
    void equalsSortingAllEntriesWithManyTies() {
        // TST-003 U-10, REQ-004 AC6, AC10
        Random random = new Random(10);
        for (int round = 0; round < 200; round++) {
            int k = 1 + random.nextInt(20);
            int limit = random.nextInt(30);
            List<TopK.Entry> entries = new ArrayList<>();
            int count = random.nextInt(300);
            for (int i = 0; i < count; i++) {
                entries.add(new TopK.Entry(random.nextInt(6) * 0.5, i));
            }
            Collections.shuffle(entries, random);
            TopK top = new TopK(k, limit);
            for (TopK.Entry e : entries) {
                top.offer(e.distance(), e.row());
            }
            assertEquals(expected(entries, k, limit), top.result(), "k=" + k + " limit=" + limit);
        }
    }

    @Test
    void theLimitOfTiesCutsByRowNumber() {
        // TST-003 U-10
        TopK top = new TopK(2, 10_000);
        for (long row = 20_000; row >= 0; row--) {
            top.offer(1.0, row);
        }
        List<TopK.Entry> result = top.result();
        assertEquals(10_002, result.size());
        assertEquals(0, result.get(0).row());
        assertEquals(10_001, result.get(result.size() - 1).row());
    }

    @Test
    void mergesInEveryOrderGiveTheSameResult() {
        // TST-003 U-10, REQ-004 AC6
        Random random = new Random(11);
        List<List<TopK.Entry>> parts = new ArrayList<>();
        List<TopK.Entry> all = new ArrayList<>();
        long row = 0;
        for (int p = 0; p < 4; p++) {
            List<TopK.Entry> part = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                TopK.Entry e = new TopK.Entry(random.nextInt(5), row++);
                part.add(e);
                all.add(e);
            }
            parts.add(part);
        }
        List<TopK.Entry> expected = expected(all, 7, 5);
        for (List<Integer> order : permutations(List.of(0, 1, 2, 3))) {
            TopK merged = new TopK(7, 5);
            for (int index : order) {
                TopK task = new TopK(7, 5);
                for (TopK.Entry e : parts.get(index)) {
                    task.offer(e.distance(), e.row());
                }
                merged.merge(task);
            }
            assertEquals(expected, merged.result(), "order " + order);
        }
    }

    @Test
    void refusesADistanceThatIsNotANumberAndTakesMinusZeroAsZero() {
        // TST-003 U-8, U-5
        TopK top = new TopK(3, 0);
        assertThrows(IllegalArgumentException.class, () -> top.offer(Double.NaN, 1));
        top.offer(-0.0, 5);
        top.offer(0.0, 4);
        assertEquals(List.of(new TopK.Entry(0.0, 4), new TopK.Entry(0.0, 5)), top.result());
        assertThrows(IllegalArgumentException.class, () -> new TopK(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new TopK(1, -1));
    }

    /** The result by its definition: the first k by distance then row, and up to limit more at the k-th distance. */
    private static List<TopK.Entry> expected(List<TopK.Entry> entries, int k, int limit) {
        List<TopK.Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingDouble(TopK.Entry::distance).thenComparingLong(TopK.Entry::row));
        if (sorted.size() <= k) {
            return sorted;
        }
        List<TopK.Entry> result = new ArrayList<>(sorted.subList(0, k));
        double last = sorted.get(k - 1).distance();
        for (int i = k; i < sorted.size() && result.size() < k + limit && sorted.get(i).distance() == last; i++) {
            result.add(sorted.get(i));
        }
        return result;
    }

    private static List<List<Integer>> permutations(List<Integer> items) {
        if (items.size() <= 1) {
            return List.of(items);
        }
        List<List<Integer>> all = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            List<Integer> rest = new ArrayList<>(items);
            Integer first = rest.remove(i);
            for (List<Integer> tail : permutations(rest)) {
                List<Integer> p = new ArrayList<>();
                p.add(first);
                p.addAll(tail);
                all.add(p);
            }
        }
        return all;
    }
}
