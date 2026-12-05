package pt.ulisboa.fc.ppc.sudoku.runtime;

import pt.ulisboa.fc.ppc.sudoku.metrics.LatencyRecorder;
import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.policy.Policy;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Part;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;

/**
 * The worker pool: one bounded submission queue, one queue of split parts, and N worker threads that
 * share one policy.
 * Lifecycle: {@link #start}, feed {@link #queue()}, {@link #awaitCompleted}, {@link #shutdown}.
 * Totals are valid only after {@link #shutdown}.
 */
public final class Engine {

    private final BlockingQueue<Request> queue;
    private final ConcurrentLinkedDeque<SearchPart> parts = new ConcurrentLinkedDeque<>();
    // Kept apart because ConcurrentLinkedDeque.size() walks the whole deque.
    private final AtomicInteger partsWaiting = new AtomicInteger();
    private final LatencyRecorder latencies;
    private final LongAdder completed = new LongAdder();
    private final List<Worker> workers = new ArrayList<>();
    private final List<Thread> threads = new ArrayList<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    /**
     * Work done so far by all workers, in every phase. Readable during the run; the fields are read one
     * after the other, so they may be a few searches apart.
     */
    public record Work(long busyNs, long queueNs, long nodes, long wastedNodes) {}

    public Engine(int workerCount, int queueCapacity, Policy policy) {
        this(workerCount, queueCapacity, policy, PartOrder.PARTS_FIRST);
    }

    public Engine(int workerCount, int queueCapacity, Policy policy, PartOrder order) {
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
        this.latencies = new LatencyRecorder(workerCount);
        for (int i = 0; i < workerCount; i++) {
            workers.add(new Worker(i, queue, parts, partsWaiting, workerCount, policy, order, latencies, completed));
        }
    }

    /** Queues a part of {@code r} as a split would; for tests that need a part waiting before the workers start. */
    void addPart(Request r, Part p) {
        r.ctx().addParts(1);
        parts.addFirst(new SearchPart(r, p));
        partsWaiting.incrementAndGet();
    }

    public void start() {
        for (int i = 0; i < workers.size(); i++) {
            threads.add(Thread.ofPlatform().name("worker-" + i)
                    .uncaughtExceptionHandler((t, ex) -> failure.compareAndSet(null, ex))
                    .start(workers.get(i)));
        }
    }

    public BlockingQueue<Request> queue() {
        return queue;
    }

    public LatencyRecorder latencies() {
        return latencies;
    }

    /** Work done so far; see {@link Work}. */
    public Work work() {
        long busy = 0, queue = 0, nodes = 0, wasted = 0;
        for (Worker w : workers) {
            busy += w.liveBusyNs;
            queue += w.liveQueueNs;
            nodes += w.liveNodes;
            wasted += w.liveWastedNodes;
        }
        return new Work(busy, queue, nodes, wasted);
    }

    /** Split parts waiting to be taken. */
    public int partsWaiting() {
        return partsWaiting.get();
    }

    /** Requests finished so far: solved, or ended with every part exhausted (an error). */
    public long completed() {
        return completed.sum();
    }

    /**
     * Waits until {@code expected} requests have finished; returns false if the timeout passes first.
     *
     * @throws IllegalStateException if a worker died: its requests would never finish, and the run is invalid
     */
    public boolean awaitCompleted(long expected, long timeoutNs) throws InterruptedException {
        long deadline = System.nanoTime() + timeoutNs;
        while (completed.sum() < expected) {
            throwIfAWorkerFailed();
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.sleep(1);
        }
        return true;
    }

    /**
     * Stops the workers after their current batch and waits for them.
     *
     * @throws IllegalStateException if a worker died at any point of the run, even after the expected
     *                               requests had finished: the run is invalid
     */
    public void shutdown() throws InterruptedException {
        workers.forEach(Worker::stop);
        for (Thread t : threads) {
            t.join();
        }
        // Only after every join is the answer final: no worker is left that could still fail.
        throwIfAWorkerFailed();
    }

    private void throwIfAWorkerFailed() {
        Throwable cause = failure.get();
        if (cause != null) {
            throw new IllegalStateException("A worker failed; the run is invalid", cause);
        }
    }

    public long batches() {
        return workers.stream().mapToLong(w -> w.batches).sum();
    }

    public long busyNs() {
        return workers.stream().mapToLong(w -> w.busyNs).sum();
    }

    public long queueNs() {
        return workers.stream().mapToLong(w -> w.queueNs).sum();
    }

    public long errors() {
        return workers.stream().mapToLong(w -> w.errors).sum();
    }

    public long splits() {
        return workers.stream().mapToLong(w -> w.splits).sum();
    }

    public long partsRun() {
        return workers.stream().mapToLong(w -> w.partsRun).sum();
    }

    /** Requests that wanted another split after reaching the part cap. */
    public long capped() {
        return workers.stream().mapToLong(w -> w.capped).sum();
    }

    public long wastedNodes() {
        return workers.stream().mapToLong(w -> w.wastedNodes).sum();
    }
}
