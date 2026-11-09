package pt.ulisboa.fc.ppc.sudoku.policy;

/**
 * Running estimate of how long one puzzle takes, as an exponentially weighted moving average of
 * measured solve times. One instance per worker; not thread-safe (thread confinement).
 */
public final class CostEstimate {

    /** Weight of a new sample: about the last 10 to 20 samples dominate the average. */
    public static final double ALPHA = 0.1;

    private double averageNs = Double.NaN;

    /** Adds one measured solve time. */
    public void add(long sampleNs) {
        averageNs = Double.isNaN(averageNs) ? sampleNs : ALPHA * sampleNs + (1 - ALPHA) * averageNs;
    }

    /** Returns whether at least one sample has been added. */
    public boolean known() {
        return !Double.isNaN(averageNs);
    }

    /** The current average in ns; undefined before the first sample. */
    public double averageNs() {
        return averageNs;
    }
}
