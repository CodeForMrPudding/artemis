package io.artemis.math;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * The best k distances with their row numbers, and every entry whose distance equals the k-th,
 * up to a limit of ties (DES-003, "Exact top-k").
 *
 * <p>Entries are ordered by distance, then by row number. The result is the first k entries in
 * that order, and after them the entries whose distance equals the k-th, at most
 * {@code tieLimit} more. Past the limit, ties are cut by row number. The result depends only on
 * the entries offered, so merging several {@code TopK} in any order gives the result of one over
 * all entries, and the number of tasks never changes a result.
 *
 * <p>A {@code TopK} belongs to one task; it is not safe from several threads.
 */
public final class TopK {

    /** One entry: a distance, smaller for more similar vectors, and its row number. */
    public record Entry(double distance, long row) {
    }

    private static final Comparator<Entry> ORDER =
            Comparator.comparingDouble(Entry::distance).thenComparingLong(Entry::row);

    private final int k;
    private final int tieLimit;
    private final TreeSet<Entry> best = new TreeSet<>(ORDER);
    private final TreeSet<Entry> ties = new TreeSet<>(ORDER);

    /**
     * @param k how many best entries to keep, at least 1
     * @param tieLimit how many entries equal to the k-th to keep beyond k, at least 0
     */
    public TopK(int k, int tieLimit) {
        if (k < 1) {
            throw new IllegalArgumentException("k is " + k + ", min is 1");
        }
        if (tieLimit < 0) {
            throw new IllegalArgumentException("tieLimit is " + tieLimit + ", min is 0");
        }
        this.k = k;
        this.tieLimit = tieLimit;
    }

    /**
     * Offers an entry. −0.0 is taken as 0.0 (DES-003, Order).
     *
     * @throws IllegalArgumentException when {@code distance} is not a number
     */
    public void offer(double distance, long row) {
        if (Double.isNaN(distance)) {
            throw new IllegalArgumentException("distance of row " + row + " is not a number");
        }
        Entry entry = new Entry(distance + 0.0, row);
        if (best.size() < k) {
            best.add(entry);
            return;
        }
        Entry last = best.last();
        if (ORDER.compare(entry, last) < 0) {
            best.add(entry);
            Entry removed = best.pollLast();
            double newLast = best.last().distance();
            if (newLast < removed.distance()) {
                ties.clear();
            } else {
                ties.add(removed);
                trimTies();
            }
        } else if (entry.distance() == last.distance()) {
            ties.add(entry);
            trimTies();
        }
    }

    /**
     * Fast check for callers that compute many distances: whether an entry at {@code distance}
     * could still enter. Offering one that could not changes nothing.
     */
    public boolean couldAccept(double distance) {
        return best.size() < k || distance + 0.0 <= best.last().distance();
    }

    private void trimTies() {
        while (ties.size() > tieLimit) {
            ties.pollLast();
        }
    }

    /** Offers every entry that {@code other} keeps; the result is as if one {@code TopK} saw all. */
    public void merge(TopK other) {
        for (Entry entry : other.best) {
            offer(entry.distance(), entry.row());
        }
        for (Entry entry : other.ties) {
            offer(entry.distance(), entry.row());
        }
    }

    /** The kept entries, best first: by distance, then by row number. */
    public List<Entry> result() {
        List<Entry> result = new ArrayList<>(best.size() + ties.size());
        result.addAll(best);
        result.addAll(ties);
        return result;
    }

    public int size() {
        return best.size() + ties.size();
    }
}
