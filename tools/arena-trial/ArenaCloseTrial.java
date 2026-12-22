import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * CR-005: what closing a shared arena costs the threads that keep searching.
 *
 * <p>Five threads search one arena that stays open. Another arena of 64 MiB, which no reader
 * touches, is closed every 30 ms. The trial measures the closing thread and the searches.
 *
 * <p>Run: {@code java -XX:+UseZGC -Xmx1g -XX:MaxDirectMemorySize=2g -XX:ActiveProcessorCount=6
 * --add-modules jdk.incubator.vector tools/arena-trial/ArenaCloseTrial.java}. Results of
 * 2026-12-22, Windows 11, Intel i5-13600K, Oracle GraalVM 25.0.4: ADR-004.
 */
public class ArenaCloseTrial {
    static final VectorSpecies<Float> S = FloatVector.SPECIES_256;
    static final int DIM = 768, ROWS = 20_000, READERS = 5;
    static volatile double sink;

    public static void main(String[] a) throws Exception {
        // Data every reader searches: a shard's vectors in an arena of its own.
        Arena shard = Arena.ofShared();
        MemorySegment rows = shard.allocate((long) ROWS * DIM * 4, 64);
        for (long i = 0; i < (long) ROWS * DIM; i++) rows.setAtIndex(ValueLayout.JAVA_FLOAT_UNALIGNED, i, (float) Math.sin(i));
        float[] q = new float[DIM];
        for (int i = 0; i < DIM; i++) q[i] = (float) Math.cos(i);

        for (String phase : new String[] {"warm", "no closes", "closes"}) {
            AtomicBoolean stop = new AtomicBoolean();
            long[][] gaps = new long[READERS][];
            Thread[] ts = new Thread[READERS];
            for (int r = 0; r < READERS; r++) {
                int id = r;
                ts[r] = new Thread(() -> gaps[id] = read(rows, q, stop));
                ts[r].start();
            }
            long[] closes = phase.equals("closes") ? closeLoop(40) : sleepLoop(40);
            stop.set(true);
            for (Thread t : ts) t.join();
            if (phase.equals("warm")) continue;
            long[] all = Arrays.stream(gaps).flatMapToLong(Arrays::stream).sorted().toArray();
            System.out.printf("%-10s searches %,d  p50 %.1f us  p99 %.1f us  p99.9 %.1f us  max %.1f us%n", phase, all.length,
                    all[all.length / 2] / 1e3, all[(int) (all.length * 0.99)] / 1e3, all[(int) (all.length * 0.999)] / 1e3, all[all.length - 1] / 1e3);
            if (closes != null) {
                Arrays.sort(closes);
                System.out.printf("           close of a 64 MiB shared arena: p50 %.1f us  max %.1f us (%d closes)%n",
                        closes[closes.length / 2] / 1e3, closes[closes.length - 1] / 1e3, closes.length);
            }
        }
        shard.close();
    }

    /** One "search": dot products of the query with 64 rows, timed as one unit. */
    static long[] read(MemorySegment rows, float[] q, AtomicBoolean stop) {
        long[] out = new long[4_000_000];
        int n = 0, row = 0;
        double acc = 0;
        while (!stop.get() && n < out.length) {
            long t0 = System.nanoTime();
            for (int k = 0; k < 64; k++) {
                long base = (long) row * DIM * 4;
                FloatVector sum = FloatVector.zero(S);
                for (int i = 0; i < DIM; i += S.length()) {
                    FloatVector v = FloatVector.fromMemorySegment(S, rows, base + i * 4L, ByteOrder.LITTLE_ENDIAN);
                    sum = v.fma(FloatVector.fromArray(S, q, i), sum);
                }
                acc += sum.reduceLanes(VectorOperators.ADD);
                row = (row + 7919) % ROWS;
            }
            out[n++] = System.nanoTime() - t0;
        }
        sink = acc;
        return Arrays.copyOf(out, n);
    }

    static long[] closeLoop(int n) throws Exception {
        long[] d = new long[n];
        for (int i = 0; i < n; i++) {
            Arena g = Arena.ofShared();
            MemorySegment m = g.allocate(64L << 20, 64);
            m.fill((byte) i);
            Thread.sleep(25);
            long t0 = System.nanoTime();
            g.close();
            d[i] = System.nanoTime() - t0;
        }
        return d;
    }

    static long[] sleepLoop(int n) throws Exception {
        for (int i = 0; i < n; i++) Thread.sleep(25);
        return null;
    }
}
