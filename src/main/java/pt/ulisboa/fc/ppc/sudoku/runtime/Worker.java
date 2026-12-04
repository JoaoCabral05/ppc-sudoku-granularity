package pt.ulisboa.fc.ppc.sudoku.runtime;

import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.model.RequestContext;
import pt.ulisboa.fc.ppc.sudoku.policy.CostEstimate;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.solver.SolveControl;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Outcome;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Search;

import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * One worker thread. Takes split parts first; otherwise takes a batch of new requests sized by the
 * policy. A search that runs longer than the policy's budget hands its shallowest branches to the parts
 * queue while other workers are free to take them and the request is below its part limit. Statistics
 * count only measured-phase requests (see {@link LatencyRecorder#isMeasured}); they are written only by
 * this thread, so read them after it has finished.
 */
final class Worker implements Runnable {

    private final int id;
    private final BlockingQueue<Request> queue;
    private final Deque<SearchPart> parts;
    private final AtomicInteger partsWaiting;
    private final int workerCount;
    private final Policy policy;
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

    Worker(int id, BlockingQueue<Request> queue, Deque<SearchPart> parts, AtomicInteger partsWaiting, int workerCount,
           Policy policy, LatencyRecorder latencies, LongAdder completed) {
        this.id = id;
        this.queue = queue;
        this.parts = parts;
        this.partsWaiting = partsWaiting;
        this.workerCount = workerCount;
        this.policy = policy;
        this.latencies = latencies;
        this.completed = completed;
    }

    @Override
    public void run() {
        while (running) {
            SearchPart part = parts.pollFirst();
            if (part != null) {
                partsWaiting.decrementAndGet();
                if (latencies.isMeasured(part.request().intendedSendNs())) {
                    partsRun++;
                }
                execute(part.request(), Search.of(part.part()));
                continue;
            }
            long t0 = System.nanoTime();
            Request first = queue.poll();
            if (first == null) {
                first = poll();
                if (first == null) {
                    continue;
                }
                // The wait for work is idle time, not the cost of taking work from the queue.
                t0 = System.nanoTime();
            }
            batch.clear();
            batch.add(first);
            int n = policy.batchSize(cost);
            if (n > 1) {
                queue.drainTo(batch, n - 1);
            }
            // A batch counts in the phase of its first request.
            if (latencies.isMeasured(first.intendedSendNs())) {
                queueNs += System.nanoTime() - t0;
                batches++;
            }
            for (Request r : batch) {
                execute(r, Search.of(r.puzzle()));
            }
        }
    }

    /** Asks the worker to stop after its current batch or part. */
    void stop() {
        running = false;
    }

    private Request poll() {
        try {
            // A bounded wait, so the worker notices stop() and new parts even when the queue stays empty.
            return queue.poll(1, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
            return null;
        }
    }

    /** Runs one search (a whole request or a part of one) and settles its share of the request. */
    private void execute(Request r, Search search) {
        RequestContext ctx = r.ctx();
        boolean measured = latencies.isMeasured(r.intendedSendNs());
        long budget = policy.splitBudgetNs(r);
        long start = System.nanoTime();
        long[] lastSplit = {start};
        SolveControl control = nodes -> {
            if (ctx.isSolved()) {
                return SolveControl.Decision.STOP;
            }
            if (budget != Long.MAX_VALUE) {
                long now = System.nanoTime();
                // Split only if someone could take the part: at high load a split is pure overhead.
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
            ctx.addParts(1);                 // before publishing, so no one can see zero parts too early
            parts.addFirst(new SearchPart(r, p));
            partsWaiting.incrementAndGet();
            if (measured) {
                splits++;
            }
        });
        long end = System.nanoTime();
        if (measured) {
            busyNs += end - start;
        }
        cost.add(end - start);   // the policy learns from every phase

        boolean stopped = outcome == Outcome.STOPPED;
        ctx.addWork(search.nodes(), search.guesses(), stopped);
        if (stopped && measured) {
            wastedNodes += search.nodes();
        }
        if (outcome == Outcome.SOLVED && ctx.trySolve(search.solution())) {
            latencies.record(id, r.tag().difficulty(), end - r.intendedSendNs(), measured);
            completed.increment();
        }
        if (ctx.endPart() && !ctx.isSolved()) {
            // Every part ended without a solution: an unsolvable puzzle or a lost branch.
            errors++;
            completed.increment();
        }
    }
}
