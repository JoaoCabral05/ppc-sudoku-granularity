package pt.ulisboa.fc.ppc.sudoku.metrics;

import org.HdrHistogram.Histogram;
import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass.*;

class LatencyRecorderTest {

    @Test
    void knownDelaysLandAtTheExpectedPercentiles() {
        LatencyRecorder rec = new LatencyRecorder(1);
        // 99 requests of 1 ms and one of 50 ms: p50 = 1 ms, max = 50 ms.
        for (int i = 0; i < 99; i++) rec.record(0, EASY, 1_000_000, true);
        rec.record(0, EASY, 50_000_000, true);
        Histogram h = rec.totals().get(EASY);
        assertEquals(100, h.getTotalCount());
        assertEquals(1_000_000, h.getValueAtPercentile(50), 1_000_000 * 0.001);
        assertEquals(50_000_000, h.getMaxValue(), 50_000_000 * 0.001);
    }

    @Test
    void classesAreKeptApart() {
        LatencyRecorder rec = new LatencyRecorder(2);
        rec.record(0, EASY, 5_000, true);
        rec.record(1, HARD, 3_000_000, true);
        rec.record(1, HARD, 4_000_000, true);
        Map<DifficultyClass, Histogram> t = rec.totals();
        assertEquals(1, t.get(EASY).getTotalCount());
        assertEquals(0, t.get(MEDIUM).getTotalCount());
        assertEquals(2, t.get(HARD).getTotalCount());
        assertEquals(3, LatencyRecorder.all(t).getTotalCount());
    }

    @Test
    void intervalsOnlyHoldNewValuesButTotalsKeepEverything() {
        LatencyRecorder rec = new LatencyRecorder(1);
        rec.record(0, EASY, 1_000, true);
        assertEquals(1, rec.interval().get(EASY).getTotalCount());
        rec.record(0, EASY, 2_000, true);
        rec.record(0, EASY, 3_000, true);
        assertEquals(2, rec.interval().get(EASY).getTotalCount());
        assertEquals(0, rec.interval().get(EASY).getTotalCount());
        assertEquals(3, rec.totals().get(EASY).getTotalCount());
    }

    @Test
    void warmUpSamplesReachIntervalsButNotTotals() {
        LatencyRecorder rec = new LatencyRecorder(1);
        rec.measureFrom(100);
        rec.record(0, MEDIUM, 9_000, rec.isMeasured(99));    // sent before the measured phase
        rec.record(0, MEDIUM, 1_000, rec.isMeasured(100));
        assertEquals(2, rec.interval().get(MEDIUM).getTotalCount());
        Histogram h = rec.totals().get(MEDIUM);
        assertEquals(1, h.getTotalCount());
        assertEquals(1_000, h.getMaxValue(), 1);
    }

    @Test
    void hugeValuesAreClampedAndNegativesRejected() {
        LatencyRecorder rec = new LatencyRecorder(1);
        rec.record(0, HARD, Long.MAX_VALUE, true);
        assertEquals(LatencyRecorder.HIGHEST_NS, rec.totals().get(HARD).getMaxValue(), LatencyRecorder.HIGHEST_NS * 0.001);
        assertThrows(IllegalArgumentException.class, () -> rec.record(0, HARD, -1, true));
    }

    @Test
    void concurrentWorkersLoseNothing() throws InterruptedException {
        int workers = 8, each = 100_000;
        LatencyRecorder rec = new LatencyRecorder(workers);
        List<Thread> ts = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            int id = w;
            ts.add(Thread.ofPlatform().start(() -> {
                for (int i = 0; i < each; i++) rec.record(id, EASY, 1_000 + i % 1_000, true);
            }));
        }
        // Take intervals while the workers are still recording, as the controller will.
        long seen = 0;
        while (ts.stream().anyMatch(Thread::isAlive)) {
            seen += rec.interval().get(EASY).getTotalCount();
        }
        for (Thread t : ts) t.join();
        seen += rec.interval().get(EASY).getTotalCount();
        assertEquals((long) workers * each, seen);
        assertEquals((long) workers * each, rec.totals().get(EASY).getTotalCount());
    }

    @Test
    void intervalReusesItsHistogramsWithoutCarryingOldValues() {
        LatencyRecorder rec = new LatencyRecorder(2);
        rec.record(0, EASY, 1_000, true);
        rec.record(1, EASY, 3_000, true);
        Histogram first = rec.interval().get(EASY);
        assertEquals(2, first.getTotalCount());

        rec.record(1, EASY, 5_000, true);
        Histogram second = rec.interval().get(EASY);
        assertSame(first, second, "no new histogram per tick");
        assertEquals(1, second.getTotalCount());
        assertEquals(5_000, second.getMaxValue(), 5);
        assertEquals(0, rec.interval().get(EASY).getTotalCount());
    }
}
