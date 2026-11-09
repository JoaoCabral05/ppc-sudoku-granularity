package pt.ulisboa.fc.ppc.sudoku.load;

/** Requests per second as a function of time since the start of the run, in seconds. */
@FunctionalInterface
public interface RatePattern {

    double perSecond(double t);

    static RatePattern constant(double perSecond) {
        return t -> perSecond;
    }

    /** {@code base} everywhere except {@code base * factor} during [start, start + duration). */
    static RatePattern spike(double base, double factor, double start, double duration) {
        return t -> t >= start && t < start + duration ? base * factor : base;
    }
}
