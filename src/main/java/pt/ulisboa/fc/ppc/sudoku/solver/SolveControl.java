package pt.ulisboa.fc.ppc.sudoku.solver;

/** Asked by a running search every {@link Solver#CHECK_INTERVAL} nodes what to do next. */
@FunctionalInterface
public interface SolveControl {

    enum Decision { CONTINUE, SPLIT, STOP }

    Decision check(long nodesSoFar);

    /** Never splits or stops. */
    SolveControl NONE = nodes -> Decision.CONTINUE;
}
