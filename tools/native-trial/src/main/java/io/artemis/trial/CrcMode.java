package io.artemis.trial;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32C;

/**
 * CRC32C of 64 KiB blocks (DES-005), and a small block cache of the DES-005 form (ADR-020): blocks off the heap from
 * {@code Arena.global}, a checksum checked on every miss, blocks held while they are read, and a clock pointer that
 * frees only blocks nobody holds.
 */
final class CrcMode {

    private CrcMode() {
    }

    static final int BLOCK = 64 * 1024;
    static final int SLOTS = 1024;          // 64 MiB of cache
    static final int BLOCKS = 4096;         // the "file": four times the cache
    static final int THREADS = 6;

    static boolean run() throws InterruptedException {
        boolean crcOk = crc();
        boolean cacheOk = cache(false);
        // The negative control: a cache that frees held blocks must be caught by the same check.
        boolean controlCaught = !cache(true);
        System.out.println("cache: a cache that ignores holds was " + (controlCaught ? "caught" : "NOT caught"));
        return crcOk && cacheOk && controlCaught;
    }

    /** Byte {@code i} of block {@code b}: a fixed pattern, so every read can be checked. */
    static byte content(long b, int i) {
        long x = (b + 1) * 0x9E3779B97F4A7C15L + i;
        x ^= x >>> 29;
        x *= 0xBF58476D1CE4E5B9L;
        return (byte) (x ^ (x >>> 32));
    }

    // ---- CRC32C

    /** A plain table version of CRC32C (Castagnoli), to check the JDK's against. */
    static int crcPlain(ByteBuffer buf) {
        int[] table = new int[256];
        for (int n = 0; n < 256; n++) {
            int c = n;
            for (int k = 0; k < 8; k++) {
                c = (c & 1) != 0 ? 0x82F63B78 ^ (c >>> 1) : c >>> 1;
            }
            table[n] = c;
        }
        int crc = 0xFFFFFFFF;
        for (int i = 0; i < buf.limit(); i++) {
            crc = table[(crc ^ buf.get(i)) & 0xFF] ^ (crc >>> 8);
        }
        return ~crc;
    }

    private static boolean crc() {
        ByteBuffer block = ByteBuffer.allocateDirect(BLOCK);
        new Random(5).ints(BLOCK / 4).forEach(block::putInt);
        block.flip();
        CRC32C c = new CRC32C();
        c.update(block.duplicate());
        int jdk = (int) c.getValue();
        int plain = crcPlain(block);
        long rounds = 40_000;     // 2.5 GiB
        double ns = NativeTrial.timeNs(rounds, i -> {
            CRC32C x = new CRC32C();
            x.update(block.duplicate());
            return x.getValue();
        });
        byte[] heapCopy = new byte[BLOCK];
        block.duplicate().get(heapCopy);
        double nsHeap = NativeTrial.timeNs(rounds, i -> {
            CRC32C x = new CRC32C();
            x.update(heapCopy);
            return x.getValue();
        });
        double ns32 = NativeTrial.timeNs(rounds, i -> {
            java.util.zip.CRC32 x = new java.util.zip.CRC32();
            x.update(block.duplicate());
            return x.getValue();
        });
        byte[] heapBlock = new byte[BLOCK];
        block.duplicate().get(heapBlock);
        boolean xxhKnown = Xxh64.hash(new byte[0], 0) == 0xEF46DB3751D8E999L;
        double nsXx = NativeTrial.timeNs(rounds, i -> Xxh64.hash(heapBlock, i));
        System.out.printf("crc32c: matches the plain version: %s; %.2f GB/s for 64 KiB blocks in a direct buffer,"
                + " %.2f GB/s in a heap array (for comparison only, CRC32: %.2f GB/s; XXH64 in plain Java on a heap"
                + " array: %.2f GB/s, known answer %s)%n",
                jdk == plain, BLOCK / ns, BLOCK / nsHeap, BLOCK / ns32, BLOCK / nsXx, xxhKnown);
        return jdk == plain;
    }

    // ---- the block cache

    static final class Slot {
        final MemorySegment memory;
        volatile long block = -1;
        final AtomicInteger pins = new AtomicInteger();   // -1 while the slot is being filled
        volatile boolean used;

        Slot(MemorySegment memory) {
            this.memory = memory;
        }
    }

    static final class BlockCache {
        final boolean ignoreHolds;
        final Slot[] slots = new Slot[SLOTS];
        final ConcurrentHashMap<Long, Slot> map = new ConcurrentHashMap<>();
        final int[] expected = new int[BLOCKS];
        final byte[][] disk = new byte[BLOCKS][];       // what a read would bring, 256 MiB
        final Object missLock = new Object();
        int hand;
        final AtomicLong misses = new AtomicLong();
        final AtomicLong badChecksums = new AtomicLong();

