package pt.ulisboa.fc.ppc.sudoku.model;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * State shared by the parts of one request when its search is split between threads. Lock-free:
 * {@link #trySolve} succeeds once, {@link #addParts} is called before new parts are published, and
 * each part calls {@link #endPart} exactly once.
 */
public final class RequestContext {

    /** Most parts one request may ever be cut into, counting the whole puzzle as the first. */
    public static final int MAX_PARTS = 64;

    private final AtomicBoolean solved = new AtomicBoolean(false);
    private final AtomicReference<Puzzle> solution = new AtomicReference<>();
    // Starts at 1: before any split the whole puzzle is one part.
    private final AtomicInteger outstandingParts = new AtomicInteger(1);
    private final AtomicInteger partsCreated = new AtomicInteger(1);
    private final AtomicBoolean capped = new AtomicBoolean(false);
    private final AtomicLong nodes = new AtomicLong();
    private final AtomicLong guesses = new AtomicLong();
    private final AtomicLong wastedNodes = new AtomicLong();

    /** Records a solution; returns true only for the first caller, which then completes the request. */
    public boolean trySolve(Puzzle found) {
        if (solved.compareAndSet(false, true)) {
            solution.set(found);
            return true;
        }
        return false;
    }

    public boolean isSolved() {
        return solved.get();
    }

    public Puzzle solution() {
        return solution.get();
    }

    /**
     * Claims room for one more part; false once the request has reached {@link #MAX_PARTS}. A claim is
     * never returned, so it counts even if the split then finds nothing to hand over.
     */
    public boolean tryReservePart() {
        // One atomic step: a separate check and increment would let two parts both take the last place.
        return partsCreated.getAndUpdate(n -> Math.min(n + 1, MAX_PARTS)) < MAX_PARTS;
    }

    /** Marks that the cap refused this request a split; true only for the first caller, which counts it. */
    public boolean markCapped() {
        return !capped.get() && capped.compareAndSet(false, true);
    }

    /** Registers k new parts. Must run before they are published, or a part could see zero too early. */
    public void addParts(int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("k must be positive: " + k);
        }
        outstandingParts.addAndGet(k);
    }

    /**
     * Ends one part and returns whether it was the last one.
     *
     * @throws IllegalStateException if called more times than there are parts
     */
    public boolean endPart() {
        int left = outstandingParts.decrementAndGet();
        if (left < 0) {
            throw new IllegalStateException("endPart called more times than there are parts");
        }
        return left == 0;
    }

    public int outstandingParts() {
        return outstandingParts.get();
    }

    /** Adds a finished part's work; {@code wasted} if it stopped because another part solved the puzzle. */
    public void addWork(long partNodes, long partGuesses, boolean wasted) {
        nodes.addAndGet(partNodes);
        guesses.addAndGet(partGuesses);
        if (wasted) {
            wastedNodes.addAndGet(partNodes);
        }
    }

    public long nodes() {
        return nodes.get();
    }

    public long guesses() {
        return guesses.get();
    }

    public long wastedNodes() {
        return wastedNodes.get();
    }
}
