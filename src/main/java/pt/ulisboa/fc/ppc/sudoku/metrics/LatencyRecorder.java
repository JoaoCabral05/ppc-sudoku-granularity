package pt.ulisboa.fc.ppc.sudoku.metrics;

import org.HdrHistogram.Histogram;
import org.HdrHistogram.Recorder;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;

import java.util.EnumMap;
import java.util.Map;

/**
 * Request latencies per difficulty class, with one recorder per worker so recording adds no contention.
 * {@link #record} may be called concurrently, each worker only with its own index; every other method
 * must be called from a single reader thread.
 */
public final class LatencyRecorder {

    /** Latencies above this are recorded as this value; a run that reaches it is already overloaded. */
    public static final long HIGHEST_NS = 60_000_000_000L;
    private static final int DIGITS = 3;

    private final Recorder[][] recorders;   // [worker][class]
    private final Map<DifficultyClass, Histogram> totals = new EnumMap<>(DifficultyClass.class);

    public LatencyRecorder(int workers) {
        recorders = new Recorder[workers][DifficultyClass.values().length];
        for (Recorder[] perWorker : recorders) {
            for (int c = 0; c < perWorker.length; c++) {
                perWorker[c] = new Recorder(HIGHEST_NS, DIGITS);
            }
        }
        for (DifficultyClass c : DifficultyClass.values()) {
            totals.put(c, newHistogram());
        }
    }

    /** Records one completed request; wait-free. */
    public void record(int worker, DifficultyClass c, long latencyNs) {
        if (latencyNs < 0) {
            throw new IllegalArgumentException("Negative latency: " + latencyNs);
        }
        recorders[worker][c.ordinal()].recordValue(Math.min(latencyNs, HIGHEST_NS));
    }

    /** Latencies recorded since the previous call, merged over workers; they are also added to the totals. */
    public Map<DifficultyClass, Histogram> interval() {
        Map<DifficultyClass, Histogram> out = new EnumMap<>(DifficultyClass.class);
        for (DifficultyClass c : DifficultyClass.values()) {
            Histogram merged = newHistogram();
            for (Recorder[] perWorker : recorders) {
                merged.add(perWorker[c.ordinal()].getIntervalHistogram());
            }
            totals.get(c).add(merged);
            out.put(c, merged);
        }
        return out;
    }

    /** Drops everything recorded so far, e.g. at the end of the warm-up. */
    public void discard() {
        interval();
        totals.values().forEach(Histogram::reset);
    }

    /** All latencies since the last {@link #discard}, including those not yet taken by {@link #interval}. */
    public Map<DifficultyClass, Histogram> totals() {
        interval();
        Map<DifficultyClass, Histogram> copy = new EnumMap<>(DifficultyClass.class);
        totals.forEach((c, h) -> copy.put(c, h.copy()));
        return copy;
    }

    /** Merges the histograms of all classes. */
    public static Histogram all(Map<DifficultyClass, Histogram> byClass) {
        Histogram h = newHistogram();
        byClass.values().forEach(h::add);
        return h;
    }

    private static Histogram newHistogram() {
        return new Histogram(HIGHEST_NS, DIGITS);
    }
}
