package pt.ulisboa.fc.ppc.sudoku.policy;

import pt.ulisboa.fc.ppc.sudoku.model.PuzzleTask;

/** Batches with a fixed grain G but never splits a puzzle: isolates what splitting is worth. */
public final class NeverSplit implements Policy {

    private final long gNs;

    public NeverSplit(long gNs) {
        if (gNs <= 0) {
            throw new IllegalArgumentException("G must be positive: " + gNs);
        }
        this.gNs = gNs;
    }

    @Override
    public int batchSize(CostEstimate workerCost) {
        return Policy.batchFor(gNs, workerCost);
    }

    @Override
    public long splitBudgetNs(PuzzleTask task) {
        return Long.MAX_VALUE;
    }

    @Override
    public long grainNs() {
        return gNs;
    }

    @Override
    public String name() {
        return "neverSplit-" + gNs + "ns";
    }
}
