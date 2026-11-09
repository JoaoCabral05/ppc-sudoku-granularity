package pt.ulisboa.fc.ppc.sudoku.solver;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.io.PuzzleReader;
import pt.ulisboa.fc.ppc.sudoku.io.PuzzleReader.CsvPuzzle;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SolverTest {

    static final Path RAW = Path.of(System.getProperty("data.dir", "data/raw"));

    @Test
    void solvesAKnownPuzzle() {
        Puzzle p = Puzzle.parse(BoardTest.EULER_01);
        SolveResult r = Solver.solve(p);
        assertTrue(r.solved());
        assertTrue(SolutionChecker.isSolution(p, r.solution()));
        assertEquals("483921657", r.solution().toLine().substring(0, 9));
    }

    @Test
    void solvesTheEmptyGrid() {
        Puzzle empty = Puzzle.parse(".".repeat(81));
        SolveResult r = Solver.solve(empty);
        assertTrue(r.solved());
        assertTrue(SolutionChecker.isSolution(empty, r.solution()));
    }

    @Test
    void completeGridNeedsOneNodeAndNoGuess() {
        byte[] g = SolutionCheckerTest.validGrid();
        SolveResult r = Solver.solve(Puzzle.of(g));
        assertTrue(r.solved());
        assertEquals(1, r.nodes());
        assertEquals(0, r.guesses());
    }

    @Test
    void reportsNoSolution() {
        // Row 0 holds 1..8 and column 8 already has a 9, so cell 8 has no candidate left.
        // The givens themselves don't conflict.
        Puzzle p = Puzzle.parse("12345678." + "........9" + ".".repeat(63));
        SolveResult r = Solver.solve(p);
        assertFalse(r.solved());
        assertNull(r.solution());
        assertTrue(r.nodes() > 0);
    }

    @Test
    void isDeterministic() {
        Puzzle p = Puzzle.parse(BoardTest.EULER_01);
        SolveResult a = Solver.solve(p);
        SolveResult b = Solver.solve(p);
        assertEquals(a, b);
    }

    @Test
    void worstKnownPuzzleKeepsItsWork() {
        // The hardest puzzle found so far for this solver (17 clues, rated 0 by tdoku). Its counts
        // were measured with the earlier recursive solver; any change to the search order shows here.
        Puzzle p = Puzzle.parse(".....18....6..7....5......2....5.4....1.6..........29.8....9.......1...6.4.......");
        SolveResult r = Solver.solve(p);
        assertTrue(SolutionChecker.isSolution(p, r.solution()));
        assertEquals(1_195_004, r.nodes());
        assertEquals(137_032, r.guesses());
    }

    @Test
    void solvesNorvigHardPuzzles() {
        assumeTrue(Files.isDirectory(RAW.resolve("norvig")), "datasets not downloaded");
        List<Puzzle> puzzles = new ArrayList<>(PuzzleReader.readLines(RAW.resolve("norvig/top95.txt")));
        puzzles.addAll(PuzzleReader.readLines(RAW.resolve("norvig/hardest.txt")));
        assertEquals(106, puzzles.size());
        for (Puzzle p : puzzles) {
            SolveResult r = Solver.solve(p);
            assertTrue(r.solved(), p.toString());
            assertTrue(SolutionChecker.isSolution(p, r.solution()), p.toString());
        }
    }

    @Test
    void matchesTheKnownAnswerForEverySource() {
        Path csv = RAW.resolve("sudoku-extreme/test.csv");
        assumeTrue(Files.isRegularFile(csv), "datasets not downloaded");
        // The first 20 000 rows contain all eight sources; take up to 25 of each.
        Map<String, List<CsvPuzzle>> bySource = new LinkedHashMap<>();
        for (CsvPuzzle row : PuzzleReader.readCsv(csv, 20_000)) {
            List<CsvPuzzle> rows = bySource.computeIfAbsent(row.source(), s -> new ArrayList<>());
            if (rows.size() < 25) rows.add(row);
        }
        assertEquals(8, bySource.size(), bySource.keySet().toString());
        for (List<CsvPuzzle> rows : bySource.values()) {
            for (CsvPuzzle row : rows) {
                SolveResult r = Solver.solve(row.question());
                assertEquals(row.answer(), r.solution(), row.source() + " " + row.question());
            }
        }
    }

    @Test
    void puzzlesSolvableBySinglesNeedNoGuess() {
        // The data README describes puzzles0_kaggle as solvable with naked singles only. With MRV
        // every step then has a cell with one candidate, so the solver never has to guess.
        Path csv = RAW.resolve("sudoku-extreme/test.csv");
        assumeTrue(Files.isRegularFile(csv), "datasets not downloaded");
        int checked = 0;
        for (CsvPuzzle row : PuzzleReader.readCsv(csv, 20_000)) {
            if (!row.source().equals("puzzles0_kaggle")) continue;
            assertEquals(0, Solver.solve(row.question()).guesses(), row.question().toString());
            checked++;
        }
        assertTrue(checked > 100);
    }
}
