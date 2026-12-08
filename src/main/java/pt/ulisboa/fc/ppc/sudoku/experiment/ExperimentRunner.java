package pt.ulisboa.fc.ppc.sudoku.experiment;

import org.HdrHistogram.Histogram;
import pt.ulisboa.fc.ppc.sudoku.control.Controller;
import pt.ulisboa.fc.ppc.sudoku.control.MetricsSnapshot;
import pt.ulisboa.fc.ppc.sudoku.io.Pools;
import pt.ulisboa.fc.ppc.sudoku.io.Pools.Entry;
import pt.ulisboa.fc.ppc.sudoku.load.LoadGenerator;
import pt.ulisboa.fc.ppc.sudoku.load.Schedule;
import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.runtime.Engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Runs one experiment: warm-up, measured phase and drain, then writes one summary row, a timeline with
 * one row per controller tick, and the configuration. The calling thread is the controller thread. Run one JVM per configuration so the JIT and
 * heap state of one run cannot affect the next.
 */
public final class ExperimentRunner {

    static final String RUNS_HEADER = "run_id,policy,order,g_ns,workers,rate,mix,seed,measure_s,sent,dropped,completed,errors,"
            + "overloaded,throughput_per_s,easy_n,easy_p50_us,easy_p99_us,medium_n,medium_p50_us,medium_p99_us,"
            + "hard_n,hard_p50_us,hard_p99_us,all_p50_us,all_p99_us,all_max_us,batches,mean_batch,busy_ms,queue_ms,"
            + "send_late_p99_us,splits,parts_run,wasted_nodes,capped,interval_ms,direction,target_ns,g_min_ns,"
            + "g_max_ns,step_ns";
    static final String TIMELINE_HEADER = "t_s,g_ns,queue_len,parts_waiting,dropped,all_n,all_p99_us,"
            + "easy_n,easy_p99_us,medium_n,medium_p99_us,hard_n,hard_p99_us";

    /** Summary of a finished run, as written to {@code runs.csv}. */
    public record Result(String row, boolean overloaded, long sent, long dropped, long completed) {}

    private ExperimentRunner() {}

    public static Result run(RunConfig c, Map<DifficultyClass, List<Entry>> pools, Path resultsDir)
            throws IOException, InterruptedException {
        Path runs = resultsDir.resolve("runs.csv");
        // Checked before the run, so a stale results file costs nothing instead of a finished run.
        if (Files.exists(runs) && Files.size(runs) > 0 && !Files.readAllLines(runs).get(0).equals(RUNS_HEADER)) {
            throw new IllegalStateException(runs + " has an older header; move the old results away first");
        }
        Policy policy = c.newPolicy();
        Engine engine = new Engine(c.workers(), c.queueCapacity(), policy, c.partOrder());
        List<Schedule.Item> items = Schedule.build(c.ratePattern(), c.mixPattern(), pools,
                c.warmUpSeconds() + c.measureSeconds(), c.seed());
        engine.start();
        long start = System.nanoTime() + 50_000_000;   // leave the threads time to start
        // The measured phase is defined by intended send time: a request sent in the warm-up stays out of
        // the totals even if it completes later, and one sent at the end still counts if it completes in the drain.
        engine.latencies().measureFrom(start + (long) (c.warmUpSeconds() * 1e9));
        LoadGenerator gen = new LoadGenerator(items, engine.queue(), start);
        Thread genThread = Thread.ofPlatform().name("load-generator").start(gen);

        Controller controller = new Controller(engine, policy, gen::dropped, c.queueCapacity(), start);
        long intervalNs = c.intervalMs() * 1_000_000L;
        int queueAtEnd = 0;
        List<String> timeline = new ArrayList<>();
        timeline.add(TIMELINE_HEADER);
        boolean drained;
        try {
            for (long tick = start + intervalNs; genThread.isAlive(); tick += intervalNs) {
                sleepUntil(tick);
                Controller.Tick t = controller.tick(tick);
                timeline.add(timelineRow(t));
                queueAtEnd = t.snapshot().queueLength();
            }
            genThread.join();
            drained = engine.awaitCompleted(gen.sent(), 60_000_000_000L);
        } finally {
            // Also after a policy or worker failure, or the remaining threads keep the JVM alive.
            gen.stop();
            genThread.join();
            engine.shutdown();
        }

        Map<DifficultyClass, Histogram> totals = engine.latencies().totals();
        boolean overloaded = gen.dropped() > 0 || !drained || queueAtEnd > c.queueCapacity() / 2;
        long warmUpNs = (long) (c.warmUpSeconds() * 1e9);
        int warmUpItems = (int) items.stream().filter(i -> i.offsetNs() < warmUpNs).count();
        String row = summaryRow(c, gen, warmUpItems, engine, totals, overloaded);

        Files.createDirectories(resultsDir.resolve("timeline"));
        Files.createDirectories(resultsDir.resolve("config"));
        if (!Files.exists(runs) || Files.size(runs) == 0) {
            Files.write(runs, List.of(RUNS_HEADER));
        }
        Files.write(resultsDir.resolve("timeline/" + c.id() + ".csv"), timeline);
        Files.write(runs, List.of(row), StandardOpenOption.APPEND);
        // Last: sweep.ps1 treats the config file (or the run id in runs.csv) as "this run is done".
        Files.write(resultsDir.resolve("config/" + c.id() + ".txt"), c.describe());
        return new Result(row, overloaded, gen.sent(), gen.dropped(), engine.completed());
    }

