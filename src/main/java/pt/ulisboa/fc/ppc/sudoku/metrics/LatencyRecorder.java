package pt.ulisboa.fc.ppc.sudoku.metrics;

import org.HdrHistogram.Histogram;
import org.HdrHistogram.Recorder;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;

import java.util.EnumMap;
import java.util.Map;

/**
 * Request latencies per difficulty class, with one recorder per worker so recording adds no contention.
 * Every sample reaches the interval histograms (timeline, controller); only samples of requests sent in
 * the measured phase reach the totals. {@link #record} may be called concurrently, each worker only with
 * its own index; {@link #interval} from a single reader thread; {@link #totals} only after the workers stopped.
 * The histograms {@link #interval} returns are reused by its next call: read them before calling it again.
 */
public final class LatencyRecorder {

    /** Latencies above this are recorded as this value; a run that reaches it is already overloaded. */
    public static final long HIGHEST_NS = 60_000_000_000L;
    /** Significant decimal digits kept by every latency histogram. */
    public static final int DIGITS = 3;

    private final Recorder[][] recorders;   // [worker][class]
    private final Histogram[][] measured;   // [worker][class], each written only by its worker
    // Reused by interval(): a fresh set every tick (~220 KB each) would add GC pauses to the latencies measured.
    private final Histogram[][] lastInterval;  // [worker][class], the reader's own
    private final Histogram[] merged;          // [class]
    private volatile long measureFromNs = Long.MIN_VALUE;

    public LatencyRecorder(int workers) {
        int classes = DifficultyClass.values().length;
        recorders = new Recorder[workers][classes];
        measured = new Histogram[workers][classes];
        lastInterval = new Histogram[workers][classes];
        merged = new Histogram[classes];
        for (int c = 0; c < classes; c++) {
            merged[c] = newHistogram();
        }
        for (int w = 0; w < workers; w++) {
            for (int c = 0; c < classes; c++) {
                recorders[w][c] = new Recorder(HIGHEST_NS, DIGITS);
                measured[w][c] = newHistogram();
            }
        }
    }

    /** Starts the measured phase at this intended send time; before any call, every request is measured. */
    public void measureFrom(long sendNs) {
        measureFromNs = sendNs;
    }

    /** Whether a request intended to be sent at {@code sendNs} belongs to the measured phase. */
    public boolean isMeasured(long sendNs) {
        return sendNs >= measureFromNs;
    }

    /** Records one completed request; {@code inMeasuredPhase} also adds it to the totals. Wait-free. */
    public void record(int worker, DifficultyClass c, long latencyNs, boolean inMeasuredPhase) {
        if (latencyNs < 0) {
            throw new IllegalArgumentException("Negative latency: " + latencyNs);
        }
        long v = Math.min(latencyNs, HIGHEST_NS);
        recorders[worker][c.ordinal()].recordValue(v);
        if (inMeasuredPhase) {
            measured[worker][c.ordinal()].recordValue(v);
        }
    }

    /** Latencies recorded since the previous call, of every phase, merged over workers. */
    public Map<DifficultyClass, Histogram> interval() {
        Map<DifficultyClass, Histogram> out = new EnumMap<>(DifficultyClass.class);
        for (DifficultyClass c : DifficultyClass.values()) {
            Histogram m = merged[c.ordinal()];
            m.reset();
            for (int w = 0; w < recorders.length; w++) {
                // Hands back the histogram of the previous call to be filled again instead of allocating one.
                lastInterval[w][c.ordinal()] = recorders[w][c.ordinal()].getIntervalHistogram(lastInterval[w][c.ordinal()]);
                m.add(lastInterval[w][c.ordinal()]);
            }
            out.put(c, m);
        }
        return out;
    }

    /** All latencies of measured-phase requests, merged over workers. Call only after the workers stopped. */
    public Map<DifficultyClass, Histogram> totals() {
        Map<DifficultyClass, Histogram> out = new EnumMap<>(DifficultyClass.class);
        for (DifficultyClass c : DifficultyClass.values()) {
            Histogram merged = newHistogram();
            for (Histogram[] perWorker : measured) {
                merged.add(perWorker[c.ordinal()]);
            }
            out.put(c, merged);
        }
        return out;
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
