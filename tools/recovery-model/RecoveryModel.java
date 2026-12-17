import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * Checks the recovery steps of DES-007 against the statements of ADR-016.
 *
 * <p>It explores every order of elections, copies, confirmations, crashes, power losses and damage for a
 * Raft group of one to three replicas, within the limits given, and walks at random through a group of five.
 * In every state it reaches it checks safety, and that the group recovers once faults stop.
 *
 * <p>Run one case at a time: {@code java -Xmx3g -XX:ActiveProcessorCount=6 tools/recovery-model/RecoveryModel.java <case>}; {@code list}
 * names them. A case named {@code broken-...} contains a deliberate mistake, and passes when the checker finds it.
 * Exit code 0 means that the case passed.
 */
public final class RecoveryModel {

    /** Deliberate mistakes. The checker must find a failure for each, or it proves nothing. */
    enum Mutant {
        MARK_LOST_ON_RESTART,      // B2-B1: a replica killed while it rebuilds is trusted again
        COUNT_AT_KNOWN_COMMIT,     // B2-B2: counts again at the commit position the leader knows
        NO_STEP_DOWN,              // B3-B1: a leader without a majority keeps leading
        NO_FULL_ELECTION,          // B2-B3: no election in which every replica takes part
        MARKS_KEPT_AFTER_FULL,     // B3-B2: a full election leaves all marks in place
        INCOMPLETE_VOTES,          // B-B1: an incomplete replica votes as if it were whole
        NEW_POLICY_DECIDES,        // R4-B1: the policy set after the restart decides about proof
        FULL_IGNORES_DAMAGE,       // a full election with a majority of damaged replicas
        TAIL_CUT_NOT_MARKED,       // B3-A2: a confirmed entry cut from the end is not noticed
        PROMISE_FORGOTTEN,         // found by this program: a replica that lost its term and vote does not ask for terms
        READS_COUNT_INCOMPLETE,    // D7B-B1: a read is confirmed by a replica that lost its term
        MARK_REMOVED_UNCHECKED     // a late message removes the mark after the replica lost data again
    }

    static final int F = 0, C = 1, L = 2;                 // follower, candidate, leader
    static final int WHOLE = 0, UNPROVEN = 1, DAMAGED = 2; // mark on disk

    record Limits(int n, int maxTerm, int maxEntries, int maxFaults, boolean interval, boolean policySwitch) {
        int majority() {
            return n / 2 + 1;
        }
    }

    static final class Violation extends RuntimeException {
        Violation(String message) {
            super(message, null, false, false);
        }
    }

    /** One replica. Fields above the line are on disk; those below are lost when the process stops. */
    static final class Replica {
        int term, votedFor = -1, len, synced, mark, loss;
        boolean interval;                                  // sync policy of the current or last run
        boolean powerLost;                                 // operating system restarted since the last run
        int[] log;
        // ----
        boolean up = true;
        int role, commit;
        int heard;                                         // replicas that told a damaged one their term
        int toldLoss, toldAt, toldEntry;                   // late permission to count again, in random walks only
        int granted, got;                                  // votes on their way / received, 2 bits each (kind + 1)
        int[] voteLoss;                                    // loss number each voter reported
        boolean full;                                      // elected by every replica
        int noop;                                          // position of the first entry of this leader's term
        int[] match, barrier, seen;                        // per follower, as the leader knows it
        boolean[] counted;
        int[] ackTerm, ackIdx, ackLoss, ackMark;           // one late confirmation per follower
    }

    static final class State {
        static final int[][][] ORDERS = new int[4][][];
        static final int[][] IDENTITY = {{}, {0}, {0, 1}, {0, 1, 2}, {0, 1, 2, 3}, {0, 1, 2, 3, 4}};

