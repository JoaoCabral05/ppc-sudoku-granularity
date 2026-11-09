package pt.ulisboa.fc.ppc.sudoku.solver;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

/**
 * Backtracking solver with an explicit stack. At each node it picks the empty cell with the fewest
 * candidates (MRV) and tries them in ascending order, stopping at the first solution.
 *
 * <p>The stack holds, per depth, the branching cell and the mask of candidates not tried yet. Keeping
 * this state in arrays instead of the Java call stack is what later lets a worker hand the untried
 * candidates of a shallow level to another thread.
 *
 * <p>Deterministic: the same puzzle always gives the same solution, node count and guess count.
 * Thread-safe: each call works on its own {@link Board} and stack.
 */
public final class Solver {

    // Every level places one cell, so a search never goes deeper than the number of cells.
    private static final int MAX_DEPTH = Puzzle.CELLS + 1;

    private Solver() {}

    /**
     * Solves a puzzle.
     *
     * @throws IllegalArgumentException if two givens conflict
     */
    public static SolveResult solve(Puzzle puzzle) {
        Search s = new Search(Board.of(puzzle));
        boolean solved = s.run();
        return new SolveResult(solved ? s.board.toPuzzle() : null, s.nodes, s.guesses);
    }

    /** State of one search: the board it changes in place, the stack and the counters. */
    private static final class Search {
        final Board board;
        final int[] cell = new int[MAX_DEPTH];
        final int[] untried = new int[MAX_DEPTH];
        long nodes;
        long guesses;

        Search(Board board) {
            this.board = board;
        }

        boolean run() {
            int depth = 0;
            boolean enter = true;   // true: arrived at a new node; false: returned from a dead end
            while (true) {
                if (enter) {
                    nodes++;
                    if (board.isComplete()) {
                        return true;
                    }
                    int pick = pickMrvCell();
                    int mask = pick < 0 ? 0 : board.candidates(pick);
                    if (mask == 0) {
                        enter = false;
                        continue;
                    }
                    if (Integer.bitCount(mask) > 1) {
                        guesses++;
                    }
                    cell[depth] = pick;
                    untried[depth] = mask;
                } else {
                    depth--;
                    if (depth < 0) {
                        return false;
                    }
                    board.unplace(cell[depth]);
                }
                int m = untried[depth];
                if (m == 0) {
                    enter = false;
                    continue;
                }
                untried[depth] = m & (m - 1);   // clears the lowest candidate: ascending order
                board.place(cell[depth], Board.digit(Integer.lowestOneBit(m)));
                depth++;
                enter = true;
            }
        }

        /**
         * Returns an empty cell with the fewest candidates, or -1 if some empty cell has none.
         * The scan stops early at a cell with 0 or 1 candidates, since nothing beats those.
         */
        private int pickMrvCell() {
            int best = -1;
            int bestCount = 10;
            for (int i = 0; i < Puzzle.CELLS && bestCount > 1; i++) {
                if (board.get(i) != 0) {
                    continue;
                }
                int c = Integer.bitCount(board.candidates(i));
                if (c < bestCount) {
                    best = i;
                    bestCount = c;
                }
            }
            return bestCount == 0 ? -1 : best;
        }
    }
}
