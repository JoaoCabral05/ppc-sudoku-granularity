package pt.ulisboa.fc.ppc.sudoku.model;

/** Analysis-only data about a puzzle: its difficulty class and source. Never given to schedulers or policies. */
public record AnalysisTag(DifficultyClass difficulty, String source) {}
