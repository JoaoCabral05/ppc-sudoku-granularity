package pt.ulisboa.fc.ppc.sudoku.model;

import java.util.Arrays;

/**
 * A Sudoku puzzle as given: 81 cells in row-major order, 0 = empty, 1..9 = given digit.
 *
 * <p>Immutable, so it can be shared between threads (load generator, workers, metrics)
 * without copying or locking.
 */
public final class Puzzle {

    public static final int CELLS = 81;

    private final byte[] cells;

    private Puzzle(byte[] cells) {
        this.cells = cells;
    }

    /**
     * Parses an 81-character line. Empty cells may be written as '.' or '0'.
     * Surrounding whitespace is ignored.
     *
     * @throws IllegalArgumentException if the line does not have exactly 81 valid characters
     */
    public static Puzzle parse(String line) {
        String s = line.strip();
        if (s.length() != CELLS) {
            throw new IllegalArgumentException("Expected 81 cells, got " + s.length() + ": " + s);
        }
        byte[] cells = new byte[CELLS];
        for (int i = 0; i < CELLS; i++) {
            char c = s.charAt(i);
            if (c == '.' || c == '0') {
                cells[i] = 0;
            } else if (c >= '1' && c <= '9') {
                cells[i] = (byte) (c - '0');
            } else {
                throw new IllegalArgumentException("Invalid character '" + c + "' at position " + i);
            }
        }
        return new Puzzle(cells);
    }

    /** Creates a puzzle from a cell array (copied, so later changes to the array don't affect it). */
    public static Puzzle of(byte[] cells) {
        if (cells.length != CELLS) {
            throw new IllegalArgumentException("Expected 81 cells, got " + cells.length);
        }
        for (byte b : cells) {
            if (b < 0 || b > 9) {
                throw new IllegalArgumentException("Cell value out of range: " + b);
            }
        }
        return new Puzzle(cells.clone());
    }

    /** Value of a cell: 0 = empty, 1..9 = digit. */
    public byte get(int index) {
        return cells[index];
    }

    /** A copy of the cells (the puzzle itself stays unchanged). */
    public byte[] toArray() {
        return cells.clone();
    }

    /** Number of given (non-empty) cells. */
    public int givens() {
        int n = 0;
        for (byte b : cells) {
            if (b != 0) n++;
        }
        return n;
    }

    /** The 81-character form, with '.' for empty cells. */
    public String toLine() {
        StringBuilder sb = new StringBuilder(CELLS);
        for (byte b : cells) {
            sb.append(b == 0 ? '.' : (char) ('0' + b));
        }
        return sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Puzzle p && Arrays.equals(cells, p.cells);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(cells);
    }

    @Override
    public String toString() {
        return toLine();
    }
}
