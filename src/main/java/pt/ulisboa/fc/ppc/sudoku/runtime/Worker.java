package pt.ulisboa.fc.ppc.sudoku.runtime;

import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.policy.CostEstimate;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.solver.SolveResult;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/**
 * One worker thread: takes a batch of requests sized by the policy, solves them in order and records
 * each latency. Its statistics are written only by its own thread; read them after it has finished.
 */
final class Worker implements Runnable {

    private final int id;
    private final BlockingQueue<Request> queue;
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

    Worker(int id, BlockingQueue<Request> queue, Policy policy, LatencyRecorder latencies, LongAdder completed) {
        this.id = id;
        this.queue = queue;
        this.policy = policy;
        this.latencies = latencies;
        this.completed = completed;
    }

    @Override
    public void run() {
        while (running) {
            long t0 = System.nanoTime();
            Request first = poll();
            if (first == null) {
                continue;
            }
            batch.clear();
            batch.add(first);
            int n = policy.batchSize(cost);
            if (n > 1) {
                queue.drainTo(batch, n - 1);
            }
            queueNs += System.nanoTime() - t0;
            batches++;
            for (Request r : batch) {
                solve(r);
            }
        }
    }

    /** Asks the worker to stop after its current batch. */
    void stop() {
        running = false;
    }

    private Request poll() {
        try {
            // A bounded wait, so the worker notices stop() even when the queue stays empty.
            return queue.poll(1, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
            return null;
        }
    }

    private void solve(Request r) {
        long start = System.nanoTime();
        SolveResult result = Solver.solve(r.puzzle());
        long end = System.nanoTime();
        busyNs += end - start;
        cost.add(end - start);
        if (!result.solved()) {
            errors++;
        } else {
            r.ctx().addWork(result.nodes(), result.guesses(), false);
            if (r.ctx().trySolve(result.solution())) {
                latencies.record(id, r.tag().difficulty(), end - r.intendedSendNs());
            }
        }
        r.ctx().endPart();
        completed.increment();
    }
}