        BlockCache(boolean ignoreHolds) {
            this.ignoreHolds = ignoreHolds;
            MemorySegment all = Arena.global().allocate((long) SLOTS * BLOCK, 64);
            for (int i = 0; i < SLOTS; i++) {
                slots[i] = new Slot(all.asSlice((long) i * BLOCK, BLOCK));
            }
            for (int b = 0; b < BLOCKS; b++) {
                byte[] block = new byte[BLOCK];
                for (int i = 0; i < BLOCK; i++) {
                    block[i] = content(b, i);
                }
                disk[b] = block;
                CRC32C c = new CRC32C();
                c.update(block);
                expected[b] = (int) c.getValue();
            }
        }

        Slot hold(long b) {
            while (true) {
                Slot s = map.get(b);
                if (s != null) {
                    int p = s.pins.get();
                    if (p >= 0 && s.pins.compareAndSet(p, p + 1)) {
                        if (s.block == b) {
                            s.used = true;
                            return s;
                        }
                        release(s);
                    }
                    Thread.onSpinWait();
                    continue;
                }
                Slot filled = miss(b);
                if (filled != null) {
                    return filled;
                }
            }
        }

        void release(Slot s) {
            s.pins.decrementAndGet();
        }

        /** Reads block b into a free slot and returns it held, or null when another thread loaded it first. */
        private Slot miss(long b) {
            synchronized (missLock) {
                if (map.get(b) != null) {
                    return null;
                }
                Slot victim;
                while (true) {
                    Slot s = slots[hand];
                    hand = (hand + 1) % SLOTS;
                    if (ignoreHolds && s.pins.get() >= 0) {
                        s.pins.set(-1);
                        victim = s;
                        break;
                    }
                    if (s.pins.get() == 0) {
                        if (s.used) {
                            s.used = false;
                        } else if (s.pins.compareAndSet(0, -1)) {
                            victim = s;
                            break;
                        }
                    }
                }
                if (victim.block >= 0) {
                    map.remove(victim.block);
                }
                victim.block = -1;
                MemorySegment.copy(MemorySegment.ofArray(disk[(int) b]), 0, victim.memory, 0, BLOCK);
                CRC32C c = new CRC32C();
                c.update(victim.memory.asByteBuffer());
                if ((int) c.getValue() != expected[(int) b]) {
                    badChecksums.incrementAndGet();
                }
                victim.block = b;
                victim.used = true;
                victim.pins.set(1);
                map.put(b, victim);
                misses.incrementAndGet();
                return victim;
            }
        }
    }

    private static boolean cache(boolean ignoreHolds) throws InterruptedException {
        BlockCache cache = new BlockCache(ignoreHolds);
        AtomicLong wrong = new AtomicLong();
        AtomicLong reads = new AtomicLong();
        Thread[] threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            long seed = t;
            threads[t] = new Thread(() -> {
                Random r = new Random(seed);
                for (int n = 0; n < 200_000; n++) {
                    long b = r.nextInt(100) < 80 ? r.nextInt(512) : r.nextInt(BLOCKS);
                    Slot s = cache.hold(b);
                    Thread.yield();   // keep the block held while others run, so a wrong eviction can happen
                    for (int k = 0; k < 64; k++) {
                        int i = r.nextInt(BLOCK);
                        if (s.block != b || s.memory.get(ValueLayout.JAVA_BYTE, i) != content(b, i)) {
                            wrong.incrementAndGet();
                        }
                    }
                    if (ignoreHolds) {
                        s.pins.set(0);
                    } else {
                        cache.release(s);
                    }
                    reads.incrementAndGet();
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) {
            t.join();
        }
        if (ignoreHolds) {
            System.out.printf("cache (control, ignoring holds): %,d wrong bytes%n", wrong.get());
            return wrong.get() == 0;
        }
        // Finding and holding a block that is in the cache, on one thread.
        for (long b = 0; b < 512; b++) {
            cache.release(cache.hold(b));
        }
        double holdNs = NativeTrial.timeNs(20_000_000L, i -> {
            Slot s = cache.hold(i & 511);
            cache.release(s);
            return s.block;
        });
        System.out.printf("cache: %,d reads on %d threads, %,d misses, %d wrong bytes, %d bad checksums;"
                        + " find and hold a cached block %.1f ns%n",
                reads.get(), THREADS, cache.misses.get(), wrong.get(), cache.badChecksums.get(), holdNs);
        return wrong.get() == 0 && cache.badChecksums.get() == 0;
    }
}
