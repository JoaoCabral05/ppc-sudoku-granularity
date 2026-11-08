package pt.ulisboa.fc.ppc.sudoku.io;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Consumer;

/**
 * Reads the puzzle datasets described in data/README.md.
 *
 * <ul>
 *   <li><b>Line files</b> (tdoku, Norvig): one 81-character puzzle per line; lines starting with
 *       '#' and blank lines are skipped.</li>
 *   <li><b>CSV</b> (sudoku-extreme): header {@code source,question,answer,rating}.</li>
 * </ul>
 *
 * Some files are large (2.1 M lines), so reading is streaming: {@link #forEachLine} never holds
 * the whole file in memory, and {@link #sampleLines} uses reservoir sampling.
 */
public final class PuzzleReader {

    private PuzzleReader() {}

    /** One row of the sudoku-extreme CSV. The rating is tdoku's backtrack count: analysis only. */
    public record CsvPuzzle(String source, Puzzle question, Puzzle answer, int rating) {}

    /** Calls {@code action} for every puzzle in a line file, in file order. */
    public static void forEachLine(Path file, Consumer<Puzzle> action) {
        try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.US_ASCII)) {
            String line;
            while ((line = in.readLine()) != null) {
                if (isPuzzleLine(line)) {
                    action.accept(Puzzle.parse(line));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    /** All puzzles of a line file. Use only for small files. */
    public static List<Puzzle> readLines(Path file) {
        List<Puzzle> out = new ArrayList<>();
        forEachLine(file, out::add);
        return out;
    }

    /**
     * A uniform random sample of {@code k} puzzles from a line file (all of them if the file has
     * fewer), using reservoir sampling (Algorithm R), so it works on huge files in one pass.
     *
     * <p>The result is uniform in both membership and order: the file's own order (some datasets
     * are sorted or grouped) never leaks into it. Same seed + same file = same list.
     *
     * <p>Uses {@link SplittableRandom}: {@code java.util.Random} gives correlated first values for
     * consecutive seeds, which would correlate the samples of repeated runs (seed = 1, 2, 3...).
     */
    public static List<Puzzle> sampleLines(Path file, int k, long seed) {
        SplittableRandom rnd = new SplittableRandom(seed);
        List<Puzzle> reservoir = new ArrayList<>(k);
        long[] seen = {0};
        forEachLine(file, p -> {
            long i = seen[0]++;
            if (i < k) {
                reservoir.add(p);
            } else {
                long j = rnd.nextLong(i + 1);
                if (j < k) reservoir.set((int) j, p);
            }
        });
        // Unreplaced slots keep file order, which matters when k is a large fraction of the file.
        Collections.shuffle(reservoir, rnd);
        return reservoir;
    }

    /** Reads up to {@code limit} rows of the sudoku-extreme CSV (limit &lt;= 0 means all). */
    public static List<CsvPuzzle> readCsv(Path file, int limit) {
        List<CsvPuzzle> out = new ArrayList<>();
        try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.US_ASCII)) {
            String header = in.readLine();
            if (header == null || !header.strip().equals("source,question,answer,rating")) {
                throw new IllegalArgumentException("Unexpected CSV header in " + file + ": " + header);
            }
            String line;
            while ((line = in.readLine()) != null && (limit <= 0 || out.size() < limit)) {
                if (line.isBlank()) continue;
                String[] f = line.split(",", -1);
                if (f.length != 4) {
                    throw new IllegalArgumentException("Bad CSV row: " + line);
                }
                out.add(new CsvPuzzle(f[0], Puzzle.parse(f[1]), Puzzle.parse(f[2]), Integer.parseInt(f[3].strip())));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
        return out;
    }

    static boolean isPuzzleLine(String line) {
        String s = line.strip();
        return !s.isEmpty() && !s.startsWith("#");
    }
}
