import java.util.Arrays;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.IntStream;
import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * A trial of the search graph of DES-004 (CR-002). It measures how fast a graph is built, and recall and cost of
 * searches, also with a filter, with deleted rows and after a merge. It is not the code of Artemis.
 *
 * <p>The data is artificial: groups of points that vary in {@code LATENT} directions, placed in {@code dim} dimensions
 * and scaled to length 1. Real embeddings may give other numbers.
 *
 * <p>Run one at a time: {@code java -Xmx3g -XX:ActiveProcessorCount=6 --add-modules jdk.incubator.vector
 * tools/index-trial/IndexTrial.java <rows> <dim> <threads> <floats|bytes> <candidates while building>}.
 * With {@code bytes}, graph and walk use a copy with one byte for each component, and floats decide the final order.
 */
public final class IndexTrial {

    static final int M = 16, K = 10, LATENT = 48, QUERIES = 300;
    static final float SPREAD = 1.0f; // larger means that groups overlap more and the data is harder
    static final VectorSpecies<Float> S = FloatVector.SPECIES_256;

    static int n, dim, EF_BUILD;
    static boolean bytes;
    static byte[] codes;
    static float[] scales;
    static float[] data;
    static float[][] queries;

    /** Dot product in 32 lanes without fused multiply-add, the shape ADR-014 fixes. */
    static float dot(float[] a, int x, float[] b, int y) {
        FloatVector s0 = FloatVector.zero(S), s1 = s0, s2 = s0, s3 = s0;
        for (int i = 0; i < dim; i += 32) {
            s0 = s0.add(FloatVector.fromArray(S, a, x + i).mul(FloatVector.fromArray(S, b, y + i)));
            s1 = s1.add(FloatVector.fromArray(S, a, x + i + 8).mul(FloatVector.fromArray(S, b, y + i + 8)));
            s2 = s2.add(FloatVector.fromArray(S, a, x + i + 16).mul(FloatVector.fromArray(S, b, y + i + 16)));
            s3 = s3.add(FloatVector.fromArray(S, a, x + i + 24).mul(FloatVector.fromArray(S, b, y + i + 24)));
        }
        return s0.add(s1).add(s2.add(s3)).reduceLanes(VectorOperators.ADD);
    }

    static int dot(byte[] a, int x, byte[] b, int y) {
        IntVector s0 = IntVector.zero(IntVector.SPECIES_256), s1 = s0;
        for (int i = 0; i < dim; i += 16) {
            ShortVector p = ((ShortVector) ByteVector.fromArray(ByteVector.SPECIES_128, a, x + i).castShape(ShortVector.SPECIES_256, 0))
                    .mul((ShortVector) ByteVector.fromArray(ByteVector.SPECIES_128, b, y + i).castShape(ShortVector.SPECIES_256, 0));
            s0 = s0.add((IntVector) p.castShape(IntVector.SPECIES_256, 0));
            s1 = s1.add((IntVector) p.castShape(IntVector.SPECIES_256, 1));
        }
        return s0.add(s1).reduceLanes(VectorOperators.ADD);
    }

    /** One byte for each component, scaled by the largest component of the vector. */
    static float encode(float[] from, int at, byte[] to, int target) {
        float max = 1e-30f;
        for (int d = 0; d < dim; d++) max = Math.max(max, Math.abs(from[at + d]));
        for (int d = 0; d < dim; d++) to[target + d] = (byte) Math.round(from[at + d] / max * 127);
        return max / 127;
    }

    static float between(int x, int y) {
        return 1 - (bytes ? dot(codes, x * dim, codes, y * dim) * scales[x] * scales[y] : dot(data, x * dim, data, y * dim));
    }

    /** A stored row or a query, to compare with rows. */
    record Probe(float[] q, int at, byte[] code, int codeAt, float scale) {
        static Probe row(int row) {
            return new Probe(data, row * dim, codes, row * dim, bytes ? scales[row] : 0);
        }

        static Probe query(float[] q) {
            byte[] code = new byte[dim];
            return new Probe(q, 0, code, 0, encode(q, 0, code, 0));
        }

        float to(int row) {
            return 1 - (bytes ? dot(code, codeAt, codes, row * dim) * scale * scales[row] : dot(q, at, data, row * dim));
        }
    }

    /** Keeps the closest or the farthest entries, as longs: distance in the high half, row in the low half. */
    static long pack(float distance, int row) {
        return ((long) Float.floatToIntBits(distance + 4f) << 32) | row; // distance + 4 is positive, so bits sort
    }

    static float distance(long packed) {
        return Float.intBitsToFloat((int) (packed >>> 32)) - 4f;
    }

    static final class Heap { // smallest first
        long[] a = new long[1024];
        int size;

