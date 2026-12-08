package pt.ulisboa.fc.ppc.sudoku.runtime;

import org.HdrHistogram.Histogram;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.AnalysisTag;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.model.PuzzleTask;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.model.RequestContext;
import pt.ulisboa.fc.ppc.sudoku.policy.CostEstimate;
import pt.ulisboa.fc.ppc.sudoku.policy.FixedG;
import pt.ulisboa.fc.ppc.sudoku.policy.NeverSplit;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.solver.Board;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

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
        awaitPartsEnded(out);
        e.shutdown();
        return e;
    }

    /**
     * Waits until every part of these requests has ended. A request completes as soon as one part solves
     * it; its cancelled parts may still be queued and are ended only by workers that keep running.
     */
    static void awaitPartsEnded(List<Request> rs) throws InterruptedException {
        long deadline = System.nanoTime() + 10 * SECOND;
        for (Request r : rs) {
            while (r.ctx().outstandingParts() > 0) {
                assertTrue(System.nanoTime() < deadline, "a part never ended");
                Thread.sleep(1);
            }
        }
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
    void queueTimeLeavesOutWaitingForWork() throws InterruptedException {
        // Low load: one worker, 50 easy puzzles sent 2 ms apart, so it is idle most of the time.
        Engine e = new Engine(1, 100, new FixedG(200_000));
        e.start();
        for (int i = 0; i < 50; i++) {
            assertTrue(e.queue().offer(Request.of(i, EASY, System.nanoTime(), new AnalysisTag(DifficultyClass.EASY, "test"))));
            Thread.sleep(2);
        }
        assertTrue(e.awaitCompleted(50, 30 * SECOND));
        e.shutdown();
        // Taking 50 requests costs microseconds; about 100 ms of waiting must not be counted.
        assertTrue(e.queueNs() < 5_000_000, "queue time includes idle waiting: " + e.queueNs() / 1e6 + " ms");
    }

    @Test
    void aWorkerThatFailsStopsTheRunWithItsError() throws InterruptedException {
        // Two 1s in the first row: parses, but the worker's Board.of throws.
        Puzzle broken = Puzzle.parse("11" + ".".repeat(79));
        Engine e = new Engine(2, 10, new FixedG(200_000));
        e.start();
        assertTrue(e.queue().offer(Request.of(0, broken, System.nanoTime(), new AnalysisTag(DifficultyClass.EASY, "test"))));
        long t0 = System.nanoTime();
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> e.awaitCompleted(1, 10 * SECOND));
        assertTrue(System.nanoTime() - t0 < 5 * SECOND, "should fail fast, not wait for the timeout");
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
        assertThrows(IllegalStateException.class, e::shutdown);
    }

    @Test
    @Timeout(10)
    void aWorkerThatFailsAfterTheExpectedCompletionsStillInvalidatesTheRun() throws InterruptedException {
        // The second request makes the policy throw, after the first has already completed.
        Policy failsOnSecond = new Policy() {
            @Override
            public int batchSize(CostEstimate workerCost) {
                return 1;
            }

            @Override
            public long splitBudgetNs(PuzzleTask task) {
                if (task.id() == 1) {
                    throw new IllegalArgumentException("broken policy");
                }
                return Long.MAX_VALUE;
            }

            @Override
            public long grainNs() {
                return Long.MAX_VALUE;
            }

            @Override
            public String name() {
                return "failsOnSecond";
            }
        };
        Engine e = new Engine(1, 10, failsOnSecond);
        fill(e, 2, EASY, DifficultyClass.EASY);
        e.start();
        while (!e.queue().isEmpty()) {
            Thread.sleep(1);
        }
        IllegalStateException ex = assertThrows(IllegalStateException.class, e::shutdown);
        assertEquals(1, e.completed(), "the expected completion happened before the failure");
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    }

    @Test
    void requestsSentBeforeTheMeasuredPhaseAreLeftOutOfTotalsAndCounters()throws InterruptedException {
        Engine e = new Engine(1, 100, new NeverSplit(1));
        long t0 = System.nanoTime();
        e.latencies().measureFrom(t0);
        for (int i = 0; i < 50; i++) {
            long sent = i < 20 ? t0 - SECOND : t0;   // 20 warm-up requests, then 30 measured ones
            assertTrue(e.queue().offer(Request.of(i, EASY, sent, new AnalysisTag(DifficultyClass.EASY, "test"))));
        }
        e.start();
        assertTrue(e.awaitCompleted(50, 30 * SECOND));
        e.shutdown();
        assertEquals(50, e.completed(), "every request still completes");
        assertEquals(30, e.latencies().totals().get(DifficultyClass.EASY).getTotalCount());
        assertEquals(30, e.batches(), "batch size 1: one batch per measured request");
    }

    @Test
    void shutdownStopsIdleWorkers() throws InterruptedException {
        Engine e = new Engine(4, 10, new FixedG(100_000));
        e.start();
        long t0 = System.nanoTime();
        e.shutdown();
        assertTrue(System.nanoTime() - t0 < SECOND, "workers did not notice stop while idle");
    }

    /** A very hard puzzle for this solver (about 0.1 s alone), so splitting has time to happen. */
    static final Puzzle VERY_HARD = Puzzle.parse(".....18....6..7....5......2....5.4....1.6..........29.8....9.......1...6.4.......");

    @Test
    void aHardPuzzleIsSplitAndSolvedOnce() throws InterruptedException {
        List<Request> rs = new ArrayList<>();
        Engine e = run(8, new FixedG(200_000), 1, VERY_HARD, DifficultyClass.HARD, rs);
        Request r = rs.get(0);

        assertTrue(e.splits() > 0, "expected the search to be split");
        assertTrue(e.partsRun() > 0, "expected other workers to run parts");
        assertTrue(e.capped() <= 1, "a request is counted at most once: " + e.capped());
        assertEquals(0, e.errors());
        assertEquals(1, e.completed());
        assertEquals(Solver.solve(VERY_HARD).solution(), r.ctx().solution());
        assertEquals(0, r.ctx().outstandingParts(), "every part must have ended");
        assertEquals(1, e.latencies().totals().get(DifficultyClass.HARD).getTotalCount());
    }

    @Test
    void manySplitRequestsAreAllSolvedWithNoLostParts() throws InterruptedException {
        List<Request> rs = new ArrayList<>();
        Engine e = run(8, new FixedG(20_000), 200, HARD, DifficultyClass.HARD, rs);
        assertEquals(200, e.completed());
        assertEquals(0, e.errors());
        for (Request r : rs) {
            assertTrue(r.ctx().isSolved());
            assertEquals(0, r.ctx().outstandingParts());
        }
        assertEquals(200, e.latencies().totals().get(DifficultyClass.HARD).getTotalCount());
    }

    /** The most expensive puzzle of the calibration sample: large enough to be split far past the cap. */
    static final Puzzle HARDEST = Puzzle.parse("........1.....2.....3....45.....6..2.4..7....7....8......3...7...2...8..8...1....");

    @Test
    void oneRequestIsNeverCutIntoMoreThanTheMaximumParts() throws InterruptedException {
        // A 1 ns grain asks for a split at every check, far more often than the cap allows.
        Engine e = run(8, new FixedG(1), 1, HARDEST, DifficultyClass.HARD, new ArrayList<>());
        assertTrue(e.splits() <= RequestContext.MAX_PARTS - 1, "splits: " + e.splits());
        // Whether the cap gets to refuse depends on timing (the puzzle may be solved first), so only the bound is fixed.
        assertTrue(e.capped() <= 1, "a request is counted at most once: " + e.capped());
        assertEquals(0, e.errors());
        assertEquals(1, e.completed());
    }

    /**
     * One worker, one new request and one waiting part. The order of the policy's calls shows which the
     * worker ran first; part p and request 0 each get exactly one call (the policy never splits).
     */
    static List<Long> firstRun(PartOrder order) throws InterruptedException {
        List<Long> ran = new CopyOnWriteArrayList<>();
        Policy recording = new Policy() {
            @Override
            public int batchSize(CostEstimate workerCost) {
                return 1;
            }

            @Override
            public long splitBudgetNs(PuzzleTask task) {
                ran.add(task.id());
                return Long.MAX_VALUE;
            }

            @Override
            public long grainNs() {
                return Long.MAX_VALUE;
            }

            @Override
            public String name() {
                return "recording";
            }
        };
        Engine e = new Engine(1, 10, recording, order);
        Request withPart = Request.of(1, HARD, System.nanoTime(), new AnalysisTag(DifficultyClass.HARD, "test"));
        Board b = Board.of(HARD);
        int cell = 0;
        while (b.get(cell) != 0) {
            cell++;
        }
        e.addPart(withPart, new Solver.Part(b, cell, b.candidates(cell)));
        fill(e, 1, EASY, DifficultyClass.EASY);   // request id 0
        e.start();
        long deadline = System.nanoTime() + 10 * SECOND;
        while (ran.size() < 2) {
            assertTrue(System.nanoTime() < deadline, "the worker did not run both");
            Thread.sleep(1);
        }
        e.shutdown();
        return ran;
    }

    @Test
    @Timeout(10)
    void aPartOfAnAlreadySolvedRequestIsSettledWithoutSearching() throws InterruptedException {
        Engine e = new Engine(1, 10, new FixedG(1_000_000));
        Request solved = Request.of(0, HARD, System.nanoTime(), new AnalysisTag(DifficultyClass.HARD, "test"));
        Board b = Board.of(HARD);
        int cell = 0;
        while (b.get(cell) != 0) {
            cell++;
        }
        e.addPart(solved, new Solver.Part(b, cell, b.candidates(cell)));
        solved.ctx().trySolve(HARD);         // another part won before this one was taken
        solved.ctx().endPart();              // the winner's own part
        e.start();
        long deadline = System.nanoTime() + 5 * SECOND;
        while (solved.ctx().outstandingParts() > 0) {
            assertTrue(System.nanoTime() < deadline, "the waiting part was never settled");
            Thread.sleep(1);
        }
        e.shutdown();
        assertEquals(0, e.partsRun(), "a settled part is not a part that ran");
        assertEquals(0, e.wastedNodes());
        assertEquals(0, e.errors());
    }

    @Test
    @Timeout(20)
    void aNewPartWakesAnIdleWorker() throws InterruptedException {
        // No request ever arrives, so without the wake-up a part waits for the end of a timed poll (1 to 15 ms).
        Engine e = new Engine(4, 10, new FixedG(1_000_000));
        e.start();
        long[] waits = new long[51];
        for (int i = 0; i < waits.length; i++) {
            Thread.sleep(20);
            Request r = Request.of(i, HARD, System.nanoTime(), new AnalysisTag(DifficultyClass.HARD, "test"));
            r.ctx().trySolve(HARD);          // already solved, so taking the part only settles it
            r.ctx().endPart();
            long t0 = System.nanoTime();
            e.addPart(r, new Solver.Part(Board.of(HARD), 2, 1));
            while (r.ctx().outstandingParts() > 0) {
                Thread.onSpinWait();
            }
            waits[i] = System.nanoTime() - t0;
        }
        e.shutdown();
        Arrays.sort(waits);
        assertTrue(waits[25] < 300_000, "median wait of a part: " + waits[25] / 1e3 + " us");
        assertEquals(0, e.batches(), "a wake-up is not a request");
    }

    @Test
    void partsFirstRunsTheWaitingPartBeforeTheNewRequest() throws InterruptedException {
        assertEquals(List.of(1L, 0L), firstRun(PartOrder.PARTS_FIRST));
    }

    @Test
    void requestsFirstRunsTheNewRequestBeforeTheWaitingPart() throws InterruptedException {
        assertEquals(List.of(0L, 1L), firstRun(PartOrder.REQUESTS_FIRST));
    }

    @Test
    void neverSplitNeverSplits() throws InterruptedException {
        Engine e = run(4, new NeverSplit(1), 1, VERY_HARD, DifficultyClass.HARD, new ArrayList<>());
        assertEquals(0, e.splits());
        assertEquals(0, e.capped());
        assertEquals(0, e.partsRun());
        assertEquals(1, e.completed());
    }
}
