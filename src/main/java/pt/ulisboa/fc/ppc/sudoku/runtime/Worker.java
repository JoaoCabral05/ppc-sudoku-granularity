package pt.ulisboa.fc.ppc.sudoku.runtime;

import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.model.RequestContext;
import pt.ulisboa.fc.ppc.sudoku.policy.CostEstimate;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.solver.SolveControl;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Outcome;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Part;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Search;

import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * One worker thread. Takes either split parts or a batch of new requests sized by the policy, in the
 * {@link PartOrder} of the run. A search that runs longer than the policy's budget hands its shallowest branches to the parts
 * queue while other workers are free to take them and the request is below its part limit. Statistics
 * count only measured-phase requests (see {@link LatencyRecorder#isMeasured}); they are written only by
 * this thread, so read them after it has finished. The {@code live} counters cover every phase and may be
 * read at any time (by the controller).
 */
final class Worker implements Runnable {

    /** Wakes one worker that waits on the request queue, so it looks for parts; never executed. */
    private static final Request WAKE = new Request(-1, null, 0, null, null);

    private final int id;
    private final BlockingQueue<Request> queue;
    private final Deque<SearchPart> parts;
    private final AtomicInteger partsWaiting;
    private final AtomicInteger idle;   // workers waiting on the request queue
    private final int workerCount;
    private final Policy policy;
    private final PartOrder order;
    private final LatencyRecorder latencies;
    private final LongAdder completed;
    private final CostEstimate cost = new CostEstimate();
    private final List<Request> batch = new ArrayList<>(Policy.MAX_BATCH);
    private volatile boolean running = true;

    long batches;
    long busyNs;
    long queueNs;
    long errors;
    long splits;
    long partsRun;
    long wastedNodes;
    long capped;

    // Only this worker writes them, so the non-atomic += on a volatile loses nothing; volatile lets the
    // controller read them while the run goes on.
    volatile long liveBusyNs;
    volatile long liveQueueNs;
    volatile long liveNodes;
    volatile long liveWastedNodes;

    Worker(int id, BlockingQueue<Request> queue, Deque<SearchPart> parts, AtomicInteger partsWaiting, AtomicInteger idle,
           int workerCount, Policy policy, PartOrder order, LatencyRecorder latencies, LongAdder completed) {
        this.id = id;
        this.queue = queue;
        this.parts = parts;
        this.partsWaiting = partsWaiting;
        this.idle = idle;
        this.workerCount = workerCount;
        this.policy = policy;
        this.order = order;
        this.latencies = latencies;
        this.completed = completed;
    }

    @Override
    public void run() {
        while (running) {
            if (order == PartOrder.PARTS_FIRST && runPart()) {
                continue;
            }
            long t0 = System.nanoTime();
            Request first = queue.poll();
            if (first == null) {
                if (order == PartOrder.REQUESTS_FIRST && runPart()) {
                    continue;
                }
                first = poll();
                // The wait for work is idle time, not the cost of taking work from the queue.
                t0 = System.nanoTime();
            }
            if (first == null || first == WAKE) {
                continue;
            }
            batch.clear();
            batch.add(first);
            int n = policy.batchSize(cost);
            if (n > 1) {
                queue.drainTo(batch, n - 1);
                batch.removeIf(r -> r == WAKE);
            }
            long takeNs = System.nanoTime() - t0;
            liveQueueNs += takeNs;
            // A batch counts in the phase of its first request.
            if (latencies.isMeasured(first.intendedSendNs())) {
                queueNs += takeNs;
                batches++;
            }
            for (Request r : batch) {
                execute(r, Search.of(r.puzzle()));
            }
        }
    }

    /** Runs one waiting part, if there is one; returns whether it did. */
    private boolean runPart() {
        SearchPart part = parts.pollFirst();
        if (part == null) {
            return false;
        }
        partsWaiting.decrementAndGet();
        if (part.request().ctx().isSolved()) {
            // Another part already won: nothing to search, so only settle this part.
            part.request().ctx().endPart();
            return true;
        }
        if (latencies.isMeasured(part.request().intendedSendNs())) {
            partsRun++;
        }
        execute(part.request(), Search.of(part.part()));
        return true;
    }

    /** Asks the worker to stop after its current batch or part. */
    void stop() {
        running = false;
    }

    private Request poll() {
        // Idle first, then look for parts; publish() does the opposite (part first, then idle). So either this
        // worker sees the part or the publisher sees this worker: no part is left with everyone asleep.
        idle.incrementAndGet();
        try {
            // A bounded wait, so the worker notices stop() even when the queue stays empty.
            return partsWaiting.get() > 0 ? null : queue.poll(1, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
            return null;
        } finally {
            idle.decrementAndGet();
        }
    }

    /** Makes a part of {@code r} available to every worker and wakes an idle one, if any, to take it. */
    void publish(Request r, Part p) {
        r.ctx().addParts(1);                 // before publishing, so no one can see zero parts too early
        partsWaiting.incrementAndGet();      // also before, so the count never goes below zero
        parts.addFirst(new SearchPart(r, p));
        if (idle.get() > 0) {
            queue.offer(WAKE);               // a full queue has no idle workers, so a refusal loses nothing
        }
    }

    /** Runs one search (a whole request or a part of one) and settles its share of the request. */
    private void execute(Request r, Search search) {
        RequestContext ctx = r.ctx();
        boolean measured = latencies.isMeasured(r.intendedSendNs());
        boolean maySplit = policy.splitBudgetNs(r) != Long.MAX_VALUE;
        long start = System.nanoTime();
        long[] lastSplit = {start};
        SolveControl control = nodes -> {
            if (ctx.isSolved()) {
                return SolveControl.Decision.STOP;
            }
            if (maySplit) {
                // Read at every check, so a G changed by the controller also reaches searches already running.
                long budget = policy.splitBudgetNs(r);
                long now = System.nanoTime();
                // Split only while fewer parts wait than there are workers; more would just queue.
                if (now - lastSplit[0] > budget && partsWaiting.get() < workerCount) {
                    if (ctx.tryReservePart()) {
                        lastSplit[0] = now;
                        return SolveControl.Decision.SPLIT;
                    }
                    // The cap mattered only if it refused a split that would otherwise have happened.
                    if (ctx.markCapped() && measured) {
                        capped++;
                    }
                }
            }
            return SolveControl.Decision.CONTINUE;
        };
        Outcome outcome = search.run(control, p -> {
            publish(r, p);
            if (measured) {
                splits++;
            }
        });
        long end = System.nanoTime();
        liveBusyNs += end - start;
        if (measured) {
            busyNs += end - start;
        }
        cost.add(end - start);   // the policy learns from every phase

        boolean stopped = outcome == Outcome.STOPPED;
        ctx.addWork(search.nodes(), search.guesses(), stopped);
        liveNodes += search.nodes();
        if (stopped) {
            liveWastedNodes += search.nodes();
            if (measured) {
                wastedNodes += search.nodes();
            }
        }
        if (outcome == Outcome.SOLVED && ctx.trySolve(search.solution())) {
            latencies.record(id, r.tag().difficulty(), end - r.intendedSendNs(), measured);
            completed.increment();
        }
        if (ctx.endPart() && !ctx.isSolved()) {
            // Every part ended without a solution: an unsolvable puzzle or a lost branch. Counted in every
            // phase, unlike the other statistics: one error anywhere makes the whole run invalid.
            errors++;
            completed.increment();
        }
    }
}
