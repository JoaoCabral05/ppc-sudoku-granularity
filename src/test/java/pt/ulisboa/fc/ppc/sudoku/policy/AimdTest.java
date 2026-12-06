package pt.ulisboa.fc.ppc.sudoku.policy;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.control.MetricsSnapshot;
import pt.ulisboa.fc.ppc.sudoku.policy.Aimd.Direction;

import static org.junit.jupiter.api.Assertions.*;

class AimdTest {

    static final long US = 1_000;
    static final long MS = 1_000_000;
    static final long TARGET = 20 * MS;
    static final int CAPACITY = 10_000;

    /** G starts at 1 ms, may move between 100 µs and 5 ms, by steps of 100 µs. */
    static Aimd aimd(Direction d) {
        return new Aimd(d, 1 * MS, TARGET, 100 * US, 5 * MS, 100 * US);
    }

    /** A window with the given p99 and queue, no drops, and low overhead. */
    static MetricsSnapshot window(long p99Ns, int queueLength) {
        return new MetricsSnapshot(0, 50 * MS, 100, p99Ns, queueLength, CAPACITY, 0, 0,
                100 * MS, 1 * MS, 1_000_000, 0);
    }

    static MetricsSnapshot withDrops(MetricsSnapshot w, long dropped) {
        return new MetricsSnapshot(w.tNs(), w.windowNs(), w.completed(), w.p99Ns(), w.queueLength(), w.queueCapacity(),
                dropped, w.partsWaiting(), w.busyNs(), w.queueNs(), w.nodes(), w.wastedNodes());
    }

    @Test
    void reversedDoublesGWhenLatencyIsHighAndShrinksItWhenCalm() {
        Aimd a = aimd(Direction.REVERSED);
        a.onControlTick(window(TARGET + 1, 0));
        assertEquals(2 * MS, a.grainNs());
        a.onControlTick(window(TARGET / 2, 0));
        assertEquals(1_900 * US, a.grainNs());
        assertEquals(1_900 * US, a.splitBudgetNs(null), "workers see the new G");
    }

    @Test
    void reversedCountsDropsAndAGrowingQueueAsCongestion() {
        Aimd a = aimd(Direction.REVERSED);
        a.onControlTick(withDrops(window(TARGET / 2, 0), 1));
        assertEquals(2 * MS, a.grainNs());

        a.onControlTick(window(TARGET / 2, 500));                 // grew from 0 to 5% of capacity
        assertEquals(4 * MS, a.grainNs());
        a.onControlTick(window(TARGET / 2, 400));                 // long, but shrinking: calm
        assertEquals(3_900 * US, a.grainNs());
    }

    @Test
    void aQueueThatGrowsByJitterOnlyIsNotCongestion() {
        Aimd a = aimd(Direction.REVERSED);
        a.onControlTick(window(TARGET / 2, 50));                  // grew, but below 1% of capacity
        assertEquals(900 * US, a.grainNs());
    }

    @Test
    void aWindowWithNoCompletionsButWaitingWorkIsAStall() {
        Aimd a = aimd(Direction.REVERSED);
        a.onControlTick(new MetricsSnapshot(0, 50 * MS, 0, 0, 3, CAPACITY, 0, 0, 0, 0, 0, 0));
        assertEquals(2 * MS, a.grainNs());
        a.onControlTick(new MetricsSnapshot(0, 50 * MS, 0, 0, 0, CAPACITY, 0, 0, 0, 0, 0, 0));
        assertEquals(1_900 * US, a.grainNs(), "idle: nothing waits, so calm");
    }

    @Test
    void aWindowWithNoCompletionsAndOnlyPartsWaitingIsAStallToo() {
        Aimd a = aimd(Direction.REVERSED);
        a.onControlTick(new MetricsSnapshot(0, 50 * MS, 0, 0, 0, CAPACITY, 0, 4, 0, 0, 0, 0));
        assertEquals(2 * MS, a.grainNs());
    }

    @Test
    void originalTreatsAWindowWhereNoSearchEndedAsLowOverhead() {
        Aimd a = aimd(Direction.ORIGINAL);
        // A batch was taken (queue time) but no search ended yet (busy time and nodes still 0).
        a.onControlTick(new MetricsSnapshot(0, 50 * MS, 100, TARGET / 2, 0, CAPACITY, 0, 0, 0, 1 * MS, 0, 0));
        assertEquals(1_025 * US, a.grainNs());
    }

