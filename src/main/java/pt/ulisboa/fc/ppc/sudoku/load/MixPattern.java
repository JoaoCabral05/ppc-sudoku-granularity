package pt.ulisboa.fc.ppc.sudoku.load;

import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;

/** Share of EASY, MEDIUM and HARD requests as a function of time since the start of the run, in seconds. */
@FunctionalInterface
public interface MixPattern {

    Mix at(double t);

    /** Shares of each class; they must add up to 1. */
    record Mix(double easy, double medium, double hard) {
        public Mix {
            if (easy < 0 || medium < 0 || hard < 0 || Math.abs(easy + medium + hard - 1) > 1e-9) {
                throw new IllegalArgumentException("Shares must be non-negative and add up to 1: " + easy + ", " + medium + ", " + hard);
            }
        }

        /** Maps a uniform number in [0, 1) to a class. */
        public DifficultyClass pick(double u) {
            if (u < easy) return DifficultyClass.EASY;
            if (u < easy + medium) return DifficultyClass.MEDIUM;
            return DifficultyClass.HARD;
        }
    }

    static MixPattern constant(Mix mix) {
        return t -> mix;
    }

    /** {@code base} everywhere except {@code burst} during [start, start + duration). */
    static MixPattern burst(Mix base, Mix burst, double start, double duration) {
        return t -> t >= start && t < start + duration ? burst : base;
    }
}
