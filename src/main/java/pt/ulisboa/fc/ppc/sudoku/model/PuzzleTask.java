package pt.ulisboa.fc.ppc.sudoku.model;

/** The view of a request given to schedulers and policies. Has no difficulty information on purpose. */
public interface PuzzleTask {

    long id();

    Puzzle puzzle();
}