    @Test
    void originalHalvesGWhenCongestedAndGrowsFasterWhenOverheadIsHigh() {
        Aimd a = aimd(Direction.ORIGINAL);
        a.onControlTick(window(TARGET + 1, 0));
        assertEquals(500 * US, a.grainNs());

        a.onControlTick(window(TARGET / 2, 0));                   // calm, low overhead: a quarter step
        assertEquals(525 * US, a.grainNs());

        MetricsSnapshot queueHeavy = new MetricsSnapshot(0, 50 * MS, 100, TARGET / 2, 0, CAPACITY, 0, 0,
                100 * MS, 6 * MS, 1_000_000, 0);                   // queue time 6% of busy time
        a.onControlTick(queueHeavy);
        assertEquals(625 * US, a.grainNs());

        MetricsSnapshot wasteful = new MetricsSnapshot(0, 50 * MS, 100, TARGET / 2, 0, CAPACITY, 0, 0,
                100 * MS, 1 * MS, 1_000_000, 200_000);             // 20% of nodes wasted
        a.onControlTick(wasteful);
        assertEquals(725 * US, a.grainNs());
    }

    @Test
    void originalIgnoresAGrowingQueue() {
        Aimd a = aimd(Direction.ORIGINAL);
        a.onControlTick(window(TARGET / 2, 5_000));
        assertEquals(1_025 * US, a.grainNs());
    }

    @Test
    void gStaysWithinItsBounds() {
        Aimd rev = aimd(Direction.REVERSED);
        for (int i = 0; i < 20; i++) rev.onControlTick(window(TARGET + 1, 0));
        assertEquals(5 * MS, rev.grainNs());
        for (int i = 0; i < 100; i++) rev.onControlTick(window(0, 0));
        assertEquals(100 * US, rev.grainNs());

        Aimd orig = aimd(Direction.ORIGINAL);
        for (int i = 0; i < 20; i++) orig.onControlTick(window(TARGET + 1, 0));
        assertEquals(100 * US, orig.grainNs());
        for (int i = 0; i < 1_000; i++) orig.onControlTick(window(0, 0));
        assertEquals(5 * MS, orig.grainNs());
    }

    @Test
    void queueDirectionGrowsGUnderABacklogAndShrinksItOtherwiseWhateverTheLatency() {
        Aimd a = new Aimd(Direction.QUEUE, 1 * MS, TARGET, 100 * US, 5 * MS, 100 * US, 8);
        a.onControlTick(window(TARGET * 100, 8));                 // p99 far over target, but no backlog
        assertEquals(900 * US, a.grainNs());
        a.onControlTick(window(0, 9));                            // more queued than workers: backlog
        assertEquals(1_800 * US, a.grainNs());
        a.onControlTick(withDrops(window(0, 0), 1));              // a drop is a backlog too
        assertEquals(3_600 * US, a.grainNs());
        assertEquals("aimd-queue", a.name());
        assertThrows(IllegalArgumentException.class,
                () -> new Aimd(Direction.QUEUE, MS, TARGET, US, 5 * MS, US), "QUEUE needs the worker count");
    }

    @Test
    void batchesUseTheCurrentG() {
        Aimd a = aimd(Direction.REVERSED);
        CostEstimate cost = new CostEstimate();
        cost.add(100 * US);
        assertEquals(10, a.batchSize(cost));
        a.onControlTick(window(TARGET + 1, 0));
        assertEquals(20, a.batchSize(cost));
    }

    @Test
    void invalidParametersAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Aimd(Direction.REVERSED, MS, 0, US, 5 * MS, US));
        assertThrows(IllegalArgumentException.class, () -> new Aimd(Direction.REVERSED, MS, TARGET, 2 * MS, 5 * MS, US));
        assertThrows(IllegalArgumentException.class, () -> new Aimd(Direction.REVERSED, 6 * MS, TARGET, US, 5 * MS, US));
        assertThrows(IllegalArgumentException.class, () -> new Aimd(Direction.REVERSED, MS, TARGET, US, 5 * MS, 3));
    }
}
