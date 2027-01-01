import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/** Bounded buffer (producer-consumer) with FIFO or SFF removal. */
final class BoundedQueue {
    private final Job[] items;
    private final boolean sff;
    private int count, maxCount;
    private long nextSeq;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final Condition notFull = lock.newCondition();

    BoundedQueue(int capacity, boolean sff) {
        this.items = new Job[capacity];
        this.sff = sff;
    }

    void put(Job job) {
        lock.lock();
        try {
            while (count == items.length) notFull.awaitUninterruptibly();
            job.seq = nextSeq++;
            job.enqueuedAt = System.nanoTime();
            items[count++] = job;
            maxCount = Math.max(maxCount, count);
            notEmpty.signal();
        } finally {
            lock.unlock();
        }
    }

    Job take() {
        lock.lock();
        try {
            while (count == 0) notEmpty.awaitUninterruptibly();
            int best = 0;
            for (int i = 1; i < count; i++)
                if (before(items[i], items[best])) best = i;
            Job job = items[best];
            // order inside the array does not matter: seq records arrival
            items[best] = items[--count];
            items[count] = null;
            notFull.signal();
            return job;
        } finally {
            lock.unlock();
        }
    }

    private boolean before(Job a, Job b) {
        if (sff && a.size != b.size) return a.size < b.size;
        return a.seq < b.seq;
    }

    /** {current length, maximum length} */
    int[] lengths() {
        lock.lock();
        try {
            return new int[] {count, maxCount};
        } finally {
            lock.unlock();
        }
    }
}
