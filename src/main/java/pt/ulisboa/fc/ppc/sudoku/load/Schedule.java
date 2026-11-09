package pt.ulisboa.fc.ppc.sudoku.load;

import pt.ulisboa.fc.ppc.sudoku.io.Pools.Entry;
import pt.ulisboa.fc.ppc.sudoku.model.AnalysisTag;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * The full list of requests of one run, computed before the run so that every policy gets the same
 * sequence for the same seed. Arrivals are Poisson: exponential gaps whose mean follows the rate pattern.
 */
public final class Schedule {

    /** One planned request: when to send it (ns after the start) and what to send. */
    public record Item(long offsetNs, Puzzle puzzle, AnalysisTag tag) {}

    private Schedule() {}

    /**
     * Plans {@code durationSeconds} of load. Puzzles are drawn with replacement from the pool of the
     * class chosen by the mix at each arrival time.
     */
    public static List<Item> build(RatePattern rate, MixPattern mix, Map<DifficultyClass, List<Entry>> pools,
                                   double durationSeconds, long seed) {
        SplittableRandom rnd = new SplittableRandom(seed);
        List<Item> items = new ArrayList<>();
        double t = 0;
        while (true) {
            double r = rate.perSecond(t);
            if (r <= 0) {
                throw new IllegalArgumentException("Rate must be positive at t=" + t);
            }
            // Exponential gap with mean 1/r; 1 - nextDouble() is in (0, 1], so the log is finite.
            t += -Math.log(1 - rnd.nextDouble()) / r;
            if (t >= durationSeconds) {
                return items;
            }
            DifficultyClass c = mix.at(t).pick(rnd.nextDouble());
            List<Entry> pool = pools.get(c);
            if (pool == null || pool.isEmpty()) {
                throw new IllegalArgumentException("Empty pool for " + c);
            }
            Entry e = pool.get(rnd.nextInt(pool.size()));
            items.add(new Item((long) (t * 1e9), e.puzzle(), new AnalysisTag(c, e.source())));
        }
    }
}
