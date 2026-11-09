package pt.ulisboa.fc.ppc.sudoku.model;

/**
 * Difficulty of a puzzle for this project's solver, defined from its measured guesses. Used only to
 * build load mixes and to analyse results; schedulers and policies never see it.
 */
public enum DifficultyClass {
    EASY, MEDIUM, HARD
}