        void add(long v) {
            if (size == a.length) a = Arrays.copyOf(a, size * 2);
            int i = size++;
            while (i > 0 && a[(i - 1) / 2] > v) { a[i] = a[(i - 1) / 2]; i = (i - 1) / 2; }
            a[i] = v;
        }

        long poll() {
            long top = a[0], v = a[--size];
            int i = 0;
            while (2 * i + 1 < size) {
                int c = 2 * i + 1;
                if (c + 1 < size && a[c + 1] < a[c]) c++;
                if (a[c] >= v) break;
                a[i] = a[c];
                i = c;
            }
            a[i] = v;
            return top;
        }
    }

    static final class Scratch {
        final int[] seen = new int[n];
        int mark;
        long compared;
        final Heap open = new Heap(), best = new Heap();
    }

    static final class Graph {
        final int[][][] links = new int[n][][]; // row, level, neighbours (first value is the count)
        volatile int entry = -1, top = -1;
        final LongAdder compared = new LongAdder();

        /** Finds ef close rows at one level. Rows outside keep are walked through but not returned. */
        long[] walk(Probe q, int[] from, int ef, int level, boolean[] keep, long budget, Scratch s) {
            s.mark++;
            s.open.size = s.best.size = 0;
            for (int row : from) {
                s.seen[row] = s.mark;
                long p = pack(q.to(row), row);
                s.compared++;
                s.open.add(p);
                if (keep == null || keep[row]) s.best.add(-p);
            }
            while (s.open.size > 0) {
                long next = s.open.poll();
                if (s.best.size >= ef && next > -s.best.a[0]) break;
                if (s.compared > budget) return null;
                int[][] levels = links[(int) next];
                int[] near = levels[level];
                int count = near[0];
                for (int i = 1; i <= count; i++) {
                    int row = near[i];
                    if (s.seen[row] == s.mark) continue;
                    s.seen[row] = s.mark;
                    long p = pack(q.to(row), row);
                    s.compared++;
                    if (s.best.size < ef || p < -s.best.a[0]) {
                        s.open.add(p);
                        if (keep == null || keep[row]) {
                            s.best.add(-p);
                            if (s.best.size > ef) s.best.poll();
                        }
                    }
                }
            }
            long[] out = new long[s.best.size];
            for (int i = out.length - 1; i >= 0; i--) out[i] = -s.best.poll();
            return out;
        }

        /** Keeps a candidate only when it is closer to the row than to every neighbour kept before. */
        int[] select(long[] sorted, int max, int slots, Scratch s) {
            int[] out = new int[slots + 1];
            for (long c : sorted) {
                if (out[0] == max) break;
                int row = (int) c;
                boolean good = true;
                for (int i = 1; i <= out[0] && good; i++) {
                    s.compared++;
                    good = between(row, out[i]) > distance(c);
                }
                if (good) out[++out[0]] = row;
            }
            return out;
        }

        void insert(int row, int level, Scratch s) {
            Probe me = Probe.row(row);
            int[][] mine = new int[level + 1][];
            for (int l = 0; l <= level; l++) mine[l] = new int[(l == 0 ? 2 * M : M) + 1];
            int[] from;
            int l;
            synchronized (this) {
                if (entry < 0) { links[row] = mine; entry = row; top = level; return; }
                from = new int[] {entry};
                l = top;
            }
            links[row] = mine;
            for (; l > level; l--) from = new int[] {(int) walk(me, from, 1, l, null, Long.MAX_VALUE, s)[0]};
            for (l = Math.min(l, level); l >= 0; l--) {
                long[] found = walk(me, from, EF_BUILD, l, null, Long.MAX_VALUE, s);
                found = Arrays.stream(found).filter(x -> (int) x != row).toArray();
                int slots = l == 0 ? 2 * M : M;
                int[] chosen = select(found, M, slots, s);
                synchronized (mine) { mine[l] = chosen; }
                for (int i = 1; i <= chosen[0]; i++) addLink(chosen[i], l, row, slots, s);
                from = Arrays.stream(found).mapToInt(x -> (int) x).toArray();
            }
            if (level > top) synchronized (this) { if (level > top) { entry = row; top = level; } }
        }

        void addLink(int to, int l, int row, int slots, Scratch s) {
            int[][] theirs = links[to];
            synchronized (theirs) {
                int[] old = theirs[l];
                int[] now;
                if (old[0] < slots) {
                    now = old.clone();
                    now[++now[0]] = row;
                } else {
                    long[] all = new long[slots + 1];
                    for (int i = 0; i < slots; i++) all[i] = pack(between(to, old[i + 1]), old[i + 1]);
                    all[slots] = pack(between(to, row), row);
                    s.compared += slots + 1;
                    Arrays.sort(all);
                    now = select(all, slots, slots, s);
                }
                theirs[l] = now;
            }
        }

