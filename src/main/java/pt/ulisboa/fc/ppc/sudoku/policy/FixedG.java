package pt.ulisboa.fc.ppc.sudoku.policy;

import pt.ulisboa.fc.ppc.sudoku.model.PuzzleTask;

/** Fixed time grain G for both batching and splitting: the baseline swept to find the best single G. */
public final class FixedG implements Policy {

    private final long gNs;

    public FixedG(long gNs) {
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
        return gNs;
    }

    @Override
    public long grainNs() {
        return gNs;
    }

    @Override
    public String name() {
        return "fixedG-" + gNs + "ns";
    }
}
