package pt.ulisboa.fc.ppc.sudoku.experiment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.ulisboa.fc.ppc.sudoku.experiment.Calibration.Row;
import pt.ulisboa.fc.ppc.sudoku.experiment.Calibration.Sample;
import pt.ulisboa.fc.ppc.sudoku.experiment.Calibration.Source;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.solver.SolveResult;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CalibrationTest {

    static final String EASY = ".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4";
    static final String HARD = "85...24..72......9..4.........1.7..23.5...9...4...........8..7..17..........36.4.";

    @TempDir
    Path tmp;

    private List<Source> twoSources() throws IOException {
        Path easy = Files.writeString(tmp.resolve("easy.txt"), (EASY + "\n").repeat(30));
        Path hard = Files.writeString(tmp.resolve("hard.txt"), (HARD + "\n").repeat(5));
        return List.of(new Source("easy", easy), new Source("hard", hard));
    }

    @Test
    void samplesUpToPerSourceAndInterleaves() throws IOException {
        List<Sample> s = Calibration.sample(twoSources(), 10, 1);
        assertEquals(15, s.size(), "10 of 30 easy + all 5 hard");
        assertEquals(10, s.stream().filter(x -> x.source().equals("easy")).count());
        assertEquals(s, Calibration.sample(twoSources(), 10, 1), "same seed, same list");
        assertNotEquals(s, Calibration.sample(twoSources(), 10, 2));
    }

    @Test
    void measuresTheSolversWork() throws IOException {
        List<Row> rows = Calibration.measure(Calibration.sample(twoSources(), 10, 1), 3);
        assertEquals(15, rows.size());
        for (Row r : rows) {
            SolveResult expected = Solver.solve(r.puzzle());
            assertEquals(expected.nodes(), r.nodes());
            assertEquals(expected.guesses(), r.guesses());
            assertTrue(r.medianNs() > 0);
        }
    }

    @Test
    void rejectsUnsolvablePuzzles() {
        Puzzle noSolution = Puzzle.parse("12345678." + "........9" + ".".repeat(63));
        assertThrows(IllegalStateException.class,
                () -> Calibration.measure(List.of(new Sample("bad", noSolution)), 1));
    }

    @Test
    void nearestRankPercentile() {
        long[] v = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        assertEquals(5, Calibration.percentile(v, 0.5));
        assertEquals(9, Calibration.percentile(v, 0.9));
        assertEquals(10, Calibration.percentile(v, 0.99));
        assertEquals(1, Calibration.percentile(new long[] {1}, 0.5));
    }

    @Test
    void writesOneCsvRowPerPuzzle() throws IOException {
        Path out = tmp.resolve("out/calibration.csv");
        Calibration.writeCsv(out, List.of(new Row("easy", Puzzle.parse(EASY), 52, 0, 1234)));
        assertEquals(List.of("source,puzzle,nodes,guesses,time_ns", "easy," + EASY + ",52,0,1234"),
                Files.readAllLines(out));
    }
}
