/** Request counters; every method is synchronized on this object. */
final class Stats {
    private final long[] perThread;
    private long total;
    private long waitNanos;

    Stats(int threads) { perThread = new long[threads]; }

    synchronized void record(int worker, long waitedNanos) {
        total++;
        perThread[worker]++;
        waitNanos += waitedNanos;
    }

    synchronized String format(int[] queue, long[] cache) {
        StringBuilder s = new StringBuilder();
        s.append("total_requests: ").append(total).append('\n');
        s.append("queue_length: ").append(queue[0]).append('\n');
        s.append("queue_max_length: ").append(queue[1]).append('\n');
        long avgMicros = total == 0 ? 0 : waitNanos / total / 1000;
        s.append("avg_queue_wait_ms: ").append(avgMicros / 1000.0).append('\n');
        s.append("cache_hits: ").append(cache[0]).append('\n');
        s.append("cache_misses: ").append(cache[1]).append('\n');
        s.append("cache_evictions: ").append(cache[2]).append('\n');
        for (int i = 0; i < perThread.length; i++)
            s.append("thread_").append(i).append("_requests: ").append(perThread[i]).append('\n');
        return s.toString();
    }
}
