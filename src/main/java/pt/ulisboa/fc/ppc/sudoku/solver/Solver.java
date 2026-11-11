package pt.ulisboa.fc.ppc.sudoku.solver;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.util.function.Consumer;

/**
 * Backtracking solver with an explicit stack. At each node it picks the empty cell with the fewest
 * candidates (MRV) and tries them in ascending order, stopping at the first solution.
 *
 * <p>The stack holds, per depth, the branching cell and the mask of candidates not tried yet, so a
 * running search can hand the untried candidates of its shallowest level to another thread as a
 * {@link Part}, and a part can be searched (and split again) like a whole puzzle.
 *
 * <p>Deterministic: the same puzzle always gives the same solution, node count and guess count.
 * A {@link Search} is confined to one thread; different searches share nothing.
 */
public final class Solver {

    /** How often, in nodes, a search asks its {@link SolveControl}; a power of two so the test is a mask. */
    public static final int CHECK_INTERVAL = 256;

    // Every level places one cell, so a search never goes deeper than the number of cells.
    private static final int MAX_DEPTH = Puzzle.CELLS + 1;

    private Solver() {}

    /**
     * Solves a puzzle without splitting.
     *
     * @throws IllegalArgumentException if two givens conflict
     */
    public static SolveResult solve(Puzzle puzzle) {
        Search s = Search.of(puzzle);
        Outcome o = s.run(SolveControl.NONE, part -> {});
        return new SolveResult(o == Outcome.SOLVED ? s.solution() : null, s.nodes(), s.guesses());
    }

    /** How a search ended. */
    public enum Outcome { SOLVED, EXHAUSTED, STOPPED }

    /**
     * Untried branches handed over by a split: the board as it was at the split level, the branching
     * cell, and the candidates of that cell still to try. The board is owned by the part.
     */
    public record Part(Board board, int cell, int candidates) {}

    /** One search over a whole puzzle or a part; not thread-safe. */
    public static final class Search {

        private enum Step { ENTER, BACK, NEXT }

        private final Board board;
        private final int[] cell = new int[MAX_DEPTH];
        private final int[] untried = new int[MAX_DEPTH];
        private int depth;
        private Step step;
        private long nodes;
        private long guesses;

        private Search(Board board, Step first) {
            this.board = board;
            this.step = first;
        }

        /**
         * A search over a whole puzzle.
         *
         * @throws IllegalArgumentException if two givens conflict
         */
        public static Search of(Puzzle puzzle) {
            return new Search(Board.of(puzzle), Step.ENTER);
        }

        /** A search over the branches of a part; it starts by trying the part's next candidate. */
        public static Search of(Part part) {
            Search s = new Search(part.board(), Step.NEXT);
            s.cell[0] = part.cell();
            s.untried[0] = part.candidates();
            return s;
        }

        /**
         * Runs until the search solves, exhausts or is stopped. Every {@link Solver#CHECK_INTERVAL} nodes
         * it asks {@code control}; on SPLIT it hands its shallowest untried branches to {@code onSplit}.
         */
        public Outcome run(SolveControl control, Consumer<Part> onSplit) {
            while (true) {
                switch (step) {
                    case ENTER -> {
                        nodes++;
                        if ((nodes & (CHECK_INTERVAL - 1)) == 0) {
                            SolveControl.Decision d = control.check(nodes);
                            if (d == SolveControl.Decision.STOP) {
                                return Outcome.STOPPED;
                            }
                            if (d == SolveControl.Decision.SPLIT) {
                                Part p = splitShallowest();
                                if (p != null) {
                                    onSplit.accept(p);
                                }
                            }
                        }
                        if (board.isComplete()) {
                            return Outcome.SOLVED;
                        }
                        int pick = pickMrvCell();
                        int mask = pick < 0 ? 0 : board.candidates(pick);
                        if (mask == 0) {
                            step = Step.BACK;
                            continue;
                        }
                        if (Integer.bitCount(mask) > 1) {
                            guesses++;
                        }
                        cell[depth] = pick;
                        untried[depth] = mask;
                        step = Step.NEXT;
                    }
                    case BACK -> {
                        depth--;
                        if (depth < 0) {
                            return Outcome.EXHAUSTED;
                        }
                        board.unplace(cell[depth]);
                        step = Step.NEXT;
                    }
                    case NEXT -> {
                        int m = untried[depth];
                        if (m == 0) {
                            step = Step.BACK;
                            continue;
                        }
                        untried[depth] = m & (m - 1);   // clears the lowest candidate: ascending order
                        board.place(cell[depth], Board.digit(Integer.lowestOneBit(m)));
                        depth++;
                        step = Step.ENTER;
                    }
                }
            }
        }

        /**
         * Removes the untried candidates of the shallowest level that has any and returns them as a part,
         * or null if there is nothing to give. Shallow branches are the oldest and usually the largest.
         */
        Part splitShallowest() {
            int s = 0;
            while (s < depth && untried[s] == 0) {
                s++;
            }
            if (s == depth) {
                return null;
            }
            Board copy = board.copy();
            // Undo the placements of levels s..depth-1 on the copy to get the board as it was at level s.
            for (int d = depth - 1; d >= s; d--) {
                copy.unplace(cell[d]);
            }
            Part p = new Part(copy, cell[s], untried[s]);
            untried[s] = 0;
            return p;
        }

        public long nodes() {
            return nodes;
        }

        public long guesses() {
            return guesses;
        }

        /** The solved grid; only meaningful after {@link #run} returned SOLVED. */
        public Puzzle solution() {
            return board.toPuzzle();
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
