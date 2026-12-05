package pt.ulisboa.fc.ppc.sudoku.control;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.model.AnalysisTag;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.model.PuzzleTask;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.policy.CostEstimate;
import pt.ulisboa.fc.ppc.sudoku.policy.FixedG;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.runtime.Engine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass.*;

class ControllerTest {

    static final Puzzle EASY_PUZZLE =
            Puzzle.parse(".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4");
    static final long MS = 1_000_000L;

    /** Records what it was shown and doubles G at every tick, like an adaptive policy would change it. */
    static final class Probe implements Policy {
        final List<MetricsSnapshot> seen = new ArrayList<>();
        long g = 1_000;

        @Override
        public int batchSize(CostEstimate workerCost) {
            return 1;
        }

        @Override
        public long splitBudgetNs(PuzzleTask task) {
            return g;
        }

        @Override
        public long grainNs() {
            return g;
        }

        @Override
        public void onControlTick(MetricsSnapshot window) {
            seen.add(window);
            g *= 2;
        }

        @Override
        public String name() {
            return "probe";
        }
    }

    @Test
    void policySeesTheLatencyOfAllClassesInTheWindowOnly() {
        Probe p = new Probe();
        Engine e = new Engine(2, 100, p);   // never started: the test records latencies itself
        Controller c = new Controller(e, p, () -> 0, 100, 0);
        for (int i = 1; i <= 99; i++) {
            e.latencies().record(0, EASY, i * MS, true);
        }
        e.latencies().record(1, HARD, 500 * MS, true);

        Controller.Tick t = c.tick(50 * MS);
        MetricsSnapshot s = p.seen.get(0);
        assertSame(s, t.snapshot());
        assertEquals(100, s.completed());
        assertEquals(99 * MS, s.p99Ns(), MS);            // the hard outlier is above the 99th percentile
        assertEquals(99, t.byClass().get(EASY).getTotalCount());
        assertEquals(1, t.byClass().get(HARD).getTotalCount());

        MetricsSnapshot next = c.tick(100 * MS).snapshot();
        assertEquals(0, next.completed(), "a window holds only what completed since the previous tick");
        assertEquals(0, next.p99Ns());
    }

    @Test
    void windowTimesAndDropsAreDifferencesBetweenTicks() {
        Probe p = new Probe();
        Engine e = new Engine(2, 100, p);
        AtomicInteger dropped = new AtomicInteger();
        long start = 7 * MS;
        Controller c = new Controller(e, p, dropped::get, 100, start);

        dropped.set(3);
        MetricsSnapshot a = c.tick(start + 50 * MS).snapshot();
        dropped.set(5);
        MetricsSnapshot b = c.tick(start + 120 * MS).snapshot();

        assertEquals(50 * MS, a.tNs());
        assertEquals(50 * MS, a.windowNs());
        assertEquals(3, a.dropped());
        assertEquals(120 * MS, b.tNs());
        assertEquals(70 * MS, b.windowNs());
        assertEquals(2, b.dropped());
    }

    @Test
    void snapshotHasTheQueueAndTheTickReportsGAfterThePolicyReacted() {
        Probe p = new Probe();
        Engine e = new Engine(2, 100, p);
        for (int i = 0; i < 4; i++) {
            e.queue().add(Request.of(i, EASY_PUZZLE, 0, new AnalysisTag(DifficultyClass.EASY, "test")));
        }
        Controller c = new Controller(e, p, () -> 0, 100, 0);

        Controller.Tick t = c.tick(50 * MS);
        assertEquals(4, t.snapshot().queueLength());
        assertEquals(100, t.snapshot().queueCapacity());
        assertEquals(0, t.snapshot().partsWaiting());
        assertEquals(2_000, t.gNs());
    }

    @Test
    void workDoneBetweenTwoTicksReachesThePolicy() throws InterruptedException {
        Probe p = new Probe();
        Engine e = new Engine(2, 100, new FixedG(1_000_000));
        Controller c = new Controller(e, p, () -> 0, 100, 0);
        e.start();
        try {
            for (int i = 0; i < 20; i++) {
                e.queue().add(Request.of(i, EASY_PUZZLE, System.nanoTime(),
                        new AnalysisTag(DifficultyClass.EASY, "test")));
            }
            assertTrue(e.awaitCompleted(20, 5_000 * MS));
        } finally {
            e.shutdown();
        }
        MetricsSnapshot first = c.tick(50 * MS).snapshot();
        assertTrue(first.busyNs() > 0);
        assertTrue(first.queueNs() > 0);
        assertTrue(first.nodes() >= 20, "at least one node per puzzle, got " + first.nodes());
        assertEquals(0, first.wastedNodes(), "nothing is wasted without splits");

        MetricsSnapshot second = c.tick(100 * MS).snapshot();
        assertEquals(0, second.busyNs());
        assertEquals(0, second.nodes());
    }

    @Test
    void fixedPolicyKeepsItsGrain() {
        Policy f = new FixedG(300_000);
        Engine e = new Engine(1, 10, f);
        Controller c = new Controller(e, f, () -> 0, 10, 0);
        assertEquals(300_000, c.tick(50 * MS).gNs());
        assertEquals(300_000, c.tick(100 * MS).gNs());
    }
}
