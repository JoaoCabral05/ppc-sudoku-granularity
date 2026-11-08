package pt.ulisboa.fc.ppc.sudoku.solver;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import static org.junit.jupiter.api.Assertions.*;

class BoardTest {

    // Project Euler 96, grid 01.
    static final String EULER_01 =
            "003020600900305001001806400008102900700000008006708200002609500800203009005010300";

    @Test
    void cellToRowColBox() {
        assertEquals(0, Board.BOX[0]);
        assertEquals(4, Board.BOX[30]);
        assertEquals(8, Board.BOX[80]);
        assertEquals(2, Board.BOX[8]);
        assertEquals(6, Board.BOX[72]);
        assertEquals(5, Board.ROW[45]);
        assertEquals(0, Board.COL[45]);
    }

    @Test
    void candidatesExcludeRowColumnAndBox() {
        Board b = Board.of(Puzzle.parse(EULER_01));
        // Row {2,3,6}, column {7,8,9} and box {1,3,9} leave only 4 and 5.
        assertEquals(Board.bit(4) | Board.bit(5), b.candidates(0));
    }

    @Test
    void emptyCountMatchesGivens() {
        Puzzle p = Puzzle.parse(EULER_01);
        Board b = Board.of(p);
        assertEquals(Puzzle.CELLS - p.givens(), b.emptyCount());
        assertFalse(b.isComplete());
    }

    @Test
    void placeThenUnplaceRestoresEverything() {
        Board b = Board.of(Puzzle.parse(EULER_01));
        int[] before = allCandidates(b);
        int emptyBefore = b.emptyCount();

        b.place(0, 4);
        assertEquals(4, b.get(0));
        assertEquals(0, b.candidates(1) & Board.bit(4), "4 is now used in row 0");
        assertEquals(0, b.candidates(9) & Board.bit(4), "4 is now used in column 0 / box 0");

        b.unplace(0);
        assertEquals(0, b.get(0));
        assertEquals(emptyBefore, b.emptyCount());
        assertArrayEquals(before, allCandidates(b));
    }

    @Test
    void copyIsIndependent() {
        Board original = Board.of(Puzzle.parse(EULER_01));
        Board copy = original.copy();
        copy.place(0, 5);
        assertEquals(0, original.get(0));
        assertEquals(Board.bit(4) | Board.bit(5), original.candidates(0));
        assertEquals(5, copy.get(0));
    }

    @Test
    void conflictingGivensAreRejected() {
        String twoFivesInRow0 = "55" + ".".repeat(79);
        assertThrows(IllegalArgumentException.class, () -> Board.of(Puzzle.parse(twoFivesInRow0)));
    }

    @Test
    void emptyGridHasAllCandidates() {
        Board b = Board.of(Puzzle.parse(".".repeat(81)));
        for (int i = 0; i < Puzzle.CELLS; i++) {
            assertEquals(Board.ALL, b.candidates(i));
        }
    }

    @Test
    void bitAndDigitAreInverse() {
        for (int d = 1; d <= 9; d++) {
            assertEquals(d, Board.digit(Board.bit(d)));
        }
    }

    @Test
    void toPuzzleRoundTrips() {
        Puzzle p = Puzzle.parse(EULER_01);
        assertEquals(p, Board.of(p).toPuzzle());
    }

    private static int[] allCandidates(Board b) {
        int[] c = new int[Puzzle.CELLS];
        for (int i = 0; i < Puzzle.CELLS; i++) c[i] = b.candidates(i);
        return c;
    }
}