    /** Usage: {@code ExperimentRunner [key=value ...]}; pools from {@code data/pools}, output in {@code results}. */
    public static void main(String[] args) throws Exception {
        RunConfig c = RunConfig.parse(args);
        Result r = run(c, Pools.read(Path.of("data/pools")), Path.of("results"));
        if (r.overloaded()) {
            System.out.println("WARNING: overloaded run (drops, queue not drained, or queue over half full)");
        }
        // The row comes last: sweep.ps1 logs only the last line.
        System.out.println(RUNS_HEADER);
        System.out.println(r.row());
    }

    /** {@code warmUpItems}: how many scheduled requests fall in the warm-up, left out of the send lateness. */
    private static String summaryRow(RunConfig c, LoadGenerator gen, int warmUpItems, Engine e,
                                     Map<DifficultyClass, Histogram> t, boolean overloaded) {
        Histogram all = LatencyRecorder.all(t);
        long[] attempted = gen.latenessNs();
        long[] late = Arrays.copyOfRange(attempted, Math.min(warmUpItems, attempted.length), attempted.length);
        Arrays.sort(late);
        long batches = e.batches();
        return String.join(",", c.id(), c.policy(), c.order(), Long.toString(c.gNs()), Integer.toString(c.workers()),
                fmt(c.rate()), c.mix(), Long.toString(c.seed()), fmt(c.measureSeconds()),
                Long.toString(gen.sent()), Long.toString(gen.dropped()), Long.toString(e.completed()),
                Long.toString(e.errors()), Boolean.toString(overloaded), fmt(all.getTotalCount() / c.measureSeconds()),
                classCells(t.get(DifficultyClass.EASY)), classCells(t.get(DifficultyClass.MEDIUM)),
                classCells(t.get(DifficultyClass.HARD)), us(all.getValueAtPercentile(50)),
                us(all.getValueAtPercentile(99)), us(all.getMaxValue()), Long.toString(batches),
                fmt(batches == 0 ? 0 : (double) all.getTotalCount() / batches), fmt(e.busyNs() / 1e6),
                fmt(e.queueNs() / 1e6), late.length == 0 ? "0" : us(late[(int) (late.length * 0.99)]),
                Long.toString(e.splits()), Long.toString(e.partsRun()), Long.toString(e.wastedNodes()),
                Long.toString(e.capped()), Integer.toString(c.intervalMs()), aimdCells(c));
    }

    /** The AIMD settings, or empty cells for a fixed policy, which does not use them. */
    private static String aimdCells(RunConfig c) {
        if (!c.policy().equals("aimd")) {
            return ",,,,";
        }
        RunConfig.AimdParams a = c.aimd();
        return String.join(",", a.direction(), Long.toString(a.targetNs()), Long.toString(a.gMinNs()),
                Long.toString(a.gMaxNs()), Long.toString(a.stepNs()));
    }

    private static String timelineRow(Controller.Tick t) {
        MetricsSnapshot s = t.snapshot();
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%.3f", s.tNs() / 1e9)).append(',').append(t.gNs()).append(',')
                .append(s.queueLength()).append(',').append(s.partsWaiting()).append(',').append(s.dropped())
                .append(',').append(s.completed()).append(',').append(s.completed() == 0 ? "" : us(s.p99Ns()));
        for (DifficultyClass c : DifficultyClass.values()) {
            Histogram h = t.byClass().get(c);
            sb.append(',').append(h.getTotalCount()).append(',')
                    .append(h.getTotalCount() == 0 ? "" : us(h.getValueAtPercentile(99)));
        }
        return sb.toString();
    }

    private static String classCells(Histogram h) {
        if (h.getTotalCount() == 0) {
            return "0,,";
        }
        return h.getTotalCount() + "," + us(h.getValueAtPercentile(50)) + "," + us(h.getValueAtPercentile(99));
    }

    private static String us(long ns) {
        return fmt(ns / 1e3);
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static void sleepUntil(long deadline) throws InterruptedException {
        long left;
        while ((left = deadline - System.nanoTime()) > 0) {
            Thread.sleep(Math.max(1, left / 1_000_000));
        }
    }
}
