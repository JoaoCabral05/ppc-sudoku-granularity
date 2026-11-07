package pt.ulisboa.fc.ppc.sudoku.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
}
