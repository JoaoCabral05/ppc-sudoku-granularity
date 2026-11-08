package pt.ulisboa.fc.ppc.sudoku.solver;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

/**
 * Mutable Sudoku search state. Used digits are kept per row, column and box as 9-bit masks
 * (digit d is bit d - 1). Not thread-safe: use {@link #copy()} per thread.
 */
public final class Board {

    /** Mask with all nine digits set. */
    public static final int ALL = 0x1FF;

    // Cell index -> row, column and box (0..8), precomputed to avoid divisions in the hot path.
    static final int[] ROW = new int[Puzzle.CELLS];
    static final int[] COL = new int[Puzzle.CELLS];
    static final int[] BOX = new int[Puzzle.CELLS];

    static {
        for (int i = 0; i < Puzzle.CELLS; i++) {
            ROW[i] = i / 9;
            COL[i] = i % 9;
            BOX[i] = (ROW[i] / 3) * 3 + COL[i] / 3;
        }
    }

    private final byte[] cells;
    private final int[] rowUsed;
    private final int[] colUsed;
    private final int[] boxUsed;
    private int empty;

    private Board(byte[] cells, int[] rowUsed, int[] colUsed, int[] boxUsed, int empty) {
        this.cells = cells;
        this.rowUsed = rowUsed;
        this.colUsed = colUsed;
        this.boxUsed = boxUsed;
        this.empty = empty;
    }

    /**
     * Creates a board holding the puzzle's givens.
     *
     * @throws IllegalArgumentException if two givens share a digit in a row, column or box
     */
    public static Board of(Puzzle puzzle) {
        Board b = new Board(new byte[Puzzle.CELLS], new int[9], new int[9], new int[9], Puzzle.CELLS);
        for (int i = 0; i < Puzzle.CELLS; i++) {
            int d = puzzle.get(i);
            if (d == 0) {
                continue;
            }
            if ((b.candidates(i) & bit(d)) == 0) {
                throw new IllegalArgumentException("Conflicting given " + d + " at cell " + i + ": " + puzzle);
            }
            b.place(i, d);
        }
        return b;
    }

    /** Returns the mask bit of a digit (1..9). */
    public static int bit(int digit) {
        return 1 << (digit - 1);
    }

    /** Returns the digit (1..9) of a single-bit mask. */
    public static int digit(int bit) {
        return Integer.numberOfTrailingZeros(bit) + 1;
    }

    /** Returns the digits that can still go in an empty cell, as a mask. Undefined for filled cells. */
    public int candidates(int cell) {
        return ~(rowUsed[ROW[cell]] | colUsed[COL[cell]] | boxUsed[BOX[cell]]) & ALL;
    }

    /**
     * Places a candidate digit in an empty cell. Preconditions are checked with assertions only,
     * since this runs once per search node.
     */
    public void place(int cell, int digit) {
        assert cells[cell] == 0 : "cell " + cell + " is not empty";
        assert (candidates(cell) & bit(digit)) != 0 : digit + " is not a candidate of cell " + cell;
        int m = bit(digit);
        rowUsed[ROW[cell]] |= m;
        colUsed[COL[cell]] |= m;
        boxUsed[BOX[cell]] |= m;
        cells[cell] = (byte) digit;
        empty--;
    }

    /** Clears a filled cell, exactly undoing the matching {@link #place}. */
    public void unplace(int cell) {
        assert cells[cell] != 0 : "cell " + cell + " is already empty";
        int m = ~bit(cells[cell]);
        rowUsed[ROW[cell]] &= m;
        colUsed[COL[cell]] &= m;
        boxUsed[BOX[cell]] &= m;
        cells[cell] = 0;
        empty++;
    }

    /** Returns the cell's digit, or 0 if it is empty. */
    public int get(int cell) {
        return cells[cell];
    }

    public int emptyCount() {
        return empty;
    }

    /** Returns whether all cells are filled; since place() only accepts candidates, this means solved. */
    public boolean isComplete() {
        return empty == 0;
    }

    /** Returns a deep copy that shares no state with this board. */
    public Board copy() {
        return new Board(cells.clone(), rowUsed.clone(), colUsed.clone(), boxUsed.clone(), empty);
    }

    public Puzzle toPuzzle() {
        return Puzzle.of(cells);
    }
}
