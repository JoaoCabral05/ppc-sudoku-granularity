package pt.ulisboa.fc.ppc.sudoku.policy;

import pt.ulisboa.fc.ppc.sudoku.control.MetricsSnapshot;
import pt.ulisboa.fc.ppc.sudoku.model.PuzzleTask;

/**
 * Decides granularity: how many requests a worker takes at once and when a running puzzle may be split.
 * Sees only measured data, never a puzzle's difficulty. Called by many workers at once: implementations
 * must be thread-safe. {@link #onControlTick} comes from the single controller thread.
 */
public interface Policy {

    /** Largest batch a worker may take. */
    int MAX_BATCH = 128;

    /** How many new requests a worker should take, at least 1. */
    int batchSize(CostEstimate workerCost);

    /** How long a part may run before it is split; {@link Long#MAX_VALUE} means never. */
    long splitBudgetNs(PuzzleTask task);

    /** The current time grain G, for the timeline. */
    long grainNs();

    /** Reacts to the window that just ended; fixed policies ignore it. */
    default void onControlTick(MetricsSnapshot window) {}

    String name();

    /** Batch size for a time grain {@code g}: as many puzzles as fit in g at the current average cost. */
    static int batchFor(long gNs, CostEstimate cost) {
        if (!cost.known()) {
            return 1;
        }
        long n = Math.round(gNs / Math.max(1.0, cost.averageNs()));
        return (int) Math.max(1, Math.min(MAX_BATCH, n));
    }
}
