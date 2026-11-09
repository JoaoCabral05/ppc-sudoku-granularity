package pt.ulisboa.fc.ppc.sudoku.solver;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

/**
 * Outcome of a search.
 *
 * @param solution the solved grid, or {@code null} if the search found no solution
 * @param nodes    search steps taken (one per visited state, forced moves included)
 * @param guesses  states where the search had to choose between two or more candidates
 */
public record SolveResult(Puzzle solution, long nodes, long guesses) {

    /** Returns whether a solution was found. */
    public boolean solved() {
        return solution != null;
    }
}
