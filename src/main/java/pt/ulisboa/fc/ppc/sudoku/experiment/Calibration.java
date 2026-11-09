package pt.ulisboa.fc.ppc.sudoku.experiment;

import pt.ulisboa.fc.ppc.sudoku.io.PuzzleReader;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.solver.SolveResult;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Measures the solving cost of a sample of puzzles, one puzzle at a time on a single thread, to show
 * how much cost varies between puzzles of the same size and to define difficulty classes later.
 *
 * <p>Single-threaded on purpose: a puzzle's cost must not include contention with other work.
 * Output: one CSV row per puzzle (nodes, guesses, median time) and a metadata file for reproducibility.
 */
public final class Calibration {

    /** A dataset file with a short name. */
    public record Source(String name, Path file) {}

    /** A sampled puzzle and the source it came from. */
    public record Sample(String source, Puzzle puzzle) {}

    /** The measured cost of one puzzle. */
    public record Row(String source, Puzzle puzzle, long nodes, long guesses, long medianNs) {}

    private Calibration() {}

    /**
     * Takes up to {@code perSource} puzzles from each source and returns them all in one list,
     * shuffled so that sources are interleaved. Same seed, same list.
     */
    public static List<Sample> sample(List<Source> sources, int perSource, long seed) {
        List<Sample> all = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            Source s = sources.get(i);
            for (Puzzle p : PuzzleReader.sampleLines(s.file(), perSource, seed + i)) {
                all.add(new Sample(s.name(), p));
            }
        }
        // Interleaving sources keeps slow drifts (heat, clock changes) from looking like source effects.
        Collections.shuffle(all, new SplittableRandom(seed));
        return all;
    }

    /** Solves puzzles and discards the results, so the JIT compiles the solver before measuring. */
    public static void warmUp(List<Sample> samples, int count) {
        for (int i = 0; i < count; i++) {
            Solver.solve(samples.get(i % samples.size()).puzzle());
        }
    }

    /**
     * Solves every puzzle {@code repeats} times and keeps the median time.
     *
     * @throws IllegalStateException if two runs of the same puzzle do different work
     */
    public static List<Row> measure(List<Sample> samples, int repeats) {
        List<Row> rows = new ArrayList<>(samples.size());
        long[] times = new long[repeats];
        for (Sample s : samples) {
            SolveResult first = null;
            for (int r = 0; r < repeats; r++) {
                long start = System.nanoTime();
                SolveResult result = Solver.solve(s.puzzle());
                times[r] = System.nanoTime() - start;
                if (!result.solved()) {
                    throw new IllegalStateException("Unsolved puzzle in " + s.source() + ": " + s.puzzle());
                }
                if (first == null) {
                    first = result;
                } else if (result.nodes() != first.nodes() || result.guesses() != first.guesses()) {
                    throw new IllegalStateException("Non-deterministic search: " + s.puzzle());
                }
            }
            Arrays.sort(times);
            rows.add(new Row(s.source(), s.puzzle(), first.nodes(), first.guesses(), times[repeats / 2]));
        }
        return rows;
    }

    /** Nearest-rank percentile of an ascending array, for p in (0, 1]. */
    public static long percentile(long[] sorted, double p) {
        int rank = (int) Math.ceil(p * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }

    public static void writeCsv(Path out, List<Row> rows) {
        List<String> lines = new ArrayList<>(rows.size() + 1);
        lines.add("source,puzzle,nodes,guesses,time_ns");
        for (Row r : rows) {
            lines.add(r.source() + "," + r.puzzle().toLine() + "," + r.nodes() + "," + r.guesses() + "," + r.medianNs());
        }
        try {
            Files.createDirectories(out.toAbsolutePath().getParent());
            Files.write(out, lines);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + out, e);
        }
    }

    /** One summary line per source plus "ALL": guesses and time percentiles. */
    public static List<String> summary(List<Row> rows) {
        Map<String, List<Row>> bySource = new LinkedHashMap<>();
        rows.stream().sorted((a, b) -> a.source().compareTo(b.source()))
                .forEach(r -> bySource.computeIfAbsent(r.source(), k -> new ArrayList<>()).add(r));
        bySource.put("ALL", rows);
        List<String> out = new ArrayList<>();
        out.add(String.format("%-32s %6s | %8s %8s %8s %9s | %9s %9s %9s",
                "source", "n", "g p50", "g p90", "g p99", "g max", "t p50 us", "t p99 us", "t max us"));
        for (Map.Entry<String, List<Row>> e : bySource.entrySet()) {
            long[] g = e.getValue().stream().mapToLong(Row::guesses).sorted().toArray();
            long[] t = e.getValue().stream().mapToLong(Row::medianNs).sorted().toArray();
            out.add(String.format("%-32s %6d | %8d %8d %8d %9d | %9.1f %9.1f %9.1f", e.getKey(), g.length,
                    percentile(g, 0.5), percentile(g, 0.9), percentile(g, 0.99), g[g.length - 1],
                    percentile(t, 0.5) / 1e3, percentile(t, 0.99) / 1e3, t[t.length - 1] / 1e3));
        }
        return out;
    }

    /**
     * Usage: {@code Calibration [dataDir] [outDir] [perSource] [seed] [warmUp] [repeats]}.
     * Defaults: {@code data/raw data/pools 3000 1 3000 3}.
     */
    public static void main(String[] args) throws IOException {
        Path data = Path.of(arg(args, 0, "data/raw"));
        Path outDir = Path.of(arg(args, 1, "data/pools"));
        int perSource = Integer.parseInt(arg(args, 2, "3000"));
        long seed = Long.parseLong(arg(args, 3, "1"));
        int warmUp = Integer.parseInt(arg(args, 4, "3000"));
        int repeats = Integer.parseInt(arg(args, 5, "3"));

        // puzzles7 (several solutions) and puzzles8 (mostly unsolvable) are excluded on purpose.
        List<Source> sources = List.of(
                new Source("puzzles0_kaggle", data.resolve("tdoku/data/puzzles0_kaggle")),
                new Source("puzzles1_unbiased", data.resolve("tdoku/data/puzzles1_unbiased")),
                new Source("puzzles2_17_clue", data.resolve("tdoku/data/puzzles2_17_clue")),
                new Source("puzzles3_magictour_top1465", data.resolve("tdoku/data/puzzles3_magictour_top1465")),
                new Source("puzzles4_forum_hardest_1905", data.resolve("tdoku/data/puzzles4_forum_hardest_1905")),
                new Source("puzzles5_forum_hardest_1905_11+", data.resolve("tdoku/data/puzzles5_forum_hardest_1905_11+")),
                new Source("puzzles6_forum_hardest_1106", data.resolve("tdoku/data/puzzles6_forum_hardest_1106")));

        List<Sample> samples = sample(sources, perSource, seed);
        warmUp(samples, warmUp);
        long start = System.nanoTime();
        List<Row> rows = measure(samples, repeats);
        double seconds = (System.nanoTime() - start) / 1e9;

        writeCsv(outDir.resolve("calibration.csv"), rows);
        Files.write(outDir.resolve("calibration-meta.txt"), List.of(
                "date=" + Instant.now(),
                "java=" + System.getProperty("java.vm.vendor") + " " + System.getProperty("java.runtime.version"),
                "os=" + System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"),
                "availableProcessors=" + Runtime.getRuntime().availableProcessors(),
                "args=data:" + data + " perSource:" + perSource + " seed:" + seed + " warmUp:" + warmUp + " repeats:" + repeats,
                "puzzles=" + rows.size(),
                String.format("measureSeconds=%.1f", seconds)));
        summary(rows).forEach(System.out::println);
        System.out.printf("%d puzzles measured in %.1f s -> %s%n", rows.size(), seconds, outDir.resolve("calibration.csv"));
    }

    private static String arg(String[] args, int i, String fallback) {
        return args.length > i ? args[i] : fallback;
    }
}
