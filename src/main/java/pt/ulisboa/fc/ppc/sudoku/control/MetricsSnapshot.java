package pt.ulisboa.fc.ppc.sudoku.control;

/**
 * What the controller saw in one window, as given to the policy. Holds no difficulty classes: the
 * manager must not know them, so the latency is over all requests that completed in the window.
 *
 * @param tNs            end of the window, since the start of the run
 * @param windowNs       length of the window
 * @param completed      requests that completed in the window
 * @param p99Ns          99th percentile latency of those requests; 0 if none completed
 * @param queueLength    requests waiting in the submission queue at the end of the window
 * @param queueCapacity  capacity of the submission queue
 * @param dropped        requests dropped because the queue was full, during the window
 * @param partsWaiting   split parts waiting at the end of the window
 */
public record MetricsSnapshot(long tNs, long windowNs, long completed, long p99Ns, int queueLength,
                              int queueCapacity, long dropped, int partsWaiting) {
}
