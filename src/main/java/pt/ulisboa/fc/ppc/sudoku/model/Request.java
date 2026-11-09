package pt.ulisboa.fc.ppc.sudoku.model;

/**
 * One puzzle sent by the load generator. Immutable except for {@code ctx}, which is thread-safe.
 * {@code intendedSendNs} is the scheduled send time on the {@link System#nanoTime()} clock.
 */
public record Request(long id, Puzzle puzzle, long intendedSendNs, AnalysisTag tag, RequestContext ctx)
        implements PuzzleTask {

    /** Creates a request with a fresh context. */
    public static Request of(long id, Puzzle puzzle, long intendedSendNs, AnalysisTag tag) {
        return new Request(id, puzzle, intendedSendNs, tag, new RequestContext());
    }
}
