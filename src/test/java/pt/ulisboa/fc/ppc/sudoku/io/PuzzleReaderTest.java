package pt.ulisboa.fc.ppc.sudoku.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PuzzleReaderTest {

    static final String P1 = ".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4";
    static final String P2 = "2.6.3......1.65.7..471.8.5.5......29..8.194.6...42...1....428..6.93....5.7.....13";

    @TempDir
    Path tmp;

    @Test
    void skipsCommentsAndBlankLines() throws IOException {
        Path f = tmp.resolve("puzzles.txt");
        Files.writeString(f, "# header\n#\n" + P1 + "\n\n" + P2 + "\r\n");
        List<Puzzle> ps = PuzzleReader.readLines(f);
        assertEquals(List.of(Puzzle.parse(P1), Puzzle.parse(P2)), ps);
    }

    @Test
    void samplingIsDeterministicAndBounded() throws IOException {
        Path f = tmp.resolve("many.txt");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 500; i++) sb.append(i % 2 == 0 ? P1 : P2).append('\n');
        Files.writeString(f, sb);
        assertEquals(10, PuzzleReader.sampleLines(f, 10, 42).size());
        assertEquals(PuzzleReader.sampleLines(f, 10, 42), PuzzleReader.sampleLines(f, 10, 42));
        assertEquals(500, PuzzleReader.sampleLines(f, 1000, 1).size());
    }

    @Test
    void sampleDoesNotKeepFileOrder() throws IOException {
        List<Puzzle> file = distinctPuzzles(50);
        Path f = write("sorted.txt", file);
        // k = n is the worst case: before shuffling, the sample was the file in file order.
        List<Puzzle> sample = PuzzleReader.sampleLines(f, 50, 7);
        assertEquals(new HashSet<>(file), new HashSet<>(sample));
        assertNotEquals(file, sample);
    }

    @Test
    void everyPuzzleIsPickedWithEqualProbability() throws IOException {
        // Consecutive seeds on purpose: that is how repeated runs will be seeded.
        int n = 20, k = 5, runs = 4000;
        List<Puzzle> file = distinctPuzzles(n);
        Path f = write("fair.txt", file);
        Map<Puzzle, Integer> picked = new HashMap<>();
        for (int seed = 0; seed < runs; seed++) {
            for (Puzzle p : PuzzleReader.sampleLines(f, k, seed)) picked.merge(p, 1, Integer::sum);
        }
        double expected = (double) runs * k / n;
        for (Puzzle p : file) {
            assertEquals(expected, picked.getOrDefault(p, 0), expected * 0.12, p.toString());
        }
    }

    @Test
    void everyPuzzleIsEquallyLikelyToComeFirst() throws IOException {
        int n = 10, runs = 5000;
        List<Puzzle> file = distinctPuzzles(n);
        Path f = write("first.txt", file);
        Map<Puzzle, Integer> first = new HashMap<>();
        for (int seed = 0; seed < runs; seed++) {
            first.merge(PuzzleReader.sampleLines(f, n, seed).get(0), 1, Integer::sum);
        }
        double expected = (double) runs / n;
        for (Puzzle p : file) {
            assertEquals(expected, first.getOrDefault(p, 0), expected * 0.15, p.toString());
        }
    }

    @Test
    void readsCsv() throws IOException {
        Path f = tmp.resolve("t.csv");
        Files.writeString(f, "source,question,answer,rating\nsrc," + P1 + "," + P1 + ",7\n");
        List<PuzzleReader.CsvPuzzle> rows = PuzzleReader.readCsv(f, 0);
        assertEquals(1, rows.size());
        assertEquals("src", rows.get(0).source());
        assertEquals(7, rows.get(0).rating());
    }

    @Test
    void rejectsUnexpectedCsvHeader() throws IOException {
        Path f = tmp.resolve("bad.csv");
        Files.writeString(f, "a,b,c\n");
        assertThrows(IllegalArgumentException.class, () -> PuzzleReader.readCsv(f, 0));
    }

    /** Parses every included dataset file; skipped if the data has not been downloaded. */
    @Test
    void parsesAllIncludedDatasets() {
        Path raw = Path.of(System.getProperty("data.dir", "data/raw"));
        assumeTrue(Files.isDirectory(raw.resolve("tdoku/data")), "datasets not downloaded");
        String[][] files = {
                {"tdoku/data/puzzles0_kaggle", "100000"},
                {"tdoku/data/puzzles2_17_clue", "49158"},
                {"tdoku/data/puzzles3_magictour_top1465", "1465"},
                {"tdoku/data/puzzles5_forum_hardest_1905_11+", "48766"},
                {"tdoku/data/puzzles6_forum_hardest_1106", "375"},
                {"norvig/top95.txt", "95"},
                {"norvig/hardest.txt", "11"},
        };
        for (String[] f : files) {
            long[] n = {0};
            PuzzleReader.forEachLine(raw.resolve(f[0]), p -> n[0]++);
            assertEquals(Long.parseLong(f[1]), n[0], f[0]);
        }
        assertEquals(1000, PuzzleReader.readCsv(raw.resolve("sudoku-extreme/test.csv"), 1000).size());
    }

    /** Puzzles that differ only in which cell holds a 1, so all n are distinct. */
    private static List<Puzzle> distinctPuzzles(int n) {
        List<Puzzle> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            char[] cells = ".".repeat(Puzzle.CELLS).toCharArray();
            cells[i] = '1';
            out.add(Puzzle.parse(new String(cells)));
        }
        return out;
    }

    private Path write(String name, List<Puzzle> puzzles) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Puzzle p : puzzles) sb.append(p.toLine()).append('\n');
        return Files.writeString(tmp.resolve(name), sb);
    }
}
