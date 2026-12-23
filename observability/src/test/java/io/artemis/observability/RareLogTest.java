package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class RareLogTest {

    // TST-011 U-2, U-3: at most once in a period, with the number of events held back.
    @Test
    void logsOnceInAPeriodWithWhatItHeldBack() {
        // A clock that starts just before it wraps around, as System.nanoTime() may.
        AtomicLong clock = new AtomicLong(Long.MAX_VALUE - 5);
        List<Long> lines = new ArrayList<>();
        RareLog log = RareLog.every(Duration.ofNanos(100), clock::get);
        log.log(lines::add);
        for (int i = 0; i < 7; i++) {
            log.log(lines::add);
        }
        assertEquals(List.of(0L), lines);
        clock.addAndGet(99);
        log.log(lines::add);
        assertEquals(List.of(0L), lines);
        clock.addAndGet(1);
        log.log(lines::add);
        assertEquals(List.of(0L, 8L), lines);
        clock.addAndGet(1_000);
        log.log(lines::add);
        assertEquals(List.of(0L, 8L, 0L), lines);
    }

    // TST-011 U-2: a broken precondition (STD-003 rule 3).
    @Test
    void refusesAPeriodThatIsNotLongerThanZero() {
        assertThrows(IllegalArgumentException.class, () -> RareLog.every(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> RareLog.every(Duration.ofNanos(-1)));
    }
}
