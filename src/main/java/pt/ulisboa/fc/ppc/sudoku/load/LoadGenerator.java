package pt.ulisboa.fc.ppc.sudoku.load;

import pt.ulisboa.fc.ppc.sudoku.model.Request;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.locks.LockSupport;

/**
 * Sends a schedule into a queue on time (open loop): each request goes out at its planned instant
 * whether or not the system keeps up, and a full queue drops it instead of blocking.
 * Runs on one thread. {@link #sent} and {@link #dropped} may be read while it runs; {@link #latenessNs}
 * only after that thread has finished.
 */
public final class LoadGenerator implements Runnable {

    // Windows may oversleep park/sleep by up to a timer tick (~15.6 ms), so long waits wake up this early.
    private static final long PARK_MARGIN_NS = 16_000_000;

    private final List<Schedule.Item> items;
    private final BlockingQueue<Request> queue;
    private final long startNs;
    private final long[] latenessNs;
    private volatile boolean stopped;
    // Volatile so the controller can read them live; only the generator thread writes them.
    private volatile int sent;
    private volatile int dropped;

    /** {@code startNs} is the run's start on the {@link System#nanoTime()} clock. */
    public LoadGenerator(List<Schedule.Item> items, BlockingQueue<Request> queue, long startNs) {
        this.items = items;
        this.queue = queue;
        this.startNs = startNs;
        this.latenessNs = new long[items.size()];
    }

    @Override
    public void run() {
        for (int i = 0; i < items.size() && !stopped; i++) {
            Schedule.Item item = items.get(i);
            long due = startNs + item.offsetNs();
            waitUntil(due);
            Request r = Request.of(i, item.puzzle(), due, item.tag());
            latenessNs[i] = System.nanoTime() - due;
            if (queue.offer(r)) {
                sent++;
            } else {
                dropped++;
            }
        }
    }

    /** Asks the generator to stop before the end of the schedule. */
    public void stop() {
        stopped = true;
    }

    public int sent() {
        return sent;
    }

    public int dropped() {
        return dropped;
    }

    /** How late each attempted request was offered, in ns, in send order. */
    public long[] latenessNs() {
        return Arrays.copyOf(latenessNs, sent + dropped);
    }

    private static void waitUntil(long due) {
        long left;
        while ((left = due - System.nanoTime()) > 0) {
            if (left > 2 * PARK_MARGIN_NS) {
                LockSupport.parkNanos(left - PARK_MARGIN_NS);
            } else {
                Thread.onSpinWait();
            }
        }
    }
}
