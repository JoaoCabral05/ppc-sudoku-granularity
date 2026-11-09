package pt.ulisboa.fc.ppc.sudoku.solver;

import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

/**
 * Independent check that a grid solves a puzzle. Deliberately does not use {@link Board}, so a bug
 * in the board's masks cannot hide itself.
 */
public final class SolutionChecker {

    private SolutionChecker() {}

    /** Returns whether {@code solution} is a complete, valid grid that keeps every given of {@code puzzle}. */
    public static boolean isSolution(Puzzle puzzle, Puzzle solution) {
        for (int i = 0; i < Puzzle.CELLS; i++) {
            int given = puzzle.get(i);
            int value = solution.get(i);
            if (value < 1 || value > 9 || (given != 0 && given != value)) {
                return false;
            }
        }
        for (int unit = 0; unit < 9; unit++) {
            int row = 0;
            int col = 0;
            int box = 0;
            for (int k = 0; k < 9; k++) {
                row |= 1 << solution.get(unit * 9 + k);
                col |= 1 << solution.get(k * 9 + unit);
                int r = (unit / 3) * 3 + k / 3;
                int c = (unit % 3) * 3 + k % 3;
                box |= 1 << solution.get(r * 9 + c);
            }
            // Nine values in 1..9 cover all nine digits only if none repeats.
            int allDigits = 0b11_1111_1110;
            if (row != allDigits || col != allDigits || box != allDigits) {
                return false;
            }
        }
        return true;
    }
}
