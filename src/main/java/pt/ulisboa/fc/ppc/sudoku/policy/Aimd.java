package pt.ulisboa.fc.ppc.sudoku.policy;

import pt.ulisboa.fc.ppc.sudoku.control.MetricsSnapshot;
import pt.ulisboa.fc.ppc.sudoku.model.PuzzleTask;

/**
 * The adaptive manager: one time grain G, used like {@link FixedG}, that the controller moves by AIMD after
 * every window. Workers read G concurrently; only the controller thread writes it, so a volatile field is
 * enough (one writer, no invariant that spans fields).
 */
public final class Aimd implements Policy {

    /** Which way G moves when the system is congested. */
    public enum Direction {
        /** Congested: double G (fewer splits and queue operations). Calm: shrink G by the step. */
        REVERSED,
        /** Congested: halve G (split hard puzzles sooner). Calm: grow G by the step if overhead is high, else by a quarter step. */
        ORIGINAL,
        /**
         * Like REVERSED, but congestion is a backlog (more requests queued than workers, or a drop), not p99 over
         * the target: under a backlog every worker is busy, so a split part only waits and adds overhead.
         */
        QUEUE
    }

    /** Original direction: queue time above this share of busy time counts as high overhead. */
    static final double QUEUE_OVERHEAD = 0.05;
    /** Original direction: wasted nodes above this share of all nodes count as high overhead. */
    static final double WASTED_SHARE = 0.10;
    /** A queue shorter than this share of its capacity never counts as growing, so arrival jitter is ignored. */
    static final double GROWTH_FLOOR = 0.01;

    private final Direction direction;
    private final long targetNs;
    private final long gMinNs;
    private final long gMaxNs;
    private final long stepNs;
    private volatile long gNs;
    private final int workers;     // QUEUE only: a longer queue than this is a backlog
    private int lastQueueLength;   // controller thread only

    /**
     * @param targetNs window p99 above which the system counts as congested
     * @param stepNs   additive step of G; at least 4 ns, so the quarter step is never 0
     */
    public Aimd(Direction direction, long initialGNs, long targetNs, long gMinNs, long gMaxNs, long stepNs) {
        this(direction, initialGNs, targetNs, gMinNs, gMaxNs, stepNs, 0);
    }

    /** @param workers number of workers; needed (positive) only by {@link Direction#QUEUE}, which ignores the target */
    public Aimd(Direction direction, long initialGNs, long targetNs, long gMinNs, long gMaxNs, long stepNs, int workers) {
        if (gMinNs <= 0 || gMinNs > initialGNs || initialGNs > gMaxNs || targetNs <= 0 || stepNs < 4
                || (direction == Direction.QUEUE && workers <= 0)) {
            throw new IllegalArgumentException("Invalid AIMD parameters: g=" + initialGNs + " target=" + targetNs
                    + " gMin=" + gMinNs + " gMax=" + gMaxNs + " step=" + stepNs);
        }
        this.direction = direction;
        this.gNs = initialGNs;
        this.targetNs = targetNs;
        this.gMinNs = gMinNs;
        this.gMaxNs = gMaxNs;
        this.stepNs = stepNs;
        this.workers = workers;
    }

    @Override
    public int batchSize(CostEstimate workerCost) {
        return Policy.batchFor(gNs, workerCost);
    }

    @Override
    public long splitBudgetNs(PuzzleTask task) {
        return gNs;
    }

    @Override
    public long grainNs() {
        return gNs;
    }

    @Override
    public void onControlTick(MetricsSnapshot w) {
        // A window where nothing completed but work waits is a stall, not a calm window.
        boolean slow = w.completed() > 0 ? w.p99Ns() > targetNs : w.queueLength() > 0 || w.partsWaiting() > 0;
        boolean congested = slow || w.dropped() > 0;
        boolean growing = w.queueLength() > lastQueueLength && w.queueLength() > GROWTH_FLOOR * w.queueCapacity();
        long g = gNs;
        gNs = switch (direction) {
            case REVERSED -> congested || growing ? Math.min(gMaxNs, 2 * g) : Math.max(gMinNs, g - stepNs);
            case ORIGINAL -> congested ? Math.max(gMinNs, g / 2)
                    : Math.min(gMaxNs, g + (highOverhead(w) ? stepNs : stepNs / 4));
            case QUEUE -> w.queueLength() > workers || w.dropped() > 0
                    ? Math.min(gMaxNs, 2 * g) : Math.max(gMinNs, g - stepNs);
        };
        lastQueueLength = w.queueLength();
    }

    private static boolean highOverhead(MetricsSnapshot w) {
        // Busy time and nodes arrive when a search ends: a window where none ended says nothing about overhead.
        if (w.busyNs() == 0 || w.nodes() == 0) {
            return false;
        }
        return w.queueNs() > QUEUE_OVERHEAD * w.busyNs() || w.wastedNodes() > WASTED_SHARE * w.nodes();
    }

    @Override
    public String name() {
        return "aimd-" + direction.name().toLowerCase();
    }
}
