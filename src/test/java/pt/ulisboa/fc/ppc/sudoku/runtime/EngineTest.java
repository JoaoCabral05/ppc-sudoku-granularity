package pt.ulisboa.fc.ppc.sudoku.runtime;

import org.HdrHistogram.Histogram;
import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.AnalysisTag;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.policy.FixedG;
import pt.ulisboa.fc.ppc.sudoku.policy.NeverSplit;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EngineTest {

    static final Puzzle EASY = Puzzle.parse(".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4");
    static final Puzzle HARD = Puzzle.parse("85...24..72......9..4.........1.7..23.5...9...4...........8..7..17..........36.4.");

    static final long SECOND = 1_000_000_000L;

    /** Puts n requests in the queue before the workers start, so batches can actually form. */
    static List<Request> fill(Engine e, int n, Puzzle p, DifficultyClass c) {
        List<Request> rs = new ArrayList<>();
        long now = System.nanoTime();
        for (int i = 0; i < n; i++) {
            Request r = Request.of(i, p, now, new AnalysisTag(c, "test"));
            rs.add(r);
            assertTrue(e.queue().offer(r));
        }
        return rs;
    }

    static Engine run(int workers, Policy policy, int n, Puzzle p, DifficultyClass c, List<Request> out) throws InterruptedException {
        Engine e = new Engine(workers, n, policy);
        out.addAll(fill(e, n, p, c));
        e.start();
        assertTrue(e.awaitCompleted(n, 30 * SECOND), "requests were not all finished");
        e.shutdown();
        return e;
    }

    @Test
    void everyRequestIsSolvedAndRecordedExactlyOnce() throws InterruptedException {
        List<Request> rs = new ArrayList<>();
        Engine e = run(8, new FixedG(200_000), 20_000, EASY, DifficultyClass.EASY, rs);

        assertEquals(20_000, e.completed());
        assertEquals(0, e.errors());
        for (Request r : rs) {
            assertTrue(r.ctx().isSolved());
            assertEquals(0, r.ctx().outstandingParts());
        }
        Map<DifficultyClass, Histogram> t = e.latencies().totals();
        assertEquals(20_000, t.get(DifficultyClass.EASY).getTotalCount());
        assertEquals(20_000, LatencyRecorder.all(t).getTotalCount());
    }

    @Test
    void largeGrainBatchesCheapPuzzles() throws InterruptedException {
        Engine e = run(2, new FixedG(1_000_000), 5_000, EASY, DifficultyClass.EASY, new ArrayList<>());
        assertTrue(e.batches() < 5_000 / 10, "expected large batches, got " + e.batches() + " batches");
    }

    @Test
    void tinyGrainTakesOneAtATime() throws InterruptedException {
        Engine e = run(2, new NeverSplit(1), 2_000, EASY, DifficultyClass.EASY, new ArrayList<>());
        assertEquals(2_000, e.batches());
    }

    @Test
    void latencyIncludesTheTimeSpentQueued() throws InterruptedException {
        // One worker, 50 hard puzzles all sent at once: the last waits behind the 49 others.
        Engine e = run(1, new NeverSplit(1), 50, HARD, DifficultyClass.HARD, new ArrayList<>());
        Histogram h = e.latencies().totals().get(DifficultyClass.HARD);
        assertEquals(50, h.getTotalCount());
        assertTrue(h.getMaxValue() > 40 * (e.busyNs() / 50), "max latency should cover the queueing");
    }

    @Test
    void shutdownStopsIdleWorkers() throws InterruptedException {
        Engine e = new Engine(4, 10, new FixedG(100_000));
        e.start();
        long t0 = System.nanoTime();
        e.shutdown();
        assertTrue(System.nanoTime() - t0 < SECOND, "workers did not notice stop while idle");
    }
}