        static {
            ORDERS[1] = new int[][]{{0}};
            ORDERS[2] = new int[][]{{0, 1}, {1, 0}};
            ORDERS[3] = new int[][]{{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
        }

        final Limits lim;
        final Replica[] r;
        int entries, faults;
        int[] termOf;                                      // entry id -> term
        int[] lostBy;                                      // entry id -> replicas that lost it by a fault
        int[] damagedBy;                                   // entry id -> replicas that lost it by a damaged directory
        int[] committed;                                   // ghost: position -> entry id, 0 = none
        int[] committedIn;                                 // ghost: position -> term of the leader that committed it
        int[] leaderOf;                                    // ghost: term -> leader + 1

        State(Limits lim) {
            this.lim = lim;
            r = new Replica[lim.n];
            int e = lim.maxEntries + 1;
            for (int i = 0; i < lim.n; i++) {
                Replica p = r[i] = new Replica();
                p.interval = lim.interval;
                p.log = new int[e];
                clearVolatile(p, lim.n);
            }
            termOf = new int[e];
            lostBy = new int[e];
            damagedBy = new int[e];
            committed = new int[e];
            committedIn = new int[e];
            leaderOf = new int[lim.maxTerm + 1];
        }

        static void clearVolatile(Replica p, int n) {
            p.role = F;
            clearRole(p, n);
            p.commit = p.heard = 0;
        }

        static void clearRole(Replica p, int n) {
            p.granted = p.got = p.noop = 0;
            p.full = false;
            p.voteLoss = new int[n];
            p.match = new int[n];
            p.barrier = new int[n];
            p.seen = new int[n];
            p.counted = new boolean[n];
            p.ackTerm = new int[n];
            p.ackIdx = new int[n];
            p.ackLoss = new int[n];
            p.ackMark = new int[n];
        }

        State copy() {
            State s = new State(lim);
            s.entries = entries;
            s.faults = faults;
            s.termOf = termOf.clone();
            s.lostBy = lostBy.clone();
            s.damagedBy = damagedBy.clone();
            s.committed = committed.clone();
            s.committedIn = committedIn.clone();
            s.leaderOf = leaderOf.clone();
            for (int i = 0; i < lim.n; i++) {
                Replica a = r[i], b = s.r[i];
                b.term = a.term; b.votedFor = a.votedFor; b.len = a.len; b.synced = a.synced;
                b.mark = a.mark; b.loss = a.loss; b.interval = a.interval; b.powerLost = a.powerLost;
                b.log = a.log.clone(); b.up = a.up; b.role = a.role; b.commit = a.commit; b.heard = a.heard;
                b.toldLoss = a.toldLoss; b.toldAt = a.toldAt; b.toldEntry = a.toldEntry;
                b.granted = a.granted; b.got = a.got; b.full = a.full; b.noop = a.noop;
                b.voteLoss = a.voteLoss.clone(); b.match = a.match.clone(); b.barrier = a.barrier.clone();
                b.seen = a.seen.clone(); b.counted = a.counted.clone(); b.ackTerm = a.ackTerm.clone();
                b.ackIdx = a.ackIdx.clone(); b.ackLoss = a.ackLoss.clone(); b.ackMark = a.ackMark.clone();
            }
            return s;
        }

        /** Room for a longer run, used by the recovery check, which must not stop at the limits. */
        State widened() {
            State s = new State(new Limits(lim.n, lim.maxTerm + 12, lim.maxEntries + 24, lim.maxFaults,
                    lim.interval, lim.policySwitch));
            State c = copy();
            s.entries = c.entries;
            s.faults = c.faults;
            System.arraycopy(c.termOf, 0, s.termOf, 0, c.termOf.length);
            System.arraycopy(c.lostBy, 0, s.lostBy, 0, c.lostBy.length);
            System.arraycopy(c.damagedBy, 0, s.damagedBy, 0, c.damagedBy.length);
            System.arraycopy(c.committed, 0, s.committed, 0, c.committed.length);
            System.arraycopy(c.committedIn, 0, s.committedIn, 0, c.committedIn.length);
            System.arraycopy(c.leaderOf, 0, s.leaderOf, 0, c.leaderOf.length);
            for (int i = 0; i < lim.n; i++) {
                int[] wide = s.r[i].log;
                System.arraycopy(c.r[i].log, 0, wide, 0, c.r[i].log.length);
                s.r[i] = c.r[i];
                s.r[i].log = wide;
            }
            return s;
        }

        private static void put(byte[] out, int[] at, int v) {
            if (v < -1 || v > 126) {
                throw new IllegalStateException("value " + v + " does not fit a packed state");
            }
            out[at[0]++] = (byte) v;
        }

        byte[] pack() {
            return pack(IDENTITY[lim.n]);
        }

        /** The smallest packing over all ways to number the replicas, so states that differ only in names are one. */
        byte[] canonical() {
            byte[] best = null;
            for (int[] order : ORDERS[lim.n]) {
                byte[] x = pack(order);
                if (best == null || Arrays.compare(x, best) < 0) {
                    best = x;
                }
            }
            return best;
        }

        /** All fields in a fixed order, one byte each. order[i] is the replica written at place i. */
        byte[] pack(int[] order) {
            int[] place = new int[order.length];
            for (int i = 0; i < order.length; i++) {
                place[order[i]] = i;
            }
            int n = lim.n, e = lim.maxEntries + 1;
            byte[] out = new byte[2 + 5 * e + lim.maxTerm + 1 + n * (11 + e + 9 * n)];
            int[] at = {0};
            put(out, at, entries);
            put(out, at, faults);
            for (int[] x : new int[][]{termOf, committed, committedIn}) {
                for (int v : x) {
                    put(out, at, v);
                }
            }
            for (int[] x : new int[][]{lostBy, damagedBy}) {
                for (int v : x) {
                    int mask = 0;
                    for (int i = 0; i < n; i++) {
                        mask |= (v >> i & 1) << place[i];
                    }
                    put(out, at, mask);
                }
            }
            for (int v : leaderOf) {
                put(out, at, v == 0 ? 0 : place[v - 1] + 1);
            }
            for (int o : order) {
                Replica p = r[o];
                int heard = 0;
                for (int i = 0; i < n; i++) {
                    heard |= (p.heard >> i & 1) << place[i];
                }
                int[] own = {p.term, p.votedFor < 0 ? -1 : place[p.votedFor], p.len, p.synced, p.mark, p.loss,
                        (p.interval ? 1 : 0) | (p.powerLost ? 2 : 0) | (p.up ? 4 : 0) | (p.full ? 8 : 0),
                        p.role, p.commit, p.noop, heard};
                for (int v : own) {
                    put(out, at, v);
                }
                for (int v : p.log) {
                    put(out, at, v);
                }
                for (int i : order) {
                    put(out, at, (p.granted >> 2 * i & 3) | (p.got >> 2 * i & 3) << 2 | (p.counted[i] ? 16 : 0));
                    int[] each = {p.voteLoss[i], p.match[i], p.barrier[i], p.seen[i], p.ackTerm[i], p.ackIdx[i],
                            p.ackLoss[i], p.ackMark[i]};
                    for (int v : each) {
                        put(out, at, v);
                    }
                }
            }
            return out;
        }

        static State unpack(Limits lim, byte[] in) {
            State s = new State(lim);
            int at = 0, n = lim.n;
            s.entries = in[at++];
            s.faults = in[at++];
            for (int[] x : new int[][]{s.termOf, s.committed, s.committedIn, s.lostBy, s.damagedBy, s.leaderOf}) {
                for (int i = 0; i < x.length; i++) {
                    x[i] = in[at++];
                }
            }
            for (Replica p : s.r) {
                p.term = in[at++]; p.votedFor = in[at++]; p.len = in[at++]; p.synced = in[at++];
                p.mark = in[at++]; p.loss = in[at++];
                int bits = in[at++];
                p.interval = (bits & 1) != 0; p.powerLost = (bits & 2) != 0;
                p.up = (bits & 4) != 0; p.full = (bits & 8) != 0;
                p.role = in[at++]; p.commit = in[at++]; p.noop = in[at++]; p.heard = in[at++];
                for (int i = 0; i < p.log.length; i++) {
                    p.log[i] = in[at++];
                }
                for (int i = 0; i < n; i++) {
                    int v = in[at++];
                    p.granted |= (v & 3) << 2 * i; p.got |= (v >> 2 & 3) << 2 * i; p.counted[i] = (v & 16) != 0;
                    p.voteLoss[i] = in[at++]; p.match[i] = in[at++]; p.barrier[i] = in[at++]; p.seen[i] = in[at++];
                    p.ackTerm[i] = in[at++]; p.ackIdx[i] = in[at++]; p.ackLoss[i] = in[at++]; p.ackMark[i] = in[at++];
                }
            }
            return s;
        }
    }

    // ---------------------------------------------------------------- the steps of DES-007

    final Set<Mutant> mutants;

    RecoveryModel(Set<Mutant> mutants) {
        this.mutants = mutants;
    }

    boolean is(Mutant m) {
        return mutants.contains(m);
    }

    static int lastTerm(State s, Replica p) {
        return p.len == 0 ? 0 : s.termOf[p.log[p.len]];
    }

    static boolean upToDate(State s, Replica cand, Replica voter) {
        int a = lastTerm(s, cand), b = lastTerm(s, voter);
        return a > b || a == b && cand.len >= voter.len;
    }

    static void follow(State s, Replica p, int term) {
        if (term > p.term) {
            p.term = term;
            p.votedFor = -1;
        }
        p.role = F;
        State.clearRole(p, s.lim.n);
    }

    /** A replica without a leader starts an election. An incomplete one can only win a full election. */
    boolean campaign(State s, int i) {
        Replica p = s.r[i];
        if (!p.up || p.role == L || p.term >= s.lim.maxTerm) {
            return false;
        }
        p.term++;
        p.votedFor = i;
        p.role = C;
        State.clearRole(p, s.lim.n);
        p.got = (p.mark + 1) << 2 * i;
        p.voteLoss[i] = p.loss;
        return true;
    }

    /** Voter v answers candidate c. The vote names the voter's mark and loss number, and may arrive late. */
    boolean vote(State s, int c, int v) {
        Replica cand = s.r[c], p = s.r[v];
        if (c == v || !p.up || !cand.up || cand.role != C || p.term > cand.term) {
            return false;
        }
        boolean newTerm = p.term < cand.term;
        if (!newTerm && p.votedFor != -1) {
            return false;
        }
        if (newTerm) {
            follow(s, p, cand.term);
        }
        if (upToDate(s, cand, p)) {
            p.votedFor = c;
            cand.granted |= (p.mark + 1) << 2 * v;
            cand.voteLoss[v] = p.loss;
            return true;
        }
        return newTerm;
    }

    boolean receiveVote(State s, int c, int v) {
        Replica cand = s.r[c];
        int bits = cand.granted & 3 << 2 * v;
        if (!cand.up || cand.role != C || bits == 0) {
            return false;
        }
        cand.granted &= ~bits;
        cand.got |= bits;
        return true;
    }

    /** Wins with whole replicas forming a majority, or with every replica and fewer than a majority damaged. */
    boolean win(State s, int c) {
        Replica p = s.r[c];
        if (!p.up || p.role != C || s.entries >= s.lim.maxEntries) {
            return false;
        }
        int whole = 0, damaged = 0, all = 0;
        for (int i = 0; i < s.lim.n; i++) {
            int kind = (p.got >> 2 * i & 3) - 1;
            if (kind >= 0) {
                all++;
                whole += kind == WHOLE || is(Mutant.INCOMPLETE_VOTES) ? 1 : 0;
                damaged += kind == DAMAGED ? 1 : 0;
            }
        }
        boolean normal = whole >= s.lim.majority() && (p.mark == WHOLE || is(Mutant.INCOMPLETE_VOTES));
        boolean full = all == s.lim.n && !is(Mutant.NO_FULL_ELECTION)
                && (damaged < s.lim.majority() || is(Mutant.FULL_IGNORES_DAMAGE));
        if (!normal && !full) {
            return false;
        }
        checkLeader(s, c);
        p.role = L;
        p.full = !normal;
        p.granted = p.got = 0;
        if (normal) {
            p.voteLoss = new int[s.lim.n];
        }
        if (p.full && !is(Mutant.MARKS_KEPT_AFTER_FULL)) {
            p.mark = WHOLE;
            p.heard = 0;
        }
        append(s, p);
        p.noop = p.len;
        for (int i = 0; i < s.lim.n; i++) {
            p.counted[i] = i != c;
            if (p.full && i != c) {                       // everyone's loss up to the election is settled by it
                p.seen[i] = p.voteLoss[i];
                p.barrier[i] = p.noop;
                p.counted[i] = false;
            }
        }
        return true;
    }

    static void append(State s, Replica p) {
        int id = ++s.entries;
        s.termOf[id] = p.term;
        p.log[++p.len] = id;
        if (!p.interval) {
            p.synced = p.len;
        }
    }

    boolean write(State s, int l) {
        Replica p = s.r[l];
        if (!p.up || p.role != L || s.entries >= s.lim.maxEntries) {
            return false;
        }
        append(s, p);
        return true;
    }

    /** The leader sends the first entry the follower lacks. The confirmation arrives later, or never. */
    boolean copy(State s, int l, int f, boolean confirm) {
        Replica a = s.r[l], b = s.r[f];
        if (l == f || !a.up || !b.up || a.role != L || b.term > a.term) {
            return false;
        }
        if (b.term < a.term || b.role != F) {
            follow(s, b, a.term);
        }
        int same = 0;
        while (same < a.len && same < b.len && a.log[same + 1] == b.log[same + 1]) {
            same++;
        }
        if (same < a.len) {
            for (int i = same + 1; i <= b.len; i++) {
                b.log[i] = 0;
            }
            b.len = ++same;
            b.log[same] = a.log[same];
            b.synced = b.interval ? Math.min(b.synced, same - 1) : same;
        }
        advance(s, b, Math.min(a.commit, same));
        if (confirm) {
            a.ackTerm[f] = a.term;
            a.ackIdx[f] = same;
            a.ackLoss[f] = b.loss;
            a.ackMark[f] = b.mark;
        }
        return true;
    }

    /** The leader takes in a confirmation. One from before the follower's last loss is ignored. */
    boolean confirm(State s, int l, int f) {
        Replica a = s.r[l];
        if (!a.up || a.role != L || a.ackTerm[f] != a.term) {
            return false;
        }
        int idx = a.ackIdx[f], loss = a.ackLoss[f], mark = a.ackMark[f];
        a.ackTerm[f] = a.ackIdx[f] = a.ackLoss[f] = a.ackMark[f] = 0;
        if (loss < a.seen[f]) {
            return true;
        }
        if (loss > a.seen[f]) {                            // it lost data since: forget, and set a new barrier
            a.seen[f] = loss;
            a.match[f] = 0;
            a.counted[f] = mark == WHOLE;
            a.barrier[f] = mark == WHOLE ? 0 : is(Mutant.COUNT_AT_KNOWN_COMMIT) ? a.commit : a.len + 1;
        }
        a.match[f] = Math.max(a.match[f], idx);
        if (mark == WHOLE || is(Mutant.INCOMPLETE_VOTES)) {
            a.counted[f] = true;
        }
        return true;
    }

    /** A damaged replica may have promised a term that it forgot, so it takes over the term of every other one. */
    boolean askTerm(State s, int f, int i) {
        Replica p = s.r[f], other = s.r[i];
        if (f == i || !p.up || !other.up || p.mark != DAMAGED || (p.heard >> i & 1) != 0) {
            return false;
        }
        if (other.term > p.term) {
            follow(s, p, other.term);
        }
        p.heard |= 1 << i;
        return true;
    }

    /** May the leader tell follower f that it counts again? */
    boolean mayCount(State s, int l, int f) {
        Replica a = s.r[l];
        if (l == f || !a.up || a.role != L || a.counted[f] || a.match[f] < a.barrier[f]
                || is(Mutant.MARKS_KEPT_AFTER_FULL) && a.full) {
            return false;
        }
        boolean settledByElection = a.full && a.seen[f] == a.voteLoss[f];
        return settledByElection || a.commit >= a.barrier[f];
    }

    /** The follower checks what the leader told it, syncs, and removes its mark. */
    boolean removeMark(State s, int f, int loss, int at, int entry) {
        Replica b = s.r[f];
        if (!b.up || b.mark == WHOLE) {
            return false;
        }
        if (!is(Mutant.MARK_REMOVED_UNCHECKED) && (b.loss != loss || b.len < at || at > 0 && b.log[at] != entry)) {
            return false;
        }
        boolean askedAll = (b.heard | 1 << f) == (1 << s.lim.n) - 1;
        if (b.mark == DAMAGED && !askedAll && !is(Mutant.PROMISE_FORGOTTEN)) {
            return false;
        }
        b.synced = b.len;
        b.mark = WHOLE;
        b.heard = 0;
        return true;
    }

    /** Both steps at once, while the follower follows this leader. */
    boolean countAgain(State s, int l, int f) {
        if (!mayCount(s, l, f) || s.r[f].term != s.r[l].term) {
            return false;
        }
        Replica a = s.r[l];
        return removeMark(s, f, a.seen[f], a.barrier[f], a.log[a.barrier[f]]);
    }

    /** The same in two steps: the message may arrive late, twice, or after the leader is gone. */
    boolean tell(State s, int l, int f) {
        if (!mayCount(s, l, f)) {
            return false;
        }
        Replica a = s.r[l], b = s.r[f];
        b.toldLoss = a.seen[f];
        b.toldAt = a.barrier[f];
        b.toldEntry = a.log[a.barrier[f]];
        return true;
    }

    boolean hearTold(State s, int f) {
        Replica b = s.r[f];
        return b.toldEntry != 0 && removeMark(s, f, b.toldLoss, b.toldAt, b.toldEntry);
    }

    boolean commit(State s, int l) {
        Replica a = s.r[l];
        if (!a.up || a.role != L) {
            return false;
        }
        for (int at = a.len; at > a.commit && s.termOf[a.log[at]] == a.term; at--) {
            int holders = a.mark == WHOLE ? 1 : 0;
            for (int i = 0; i < s.lim.n; i++) {
                holders += i != l && a.counted[i] && a.match[i] >= at ? 1 : 0;
            }
            if (holders >= s.lim.majority()) {
                for (int i = a.commit + 1; i <= at; i++) {
                    int known = s.committed[i];
                    if (known != 0 && known != a.log[i]) {
                        throw new Violation("two different entries committed at position " + i);
                    }
                    if (known == 0) {
                        s.committed[i] = a.log[i];
                        s.committedIn[i] = a.term;
                    }
                }
                a.commit = at;
                return true;
            }
        }
        return false;
    }

    static void advance(State s, Replica p, int commit) {
        for (int i = p.commit + 1; i <= commit; i++) {
            if (s.committed[i] != p.log[i]) {
                throw new Violation("a replica applies an entry that is not committed at position " + i);
            }
        }
        p.commit = Math.max(p.commit, commit);
    }

    boolean sync(State s, int i) {
        Replica p = s.r[i];
        if (!p.up || p.synced == p.len) {
            return false;
        }
        p.synced = p.len;
        return true;
    }

    boolean stepDown(State s, int i) {
        Replica p = s.r[i];
        if (!p.up || p.role != L) {
            return false;
        }
        p.role = F;
        State.clearRole(p, s.lim.n);
        return true;
    }

    // ---------------------------------------------------------------- faults

    boolean kill(State s, int i) {
        Replica p = s.r[i];
        if (!p.up) {
            return false;
        }
        p.up = false;
        State.clearVolatile(p, s.lim.n);
        return true;
    }

    /** The host loses power: entries not synced may be gone, from the end backwards. */
    boolean powerLoss(State s, int i, int keep) {
        Replica p = s.r[i];
        if (keep < p.synced || keep > p.len || !p.up && p.powerLost) {
            return false;
        }
        cut(s, i, keep);
        p.powerLost = true;
        p.up = false;
        State.clearVolatile(p, s.lim.n);
        return true;
    }

    static void cut(State s, int i, int keep) {
        Replica p = s.r[i];
        for (int k = keep + 1; k <= p.len; k++) {
            s.lostBy[p.log[k]] |= 1 << i;
            p.log[k] = 0;
        }
        p.len = keep;
        p.synced = Math.min(p.synced, keep);
    }

    /** The whole directory is damaged or gone: log, term and vote. */
    boolean damage(State s, int i) {
        Replica p = s.r[i];
        for (int k = 1; k <= p.len; k++) {
            s.damagedBy[p.log[k]] |= 1 << i;
        }
        cut(s, i, 0);
        p.term = 0;
        p.votedFor = -1;
        p.mark = DAMAGED;
        p.loss++;
        p.up = false;
        State.clearVolatile(p, s.lim.n);
        return true;
    }

    /** Only the log is damaged: the replica still knows its term and vote. */
    boolean logDamage(State s, int i) {
        Replica p = s.r[i];
        int term = p.term, votedFor = p.votedFor;
        damage(s, i);
        p.term = term;
        p.votedFor = votedFor;
        return true;
    }

    /** The disk lost the last entry although it confirmed the sync, and nothing shows it but the cut. */
    boolean tailDamage(State s, int i) {
        Replica p = s.r[i];
        if (p.len == 0) {
            return false;
        }
        cut(s, i, p.len - 1);
        if (!is(Mutant.TAIL_CUT_NOT_MARKED)) {
            p.mark = Math.max(p.mark, UNPROVEN);
            p.loss++;
        }
        p.up = false;
        State.clearVolatile(p, s.lim.n);
        return true;
    }

    /** Start: without proof of a whole log, the mark is written before anything else. */
    boolean restart(State s, int i, boolean interval) {
        Replica p = s.r[i];
        if (p.up) {
            return false;
        }
        boolean policyThatDecides = is(Mutant.NEW_POLICY_DECIDES) ? interval : p.interval;
        if (is(Mutant.MARK_LOST_ON_RESTART)) {
            p.mark = WHOLE;
        }
        if (p.powerLost && policyThatDecides) {
            p.mark = Math.max(p.mark, UNPROVEN);
            p.loss++;
        }
        p.powerLost = false;
        p.interval = interval;
        p.synced = p.len;                                  // the start reads and syncs what is there
        p.up = true;
        return true;
    }

    // ---------------------------------------------------------------- what must hold

    /**
     * A new leader holds every entry committed in an earlier term. The only exception: faults on a majority took
     * the entry, not all of them damaged directories, and no replica holds it any more.
     */
    static void checkLeader(State s, int c) {
        Replica p = s.r[c];
        if (s.leaderOf[p.term] != 0 && s.leaderOf[p.term] != c + 1) {
            throw new Violation("two leaders in term " + p.term);
        }
        s.leaderOf[p.term] = c + 1;
        for (int i = 1; i < s.committed.length; i++) {
            int id = s.committed[i];
            if (id == 0 || s.committedIn[i] >= p.term || i <= p.len && p.log[i] == id) {
                continue;
            }
            for (int q = 0; q < s.lim.n; q++) {
                if (i <= s.r[q].len && s.r[q].log[i] == id) {
                    throw new Violation("leader " + c + " lacks a committed entry that replica " + q + " holds");
                }
            }
            if (Integer.bitCount(s.lostBy[id]) < s.lim.majority()
                    || Integer.bitCount(s.damagedBy[id]) >= s.lim.majority()) {
                throw new Violation("leader " + c + " lacks a committed entry that faults on "
                        + Integer.bitCount(s.lostBy[id]) + " replica(s) took away");
            }
            s.committed[i] = s.committedIn[i] = 0;
        }
    }

    /**
     * A leader that has committed in its term and is confirmed by a majority serves a read. It must hold every
     * committed entry. Any set of replicas may be reachable, so it is enough to count all that would confirm.
     */
    void checkReads(State s) {
        for (int l = 0; l < s.lim.n; l++) {
            Replica a = s.r[l];
            if (!a.up || a.role != L || a.commit < a.noop) {
                continue;
            }
            int confirm = a.mark == WHOLE ? 1 : 0;
            for (int f = 0; f < s.lim.n; f++) {
                Replica b = s.r[f];
                confirm += f != l && b.up && b.term <= a.term
                        && (b.mark == WHOLE || is(Mutant.READS_COUNT_INCOMPLETE)) ? 1 : 0;
            }
            if (confirm < s.lim.majority()) {
                continue;
            }
            for (int i = 1; i < s.committed.length; i++) {
                if (s.committed[i] != 0 && (i > a.commit || a.log[i] != s.committed[i])) {
                    throw new Violation("leader " + l + " would answer a read without the entry committed at position " + i);
                }
            }
        }
    }

    /** Statement 5: once faults stop and everyone is reachable, the group writes again and no mark stays. */
    void checkRecovers(State from) {
        if (is(Mutant.INCOMPLETE_VOTES)) {
            return;                                        // this mistake has to show as a lost entry
        }
        State s = from.widened();
        int n = s.lim.n, damaged = 0;
        for (int i = 0; i < n; i++) {
            restart(s, i, s.r[i].interval);
            damaged += s.r[i].mark == DAMAGED ? 1 : 0;
        }
        if (damaged >= s.lim.majority()) {
            return;
        }
        for (int round = 0; round < 8; round++) {
            int l = -1, highest = 0;
            for (int i = 0; i < n; i++) {
                highest = Math.max(highest, s.r[i].term);
                if (s.r[i].role == L && (l < 0 || s.r[i].term > s.r[l].term)) {
                    l = i;
                }
            }
            if (l >= 0 && s.r[l].term < highest) {
                follow(s, s.r[l], highest);
                continue;
            }
            if (l < 0) {
                for (int c = 0; c < n && l < 0; c++) {
                    s.r[c].term = Math.max(s.r[c].term, highest);
                    if (s.r[c].role == L || !campaign(s, c)) {
                        continue;
                    }
                    highest = s.r[c].term;
                    for (int v = 0; v < n; v++) {
                        vote(s, c, v);
                        receiveVote(s, c, v);
                    }
                    l = win(s, c) ? c : -1;
                }
                if (l < 0) {
                    continue;
                }
            }
            int before = s.r[l].commit;
            for (int pass = 0; pass < 4; pass++) {
                write(s, l);
                for (int f = 0; f < n; f++) {
                    for (int k = 0; k <= s.r[l].len; k++) {
                        copy(s, l, f, true);
                    }
                    if (f != l) {
                        confirm(s, l, f);
                    }
                }
                commit(s, l);
                for (int f = 0; f < n; f++) {
                    for (int i = 0; i < n; i++) {
                        askTerm(s, f, i);
                    }
                    countAgain(s, l, f);
                }
            }
            boolean marks = false;
            for (Replica p : s.r) {
                marks |= p.mark != WHOLE;
            }
            if (s.r[l].commit > before && !marks) {
                return;
            }
            if (s.r[l].commit == before && !is(Mutant.NO_STEP_DOWN)) {
                stepDown(s, l);
            }
        }
        throw new Violation("the group does not recover after faults stop");
    }

    // ---------------------------------------------------------------- exploring

    interface Step {
        boolean apply(State s);
    }

    record Named(String name, boolean fault, Step step) {
    }

    List<Named> steps(Limits lim, boolean walking) {
        List<Named> all = new ArrayList<>();
        for (int x = 0; x < lim.n; x++) {
            int i = x;
            all.add(new Named("campaign " + i, false, s -> campaign(s, i)));
            all.add(new Named("win " + i, false, s -> win(s, i)));
            all.add(new Named("write " + i, false, s -> write(s, i)));
            all.add(new Named("commit " + i, false, s -> commit(s, i)));
            all.add(new Named("stepDown " + i, false, s -> stepDown(s, i)));
            if (lim.interval) {
                all.add(new Named("sync " + i, false, s -> sync(s, i)));
            }
            for (int y = 0; y < lim.n; y++) {
                int j = y;
                if (i == j) {
                    continue;
                }
                all.add(new Named("vote " + j + " for " + i, false, s -> vote(s, i, j)));
                all.add(new Named("receiveVote " + j + " at " + i, false, s -> receiveVote(s, i, j)));
                all.add(new Named("copy " + i + " to " + j, false, s -> copy(s, i, j, true)));
                all.add(new Named("copy " + i + " to " + j + ", confirmation lost", false, s -> copy(s, i, j, false)));
                all.add(new Named("confirm " + j + " at " + i, false, s -> confirm(s, i, j)));
                all.add(new Named("askTerm " + j + " of " + i, false, s -> askTerm(s, j, i)));
                if (walking) {
                    all.add(new Named("tell " + j + " by " + i, false, s -> tell(s, i, j)));
                } else {
                    all.add(new Named("countAgain " + j + " by " + i, false, s -> countAgain(s, i, j)));
                }
            }
            all.add(new Named("restart " + i, false, s -> restart(s, i, s.r[i].interval)));
            if (lim.policySwitch) {
                all.add(new Named("restart " + i + " with the other policy", false,
                        s -> restart(s, i, !s.r[i].interval)));
            }
            all.add(new Named("kill " + i, true, s -> kill(s, i)));
            all.add(new Named("damage " + i, true, s -> damage(s, i)));
            all.add(new Named("tailDamage " + i, true, s -> tailDamage(s, i)));
            if (walking) {
                all.add(new Named("hearTold " + i, false, s -> hearTold(s, i)));
                all.add(new Named("logDamage " + i, true, s -> logDamage(s, i)));
                all.add(new Named("tailDamage " + i + " twice", true, s -> tailDamage(s, i) && tailDamage(s, i)));
            }
            if (lim.interval) {
                for (int k = 0; k <= lim.maxEntries; k++) {
                    int keep = k;
                    all.add(new Named("powerLoss " + i + " keeps " + keep, true, s -> powerLoss(s, i, keep)));
                }
            } else {
                all.add(new Named("powerLoss " + i, true, s -> powerLoss(s, i, s.r[i].len)));
            }
        }
        return all;
    }

    /**
     * Set of 64-bit state hashes, split into parts so that threads rarely wait for each other. Two states with the
     * same hash count as one; with 60 million states the chance that this happens at all is about 1 in 10,000.
     */
    static final class Seen {
        static final int PARTS = 1 << 10;
        final Part[] parts = new Part[PARTS];

        Seen() {
            Arrays.setAll(parts, i -> new Part());
        }

        boolean add(byte[] state) {
            long x = 0x9E3779B97F4A7C15L;
            for (byte v : state) {
                x = (x ^ v) * 0xFF51AFD7ED558CCDL;
                x ^= x >>> 32;
            }
            x = (x ^ x >>> 29) * 0xC4CEB9FE1A85EC53L;
            x ^= x >>> 32;
            return parts[(int) (x >>> 54)].add(x == 0 ? 1 : x);
        }

        long size() {
            return Arrays.stream(parts).mapToLong(p -> p.size).sum();
        }

        static final class Part {
            long[] a = new long[1 << 8];
            int size;

            synchronized boolean add(long x) {
                if (size * 10L > a.length * 7L) {
                    long[] old = a;
                    a = new long[old.length * 2];
                    size = 0;
                    for (long v : old) {
                        if (v != 0) {
                            add(v);
                        }
                    }
                }
                int m = a.length - 1, i = (int) x & m;
                while (a[i] != 0) {
                    if (a[i] == x) {
                        return false;
                    }
                    i = i + 1 & m;
                }
                a[i] = x;
                size++;
                return true;
            }
        }
    }

    record Result(long states, boolean complete, String failure, List<String> trace) {
    }

    /** A state whose successors are not explored yet, with the number of the state it came from. */
    record Node(byte[] state, int parent, short by) {
    }

    /** Most values are below 14, so half a byte holds them; 15 announces a full byte. */
    static byte[] squeeze(byte[] x) {
        int halves = 0;
        for (byte v : x) {
            halves += v + 1 < 15 ? 1 : 3;
        }
        byte[] out = new byte[(halves + 1) / 2];
        int at = 0;
        for (byte v : x) {
            int u = v + 1;
            if (u < 15) {
                at = half(out, at, u);
            } else {
                at = half(out, half(out, half(out, at, 15), u >> 4), u & 15);
            }
        }
        return out;
    }

    private static int half(byte[] out, int at, int v) {
        out[at >> 1] |= (byte) ((at & 1) == 0 ? v : v << 4);
        return at + 1;
    }

    static byte[] expand(byte[] in, int length) {
        byte[] out = new byte[length];
        int at = 0;
        for (int i = 0; i < length; i++) {
            int u = in[at >> 1] >> ((at++ & 1) << 2) & 15;
            if (u == 15) {
                int high = in[at >> 1] >> ((at++ & 1) << 2) & 15;
                u = high << 4 | in[at >> 1] >> ((at++ & 1) << 2) & 15;
            }
            out[i] = (byte) (u - 1);
        }
        return out;
    }

    record Failure(int at, String step, String message) {
    }

    /** For each explored state, its parent and the step that led to it: enough to write down a schedule. */
    static final class History {
        static final int BLOCK = 1 << 20;
        final List<int[]> parent = new ArrayList<>();
        final List<short[]> by = new ArrayList<>();
        int size;

        int add(Node n) {
            if (size == parent.size() * BLOCK) {
                parent.add(new int[BLOCK]);
                by.add(new short[BLOCK]);
            }
            parent.getLast()[size % BLOCK] = n.parent;
            by.getLast()[size % BLOCK] = n.by;
            return size++;
        }

        List<String> trace(List<Named> steps, Failure f) {
            ArrayDeque<String> out = new ArrayDeque<>();
            if (f.step != null) {
                out.addFirst(f.step);
            }
            for (int i = f.at, up; (up = parent.get(i / BLOCK)[i % BLOCK]) >= 0; i = up) {
                out.addFirst(steps.get(by.get(i / BLOCK)[i % BLOCK]).name);
            }
            return new ArrayList<>(out);
        }
    }

    /** The state after a given schedule. */
    static State begin(Limits lim, List<Named> steps, String... first) {
        State start = new State(lim);
        for (String name : first) {
            Named step = steps.stream().filter(x -> x.name.equals(name)).findFirst().orElseThrow();
            if (!step.step.apply(start)) {
                throw new IllegalStateException("cannot do '" + name + "' in the given schedule");
            }
            start.faults += step.fault ? 1 : 0;
        }
        return start;
    }

    /** Every reachable state within the limits, level by level, so a failure comes with a shortest schedule. */
    Result explore(Limits lim, long maxStates, String... first) {
        List<Named> steps = steps(lim, false);
        Seen seen = new Seen();
        History history = new History();
        State start = begin(lim, steps, first);
        seen.add(start.canonical());
        int length = start.pack().length;
        Object[] level = {new Node(squeeze(start.pack()), -1, (short) 0)};
        AtomicReference<Failure> failure = new AtomicReference<>();
        while (level.length > 0 && failure.get() == null && seen.size() < maxStates) {
            Object[] here = level;
            int base = history.size;
            if (seen.size() > 1_000_000) {
                Runtime rt = Runtime.getRuntime();
                System.err.printf("  %,d states, %,d to explore, %,d MB in use%n", seen.size(), here.length,
                        (rt.totalMemory() - rt.freeMemory()) >> 20);
            }
            for (Object n : here) {
                history.add((Node) n);
            }
            level = IntStream.range(0, here.length).parallel().boxed().mapMulti((Integer at, Consumer<Node> out) -> {
                if (failure.get() != null) {
                    return;
                }
                State s = State.unpack(lim, expand(((Node) here[at]).state, length));
                here[at] = null;                           // explored states are not needed again
                try {
                    checkReads(s);
                    checkRecovers(s);
                } catch (Violation v) {
                    failure.compareAndSet(null, new Failure(base + at, null, v.getMessage()));
                    return;
                }
                for (int k = 0; k < steps.size(); k++) {
                    Named step = steps.get(k);
                    if (step.fault && s.faults >= lim.maxFaults) {
                        continue;
                    }
                    State next = s.copy();
                    try {
                        if (!step.step.apply(next)) {
                            continue;
                        }
                    } catch (Violation v) {
                        failure.compareAndSet(null, new Failure(base + at, step.name, v.getMessage()));
                        return;
                    }
                    next.faults += step.fault ? 1 : 0;
                    if (seen.add(next.canonical())) {
                        out.accept(new Node(squeeze(next.pack()), base + at, (short) k));
                    }
                }
            }).toArray();
        }
        Failure f = failure.get();
        return new Result(seen.size(), f == null && level.length == 0, f == null ? null : f.message,
                f == null ? null : history.trace(steps, f));
    }

    /** Random walks, for groups and limits too large to explore fully. Each walk has its own seed. */
    Result walk(Limits lim, int walks, int length, long seed, String... first) {
        List<Named> steps = steps(lim, true);
        LongAdder visited = new LongAdder();
        State start = begin(lim, steps, first);
        Result failed = IntStream.range(0, walks).parallel().mapToObj(w -> {
            Random random = new Random(seed * 1_000_003 + w);
            State s = start.copy();
            List<String> trace = new ArrayList<>(Arrays.asList(first));
            int taken = 0;
            try {
                for (int tries = 0; taken < length && tries < length * 20; tries++) {
                    Named step = steps.get(random.nextInt(steps.size()));
                    if (step.fault && (s.faults >= lim.maxFaults || random.nextInt(12) != 0)) {
                        continue;
                    }
                    State next = s.copy();
                    trace.add(step.name);
                    if (!step.step.apply(next)) {
                        trace.removeLast();
                        continue;
                    }
                    next.faults += step.fault ? 1 : 0;
                    s = next;
                    checkReads(s);
                    if (++taken % 8 == 0) {
                        checkRecovers(s);
                    }
                }
                return null;
            } catch (Violation v) {
                return new Result(0, false, v.getMessage() + " (walk " + w + ")", trace);
            } finally {
                visited.add(taken);
            }
        }).filter(Objects::nonNull).findAny().orElse(null);
        return failed != null ? new Result(visited.sum(), false, failed.failure, failed.trace)
                : new Result(visited.sum(), true, null, null);
    }

    // ---------------------------------------------------------------- the cases

    /** One check. A case with a mutant must fail, every other one must pass. */
    record Case(String name, Limits lim, Mutant mutant, int walks, String... first) {
    }

    static final String[] COMMITTED_ON_0_AND_1 = {"campaign 0", "vote 1 for 0", "receiveVote 1 at 0", "win 0",
            "copy 0 to 1", "confirm 1 at 0", "commit 0"};

    static String[] then(String... more) {
        String[] all = Arrays.copyOf(COMMITTED_ON_0_AND_1, COMMITTED_ON_0_AND_1.length + more.length);
        System.arraycopy(more, 0, all, COMMITTED_ON_0_AND_1.length, more.length);
        return all;
    }

    static List<Case> cases() {
        return List.of(
                // every order within the limits: replicas, terms, entries, faults, interval sync, policy switch
                new Case("one-per-write", new Limits(1, 4, 5, 4, false, false), null, 0),
                new Case("one-interval", new Limits(1, 3, 4, 3, true, true), null, 0),
                new Case("two-per-write", new Limits(2, 3, 4, 2, false, false), null, 0),
                new Case("two-interval", new Limits(2, 2, 3, 2, true, true), null, 0),
                new Case("three-per-write", new Limits(3, 2, 3, 1, false, false), null, 0),
                new Case("three-per-write-faults", new Limits(3, 2, 2, 2, false, false), null, 0),
                new Case("three-interval", new Limits(3, 2, 2, 1, true, false), null, 0),
                // random schedules with wider limits
                new Case("walk-three-per-write", new Limits(3, 6, 8, 5, false, false), null, 300_000),
                new Case("walk-three-interval", new Limits(3, 6, 8, 5, true, true), null, 300_000),
                new Case("walk-five-per-write", new Limits(5, 6, 8, 5, false, false), null, 300_000),
                new Case("walk-five-interval", new Limits(5, 6, 8, 5, true, true), null, 300_000),
                // deliberate mistakes, from the start of the schedule that shows them
                new Case("broken-mark-lost", new Limits(3, 3, 3, 2, false, false), Mutant.MARK_LOST_ON_RESTART, 0,
                        then("damage 1", "restart 1")),
                new Case("broken-count-at-commit", new Limits(3, 3, 4, 2, false, false), Mutant.COUNT_AT_KNOWN_COMMIT, 0,
                        "campaign 0", "vote 1 for 0", "receiveVote 1 at 0", "win 0", "copy 0 to 2", "copy 0 to 1",
                        "confirm 1 at 0", "write 0", "copy 0 to 1", "confirm 1 at 0", "commit 0", "damage 1", "kill 0",
                        "restart 0", "campaign 0", "vote 2 for 0", "receiveVote 2 at 0", "win 0", "restart 1"),
                new Case("broken-no-step-down", new Limits(2, 2, 3, 1, false, false), Mutant.NO_STEP_DOWN, 0),
                new Case("broken-no-full-election", new Limits(2, 2, 3, 1, false, false), Mutant.NO_FULL_ELECTION, 0),
                new Case("broken-marks-kept", new Limits(1, 2, 3, 1, true, false), Mutant.MARKS_KEPT_AFTER_FULL, 0),
                new Case("broken-incomplete-votes", new Limits(3, 3, 3, 1, false, false), Mutant.INCOMPLETE_VOTES, 0,
                        then("damage 1", "restart 1")),
                new Case("broken-new-policy", new Limits(3, 3, 3, 1, true, true), Mutant.NEW_POLICY_DECIDES, 0,
                        then("powerLoss 1 keeps 0", "restart 1 with the other policy")),
                new Case("broken-full-ignores-damage", new Limits(2, 3, 3, 2, false, false), Mutant.FULL_IGNORES_DAMAGE, 0,
                        then("damage 0", "damage 1", "restart 0", "restart 1")),
                new Case("broken-tail-cut", new Limits(3, 3, 3, 1, false, false), Mutant.TAIL_CUT_NOT_MARKED, 0,
                        then("tailDamage 1", "restart 1")),
                new Case("broken-promise-forgotten", new Limits(3, 2, 2, 2, false, false), Mutant.PROMISE_FORGOTTEN, 0,
                        "damage 0", "restart 0", "campaign 0", "vote 1 for 0", "receiveVote 1 at 0", "vote 2 for 0",
                        "receiveVote 2 at 0", "campaign 1", "vote 2 for 1", "receiveVote 2 at 1", "damage 2", "restart 2"),
                new Case("broken-reads", new Limits(3, 2, 3, 1, false, false), Mutant.READS_COUNT_INCOMPLETE, 0,
                        then("campaign 1", "vote 2 for 1", "receiveVote 2 at 1", "win 1", "copy 1 to 2", "copy 1 to 2",
                                "confirm 2 at 1", "commit 1", "damage 2")),
                new Case("broken-mark-unchecked", new Limits(3, 3, 6, 2, false, false), Mutant.MARK_REMOVED_UNCHECKED,
                        100_000, then("damage 1", "restart 1", "copy 0 to 1", "confirm 1 at 0", "write 0", "copy 0 to 2",
                                "copy 0 to 2", "confirm 2 at 0", "commit 0", "copy 0 to 1", "confirm 1 at 0",
                                "askTerm 1 of 0", "askTerm 1 of 2", "tell 1 by 0", "hearTold 1", "write 0", "copy 0 to 1",
                                "confirm 1 at 0", "commit 0", "damage 1", "restart 1", "askTerm 1 of 0", "askTerm 1 of 2")));
    }

    /** More states than this do not fit into 3 GB. */
    static final long MAX_STATES = 80_000_000;

    public static void main(String[] args) {
        // One case per start, on at most 6 cores, so that a run leaves the machine usable.
        System.setProperty("java.util.concurrent.ForkJoinPool.common.parallelism", "5");
        if (args.length != 1 || args[0].equals("list")) {
            System.out.println("Usage: java -Xmx3g -XX:ActiveProcessorCount=6 tools/recovery-model/RecoveryModel.java <case>");
            cases().forEach(c -> System.out.println("  " + c.name));
            return;
        }
        if (Runtime.getRuntime().availableProcessors() > 6) {
            System.err.println("Add -XX:ActiveProcessorCount=6: it also limits the garbage collector.");
            System.exit(2);
        }
        Case c = cases().stream().filter(x -> x.name.equals(args[0])).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown case '" + args[0] + "', see 'list'"));
        long since = System.nanoTime();
        RecoveryModel model = new RecoveryModel(c.mutant == null ? EnumSet.noneOf(Mutant.class) : EnumSet.of(c.mutant));
        Result r = c.walks > 0 ? model.walk(c.lim, c.walks, 120, 20261216, c.first) : model.explore(c.lim, MAX_STATES, c.first);
        boolean ok = c.mutant == null ? r.failure == null && r.complete : r.failure != null;
        System.out.printf("%s %s: %s; %,d %s in %d s; %s%n", ok ? "PASS" : "FAIL", c.name, show(c.lim), r.states,
                c.walks > 0 ? "steps in " + String.format("%,d", c.walks) + " walks" : "states",
                (System.nanoTime() - since) / 1_000_000_000,
                r.failure != null ? (c.mutant == null ? "" : "caught: ") + r.failure
                        : r.complete ? c.walks > 0 ? "no failure" : "complete, no failure" : "stopped at the state limit");
        if (r.failure != null && (c.mutant == null || !ok)) {
            r.trace.forEach(x -> System.out.println("    " + x));
        }
        System.exit(ok ? 0 : 1);
    }

    static String show(Limits l) {
        return l.n + " replica(s), " + (l.interval ? l.policySwitch ? "interval with switch" : "interval" : "per-write")
                + ", terms " + l.maxTerm + ", entries " + l.maxEntries + ", faults " + l.maxFaults;
    }
}
