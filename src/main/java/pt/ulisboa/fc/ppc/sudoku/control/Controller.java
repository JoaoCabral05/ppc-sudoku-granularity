package pt.ulisboa.fc.ppc.sudoku.control;

import org.HdrHistogram.Histogram;
import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.runtime.Engine;

import java.util.Map;
import java.util.function.IntSupplier;

/**
 * The feedback loop: at every tick it measures the last window, shows it to the policy, and returns what
 * was seen for the timeline. Not thread-safe: call {@link #tick} from one thread only, because it is the
 * single reader of the engine's interval latencies.
 */
public final class Controller {

    /** One tick: what the policy saw, the same window per class (for the timeline only), and G afterwards. */
    public record Tick(MetricsSnapshot snapshot, Map<DifficultyClass, Histogram> byClass, long gNs) {}

    private final Engine engine;
    private final Policy policy;
    private final IntSupplier dropped;
    private final int queueCapacity;
    private final long startNs;
    private long lastTickNs;
    private int lastDropped;
    private Engine.Work lastWork = new Engine.Work(0, 0, 0, 0);

    /** {@code dropped} counts every request dropped so far; {@code startNs} is on the {@link System#nanoTime()} clock. */
    public Controller(Engine engine, Policy policy, IntSupplier dropped, int queueCapacity, long startNs) {
        this.engine = engine;
        this.policy = policy;
        this.dropped = dropped;
        this.queueCapacity = queueCapacity;
        this.startNs = startNs;
        this.lastTickNs = startNs;
    }

    /** Closes the window that ends at {@code nowNs} and lets the policy react to it. */
    public Tick tick(long nowNs) {
        Map<DifficultyClass, Histogram> byClass = engine.latencies().interval();
        Histogram all = LatencyRecorder.all(byClass);
        int droppedNow = dropped.getAsInt();
        Engine.Work work = engine.work();
        long n = all.getTotalCount();
        MetricsSnapshot s = new MetricsSnapshot(nowNs - startNs, nowNs - lastTickNs, n,
                n == 0 ? 0 : all.getValueAtPercentile(99), engine.queue().size(), queueCapacity,
                droppedNow - lastDropped, engine.partsWaiting(), work.busyNs() - lastWork.busyNs(),
                work.queueNs() - lastWork.queueNs(), work.nodes() - lastWork.nodes(),
                work.wastedNodes() - lastWork.wastedNodes());
        lastTickNs = nowNs;
        lastDropped = droppedNow;
        lastWork = work;
        policy.onControlTick(s);
        return new Tick(s, byClass, policy.grainNs());
    }
}
