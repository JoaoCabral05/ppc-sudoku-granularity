package pt.ulisboa.fc.ppc.sudoku.solver;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

/**
 * Single-threaded backtracking solver. At each step it picks the empty cell with the fewest
 * candidates (MRV) and tries them in ascending order, stopping at the first solution.
 *
 * <p>Deterministic: the same puzzle always gives the same solution, node count and guess count.
 * Thread-safe: each call works on its own {@link Board}.
 */
public final class SequentialSolver {

    private SequentialSolver() {}

    /**
     * Solves a puzzle.
     *
     * @throws IllegalArgumentException if two givens conflict
     */
    public static SolveResult solve(Puzzle puzzle) {
        Search s = new Search(Board.of(puzzle));
        boolean solved = s.search();
        return new SolveResult(solved ? s.board.toPuzzle() : null, s.nodes, s.guesses);
    }

    /** State of one search: the board it changes in place and its counters. */
    private static final class Search {

        final Board board;
        long nodes;
        long guesses;

        Search(Board board) {
            this.board = board;
        }

        boolean search() {
            nodes++;
            if (board.isComplete()) {
                return true;
            }

            // MRV: an empty cell with the fewest candidates. 0 is a dead end and 1 a forced
            // move, so the scan can stop as soon as it finds either.
            int cell = -1;
            int mask = 0;
            int count = 10;
            for (int i = 0; i < Puzzle.CELLS && count > 1; i++) {
                if (board.get(i) != 0) {
                    continue;
                }
                int m = board.candidates(i);
                int c = Integer.bitCount(m);
                if (c < count) {
                    cell = i;
                    mask = m;
                    count = c;
                }
            }
            if (count == 0) {
                return false;
            }
            if (count > 1) {
                guesses++;
            }

            // Ascending order: m & (m - 1) clears the lowest set bit.
            for (int m = mask; m != 0; m &= m - 1) {
                board.place(cell, Board.digit(Integer.lowestOneBit(m)));
                if (search()) {
                    return true;
                }
                board.unplace(cell);
            }
            return false;
        }
    }
}
