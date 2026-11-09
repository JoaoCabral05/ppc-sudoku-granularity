package pt.ulisboa.fc.ppc.sudoku.solver;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import static org.junit.jupiter.api.Assertions.*;

class SolutionCheckerTest {

    /** A valid grid built from the classic shifting pattern. */
    static byte[] validGrid() {
        byte[] g = new byte[Puzzle.CELLS];
        for (int r = 0; r < 9; r++) {
            for (int c = 0; c < 9; c++) {
                g[r * 9 + c] = (byte) ((r * 3 + r / 3 + c) % 9 + 1);
            }
        }
        return g;
    }

    /** The valid grid with every third cell emptied. */
    static Puzzle puzzleOf(byte[] grid) {
        byte[] p = grid.clone();
        for (int i = 0; i < Puzzle.CELLS; i += 3) {
            p[i] = 0;
        }
        return Puzzle.of(p);
    }

    @Test
    void acceptsAValidSolution() {
        byte[] g = validGrid();
        assertTrue(SolutionChecker.isSolution(puzzleOf(g), Puzzle.of(g)));
    }

    @Test
    void rejectsARepeatedDigit() {
        byte[] g = validGrid();
        Puzzle puzzle = Puzzle.of(new byte[Puzzle.CELLS]);
        byte[] bad = g.clone();
        bad[0] = bad[1];
        assertFalse(SolutionChecker.isSolution(puzzle, Puzzle.of(bad)));
    }

    @Test
    void rejectsSwappedCellsThatBreakOnlyColumns() {
        byte[] g = validGrid();
        Puzzle puzzle = Puzzle.of(new byte[Puzzle.CELLS]);
        byte[] bad = g.clone();
        // Swapping two cells of one row keeps the row valid but breaks their columns and boxes.
        byte t = bad[0];
        bad[0] = bad[8];
        bad[8] = t;
        assertFalse(SolutionChecker.isSolution(puzzle, Puzzle.of(bad)));
    }

    @Test
    void rejectsAChangedGiven() {
        byte[] g = validGrid();
        Puzzle puzzle = puzzleOf(g);
        byte[] other = g.clone();
        // Relabel digits 1 <-> 2 everywhere: still a valid grid, but the givens no longer match.
        for (int i = 0; i < Puzzle.CELLS; i++) {
            other[i] = (byte) (other[i] == 1 ? 2 : other[i] == 2 ? 1 : other[i]);
        }
        assertTrue(SolutionChecker.isSolution(Puzzle.of(new byte[Puzzle.CELLS]), Puzzle.of(other)));
        assertFalse(SolutionChecker.isSolution(puzzle, Puzzle.of(other)));
    }

    @Test
    void rejectsAnIncompleteGrid() {
        byte[] g = validGrid();
        assertFalse(SolutionChecker.isSolution(puzzleOf(g), puzzleOf(g)));
    }
}