        void build(int first, int last, int threads) {
            AtomicInteger next = new AtomicInteger(first);
            Thread[] workers = new Thread[threads];
            for (int t = 0; t < threads; t++) {
                workers[t] = new Thread(() -> {
                    Scratch s = new Scratch();
                    for (int row; (row = next.getAndIncrement()) < last; ) {
                        double u = new Random(row * 31L + 7).nextDouble();
                        insert(row, (int) (-Math.log(1 - u) / Math.log(M)), s);
                    }
                    compared.add(s.compared);
                });
                workers[t].start();
            }
            for (Thread w : workers) {
                try { w.join(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            }
        }

        /** Takes rows out and gives each row that lost links a choice among the links of the lost ones. */
        void remove(boolean[] keep) {
            Scratch s = new Scratch();
            int[][][] old = new int[n][][];
            for (int row = 0; row < n; row++) if (links[row] != null) old[row] = links[row].clone();
            for (int row = 0; row < n; row++) {
                if (links[row] == null || !keep[row]) continue;
                for (int l = 0; l < old[row].length; l++) {
                    int[] near = old[row][l];
                    PriorityQueue<Long> found = new PriorityQueue<>();
                    s.mark++;
                    s.seen[row] = s.mark;
                    boolean lost = false;
                    for (int i = 1; i <= near[0]; i++) {
                        int[] more = keep[near[i]] ? new int[] {1, near[i]} : old[near[i]][l];
                        lost |= !keep[near[i]];
                        for (int j = 1; j <= more[0]; j++) {
                            if (!keep[more[j]] || s.seen[more[j]] == s.mark) continue;
                            s.seen[more[j]] = s.mark;
                            found.add(pack(between(row, more[j]), more[j]));
                            s.compared++;
                        }
                    }
                    if (lost) {
                        int slots = l == 0 ? 2 * M : M;
                        links[row][l] = select(found.stream().mapToLong(x -> x).sorted().toArray(), slots, slots, s);
                    }
                }
            }
            for (int row = 0; row < n; row++) if (!keep[row]) links[row] = null;
            top = -1;
            for (int row = 0; row < n; row++) if (links[row] != null && links[row].length - 1 > top) { top = links[row].length - 1; entry = row; }
            compared.add(s.compared);
        }

        long[] search(float[] query, int ef, boolean[] keep, long budget, Scratch s) {
            Probe q = Probe.query(query);
            int[] from = {entry};
            for (int l = top; l > 0; l--) from = new int[] {(int) walk(q, from, 1, l, null, Long.MAX_VALUE, s)[0]};
            long[] found = walk(q, from, ef, 0, keep, budget, s);
            if (bytes && found != null) { // the floats decide among all candidates
                for (int i = 0; i < found.length; i++) found[i] = pack(1 - dot(query, 0, data, (int) found[i] * dim), (int) found[i]);
                Arrays.sort(found);
            }
            return found;
        }
    }

    static long[][] exact(boolean[] keep, int last) {
        return IntStream.range(0, QUERIES).parallel().mapToObj(i -> {
            Heap best = new Heap();
            for (int row = 0; row < last; row++) {
                if (keep != null && !keep[row]) continue;
                best.add(-pack(1 - dot(queries[i], 0, data, row * dim), row));
                if (best.size > K) best.poll();
            }
            return Arrays.stream(best.a, 0, best.size).map(x -> -x).sorted().toArray();
        }).toArray(long[][]::new);
    }

    static void report(String name, Graph g, int[] efs, boolean[] keep, long[][] truth, long budget) {
        for (int ef : efs) {
            Scratch s = new Scratch();
            for (int warm = 0; warm < 50; warm++) g.search(queries[warm], ef, keep, budget, s);
            s.compared = 0;
            long hits = 0, total = 0, gaveUp = 0;
            long[] times = new long[QUERIES];
            for (int i = 0; i < QUERIES; i++) {
                long before = s.compared, start = System.nanoTime();
                long[] found = g.search(queries[i], ef, keep, budget == Long.MAX_VALUE ? budget : before + budget, s);
                times[i] = System.nanoTime() - start;
                total += truth[i].length;
                if (found == null) { gaveUp++; hits += truth[i].length; continue; } // the exact scan answers instead
                for (int a = 0; a < Math.min(K, found.length); a++) {
                    for (long t : truth[i]) if ((int) t == (int) found[a]) hits++;
                }
            }
            Arrays.sort(times);
            System.out.printf("%-34s ef %4d  recall %.4f  compared %7d  p50 %6.2f ms  p95 %6.2f ms  gave up %d%n", name, ef,
                    hits / (double) total, s.compared / QUERIES, times[QUERIES / 2] / 1e6, times[QUERIES * 95 / 100] / 1e6, gaveUp);
        }
    }

    static void fill(float[] target, int at, float[][] centres, float[] mix, Random r) {
        float[] centre = centres[r.nextInt(centres.length)], z = new float[LATENT];
        for (int j = 0; j < LATENT; j++) z[j] = centre[j] + SPREAD * (float) r.nextGaussian();
        double length = 0;
        for (int d = 0; d < dim; d++) {
            float v = 0.15f * (float) r.nextGaussian();
            for (int j = 0; j < LATENT; j++) v += z[j] * mix[d * LATENT + j];
            target[at + d] = v;
            length += (double) v * v;
        }
        float scale = (float) (1 / Math.sqrt(length));
        for (int d = 0; d < dim; d++) target[at + d] *= scale;
    }

    public static void main(String[] args) {
        n = Integer.parseInt(args[0]);
        dim = Integer.parseInt(args[1]);
        int threads = Integer.parseInt(args[2]);
        bytes = args[3].equals("bytes");
        EF_BUILD = Integer.parseInt(args[4]);
        if (Runtime.getRuntime().availableProcessors() > 6) throw new IllegalStateException("start with -XX:ActiveProcessorCount=6 or less");
        Random r = new Random(1);
        float[][] centres = new float[500][LATENT];
        for (float[] c : centres) for (int j = 0; j < LATENT; j++) c[j] = (float) r.nextGaussian();
        float[] mix = new float[dim * LATENT];
        for (int i = 0; i < mix.length; i++) mix[i] = (float) r.nextGaussian() / (float) Math.sqrt(LATENT);
        data = new float[n * dim];
        IntStream.range(0, n).parallel().forEach(row -> fill(data, row * dim, centres, mix, new Random(row * 7919L)));
        queries = new float[QUERIES][dim];
        for (int i = 0; i < QUERIES; i++) fill(queries[i], 0, centres, mix, new Random(-1L - i));

        codes = new byte[bytes ? n * dim : 0];
        scales = new float[n];
        if (bytes) IntStream.range(0, n).parallel().forEach(row -> scales[row] = encode(data, row * dim, codes, row * dim));
        long start = 0;
        float sink = 0;
        for (int rep = 0; rep < 8; rep++) {
            start = System.nanoTime();
            Probe q = Probe.query(queries[rep]);
            for (int row = 0; row < n; row++) sink += q.to(row);
        }
        System.out.printf("%d rows, %d dimensions, %d threads, %s, %d candidates while building; one comparison in a scan: %.0f ns%s%n",
                n, dim, threads, args[3], EF_BUILD, (System.nanoTime() - start) / (double) n, sink == 42 ? "!" : "");

        int[] efs = {16, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512};
        Graph g = new Graph();
        int three = n / 4 * 3;
        start = System.nanoTime();
        g.build(0, n / 4, threads);
        double first = (System.nanoTime() - start) / 1e9;
        System.out.printf("first quarter: %.0f rows per second%n", n / 4 / first);
        start = System.nanoTime();
        g.build(n / 4, n, threads);
        System.out.printf("other three quarters: %.0f rows per second; %d comparisons per row over all%n", three / ((System.nanoTime() - start) / 1e9), g.compared.sum() / n);
        long[][] truth = exact(null, n);
        report("all rows", g, efs, null, truth, Long.MAX_VALUE);

        for (double share : new double[] {0.5, 0.2, 0.1, 0.05, 0.02, 0.01}) {
            boolean[] keep = new boolean[n];
            Random pick = new Random(5);
            int matches = 0;
            for (int row = 0; row < n; row++) if (keep[row] = pick.nextDouble() < share) matches++;
            report("filter keeps " + share * 100 + "% (" + matches + ")", g, new int[] {64, 128}, keep, exact(keep, n), Long.MAX_VALUE);
        }
        // a filter that keeps rows of one region only, most of them far from the query
        boolean[] region = new boolean[n];
        int matches = 0;
        for (int row = 0; row < n; row++) if (region[row] = dot(queries[0], 0, data, row * dim) > 0.25f) matches++;
        long[][] truthRegion = exact(region, n);
        report("region filter (" + matches + ")", g, new int[] {64, 128}, region, truthRegion, Long.MAX_VALUE);
        report("region filter, stops at matches", g, new int[] {64, 128}, region, truthRegion, matches);

        for (double gone : new double[] {0.2}) {
            boolean[] keep = new boolean[n];
            Random pick = new Random(9);
            for (int row = 0; row < n; row++) keep[row] = pick.nextDouble() >= gone;
            start = System.nanoTime();
            g.remove(keep);
            System.out.printf("taking out %.0f%%: %.1f s on one thread%n", gone * 100, (System.nanoTime() - start) / 1e9);
            report("after taking them out", g, new int[] {64, 128, 256}, keep, exact(keep, n), Long.MAX_VALUE);
        }
    }
}
