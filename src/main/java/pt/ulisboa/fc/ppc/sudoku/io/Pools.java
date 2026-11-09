package pt.ulisboa.fc.ppc.sudoku.io;

import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Puzzle pools per difficulty class, built from the calibration output. Classes come from the
 * solver's measured guesses (EASY up to the median, HARD above the 90th percentile), never from
 * dataset ratings, so they describe what is hard for this solver.
 */
public final class Pools {

    /** A pooled puzzle with its measured guesses and source file, both kept for analysis only. */
    public record Entry(Puzzle puzzle, long guesses, String source) {}

    /** Inclusive upper bounds in guesses: EASY ≤ easyMax &lt; MEDIUM ≤ mediumMax &lt; HARD. */
    public record Thresholds(long easyMax, long mediumMax) {
        public DifficultyClass classify(long guesses) {
            if (guesses <= easyMax) return DifficultyClass.EASY;
            if (guesses <= mediumMax) return DifficultyClass.MEDIUM;
            return DifficultyClass.HARD;
        }
    }

    private static final String HEADER = "puzzle,guesses,source";

    private Pools() {}

    /** Thresholds at the 50th and 90th percentile (nearest rank) of the given guess counts. */
    public static Thresholds thresholds(long[] guesses) {
        long[] sorted = guesses.clone();
        Arrays.sort(sorted);
        return new Thresholds(nearestRank(sorted, 0.5), nearestRank(sorted, 0.9));
    }

    /** Reads {@code calibration.csv} (source,puzzle,nodes,guesses,time_ns) and splits it into pools. */
    public static Map<DifficultyClass, List<Entry>> fromCalibration(Path calibrationCsv, Thresholds t) {
        Map<DifficultyClass, List<Entry>> pools = emptyPools();
        for (String line : lines(calibrationCsv, "source,puzzle,nodes,guesses,time_ns")) {
            String[] f = line.split(",");
            Entry e = new Entry(Puzzle.parse(f[1]), Long.parseLong(f[3]), f[0]);
            pools.get(t.classify(e.guesses())).add(e);
        }
        return pools;
    }

    /** Guess counts of every row of {@code calibration.csv}. */
    public static long[] calibrationGuesses(Path calibrationCsv) {
        return lines(calibrationCsv, "source,puzzle,nodes,guesses,time_ns").stream()
                .mapToLong(l -> Long.parseLong(l.split(",")[3])).toArray();
    }

    /** Writes {@code easy.csv}, {@code medium.csv}, {@code hard.csv} and {@code thresholds.txt}. */
    public static void write(Path dir, Map<DifficultyClass, List<Entry>> pools, Thresholds t) {
        try {
            Files.createDirectories(dir);
            for (DifficultyClass c : DifficultyClass.values()) {
                List<String> out = new ArrayList<>();
                out.add(HEADER);
                for (Entry e : pools.get(c)) {
                    out.add(e.puzzle().toLine() + "," + e.guesses() + "," + e.source());
                }
                Files.write(file(dir, c), out);
            }
            Files.write(dir.resolve("thresholds.txt"), List.of(
                    "rule=EASY: guesses <= p50; MEDIUM: <= p90; HARD: > p90 (nearest rank, calibration sample)",
                    "easyMax=" + t.easyMax(),
                    "mediumMax=" + t.mediumMax(),
                    "easy=" + pools.get(DifficultyClass.EASY).size(),
                    "medium=" + pools.get(DifficultyClass.MEDIUM).size(),
                    "hard=" + pools.get(DifficultyClass.HARD).size()));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write pools to " + dir, e);
        }
    }

    /** Reads the pools written by {@link #write}. */
    public static Map<DifficultyClass, List<Entry>> read(Path dir) {
        Map<DifficultyClass, List<Entry>> pools = emptyPools();
        for (DifficultyClass c : DifficultyClass.values()) {
            for (String line : lines(file(dir, c), HEADER)) {
                String[] f = line.split(",");
                pools.get(c).add(new Entry(Puzzle.parse(f[0]), Long.parseLong(f[1]), f[2]));
            }
        }
        return pools;
    }

    /** Usage: {@code Pools [calibrationCsv] [outDir]}. Defaults: {@code data/pools/calibration.csv data/pools}. */
    public static void main(String[] args) {
        Path csv = Path.of(args.length > 0 ? args[0] : "data/pools/calibration.csv");
        Path out = Path.of(args.length > 1 ? args[1] : "data/pools");
        Thresholds t = thresholds(calibrationGuesses(csv));
        Map<DifficultyClass, List<Entry>> pools = fromCalibration(csv, t);
        write(out, pools, t);
        System.out.printf("EASY <= %d guesses: %d | MEDIUM <= %d: %d | HARD: %d -> %s%n",
                t.easyMax(), pools.get(DifficultyClass.EASY).size(), t.mediumMax(),
                pools.get(DifficultyClass.MEDIUM).size(), pools.get(DifficultyClass.HARD).size(), out);
    }

    private static long nearestRank(long[] sorted, double p) {
        int rank = (int) Math.ceil(p * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }

    private static Path file(Path dir, DifficultyClass c) {
        return dir.resolve(c.name().toLowerCase(Locale.ROOT) + ".csv");
    }

    private static Map<DifficultyClass, List<Entry>> emptyPools() {
        Map<DifficultyClass, List<Entry>> pools = new EnumMap<>(DifficultyClass.class);
        for (DifficultyClass c : DifficultyClass.values()) pools.put(c, new ArrayList<>());
        return pools;
    }

    /** All lines after the expected header. */
    private static List<String> lines(Path file, String header) {
        try {
            List<String> all = Files.readAllLines(file);
            if (all.isEmpty() || !all.get(0).equals(header)) {
                throw new IllegalArgumentException("Unexpected header in " + file + ": expected " + header);
            }
            return all.subList(1, all.size()).stream().filter(l -> !l.isBlank()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }
}
