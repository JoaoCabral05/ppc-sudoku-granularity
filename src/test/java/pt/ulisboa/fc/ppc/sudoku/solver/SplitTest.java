package pt.ulisboa.fc.ppc.sudoku.solver;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.io.PuzzleReader;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Outcome;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Part;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Search;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SplitTest {

    static final Path RAW = Path.of(System.getProperty("data.dir", "data/raw"));
    static final String HARD = "85...24..72......9..4.........1.7..23.5...9...4...........8..7..17..........36.4.";

    /** Result of searching a puzzle and every part split off it, all run to the end. */
    record Everything(int solved, Puzzle solution, long nodes, long guesses, int parts) {}

    /**
     * Runs the whole puzzle and every part to exhaustion (never stopping at a solution), splitting at
     * random checks. If the parts partition the search tree, the unique solution is found exactly once.
     */
    static Everything searchEverything(Puzzle p, double splitChance, long seed) {
        SplittableRandom rnd = new SplittableRandom(seed);
        SolveControl control = n -> rnd.nextDouble() < splitChance ? SolveControl.Decision.SPLIT : SolveControl.Decision.CONTINUE;
        Deque<Search> pending = new ArrayDeque<>();
        pending.add(Search.of(p));
        int solved = 0, parts = 0;
        long nodes = 0, guesses = 0;
        Puzzle solution = null;
        while (!pending.isEmpty()) {
            Search s = pending.poll();
            List<Part> split = new ArrayList<>();
            Outcome o;
            // Keep running after a solution: a SOLVED search is complete, so this loop ends.
            o = s.run(control, split::add);
            for (Part part : split) pending.add(Search.of(part));
            parts += split.size();
            nodes += s.nodes();
            guesses += s.guesses();
            if (o == Outcome.SOLVED) {
                solved++;
                solution = s.solution();
            }
        }
        return new Everything(solved, solution, nodes, guesses, parts);
    }

    @Test
    void noSplitGivesTheSameCountsAsBefore() {
        // Same numbers as SolverTest.worstKnownPuzzleKeepsItsWork: the step machine did not change the search.
        Puzzle p = Puzzle.parse(".....18....6..7....5......2....5.4....1.6..........29.8....9.......1...6.4.......");
        SolveResult r = Solver.solve(p);
        assertEquals(1_195_004, r.nodes());
        assertEquals(137_032, r.guesses());
    }

    @Test
    void splitPartsFindTheSameUniqueSolutionExactlyOnce() {
        Puzzle p = Puzzle.parse(HARD);
        Puzzle expected = Solver.solve(p).solution();
        for (long seed = 1; seed <= 20; seed++) {
            Everything e = searchEverything(p, 0.5, seed);
            assertEquals(1, e.solved(), "seed " + seed);
            assertEquals(expected, e.solution(), "seed " + seed);
            assertTrue(e.parts() > 0, "seed " + seed + " never split");
        }
    }

    @Test
    void splittingAlwaysWorksOnHardDatasetPuzzles() {
        assumeTrue(Files.isRegularFile(RAW.resolve("tdoku/data/puzzles6_forum_hardest_1106")), "datasets not downloaded");
        List<Puzzle> hard = PuzzleReader.sampleLines(RAW.resolve("tdoku/data/puzzles6_forum_hardest_1106"), 200, 5);
        for (Puzzle p : hard) {
            Everything e = searchEverything(p, 0.3, p.hashCode());
            assertEquals(1, e.solved(), p.toString());
            assertTrue(SolutionChecker.isSolution(p, e.solution()), p.toString());
        }
    }

    @Test
    void partStartsFromTheBoardAtItsLevel() {
        Search s = Search.of(Puzzle.parse(HARD));
        List<Part> parts = new ArrayList<>();
        s.run(n -> n == Solver.CHECK_INTERVAL ? SolveControl.Decision.SPLIT : SolveControl.Decision.CONTINUE, parts::add);
        assertEquals(1, parts.size());
        Part part = parts.get(0);
        assertEquals(0, part.board().get(part.cell()), "the branching cell must be empty in the part's board");
        assertNotEquals(0, part.candidates());
        assertEquals(part.candidates(), part.candidates() & part.board().candidates(part.cell()),
                "every handed-over candidate must still be legal on the part's board");
    }

    @Test
    void stopEndsTheSearchAsStopped() {
        Search s = Search.of(Puzzle.parse(HARD));
        assertEquals(Outcome.STOPPED, s.run(n -> SolveControl.Decision.STOP, p -> fail("no split expected")));
        assertEquals(Solver.CHECK_INTERVAL, s.nodes());
    }

    @Test
    void splitWithNothingLeftHandsNothing() {
        // A complete grid solves at the first node, before any check, so no split can happen.
        Search s = Search.of(Puzzle.of(SolutionCheckerTest.validGrid()));
        assertEquals(Outcome.SOLVED, s.run(n -> SolveControl.Decision.SPLIT, p -> fail("no split expected")));
    }
}
