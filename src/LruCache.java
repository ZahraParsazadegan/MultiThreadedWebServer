import java.util.HashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * LRU cache: HashMap + our own doubly linked list.
 * rw        protects the map and membership of the list.
 * listLock  protects the ORDER of the list among concurrent readers.
 * Lock order: rw -> listLock.
 */
final class LruCache {
    private static final class Node {
        final String key;
        final byte[] data;
        Node prev, next;   // head = most recently used

        Node(String key, byte[] data) {
            this.key = key;
            this.data = data;
        }
    }

    private final long capacity;
    private long used;
    private Node head, tail;
    private final HashMap<String, Node> map = new HashMap<>();
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final ReentrantLock listLock = new ReentrantLock();

    private final Object counterLock = new Object();
    private long hits, misses, evictions;

    LruCache(long capacityBytes) { this.capacity = capacityBytes; }

    boolean enabled() { return capacity > 0; }

    long capacity() { return capacity; }

    /** Returns null on a miss. */
    byte[] get(String key) {
        byte[] data = null;
        rw.readLock().lock();
        try {
            Node node = map.get(key);
            if (node != null) {
                data = node.data;
                listLock.lock();
                try {
                    if (node != head) {
                        unlink(node);
                        pushFront(node);
                    }
                } finally {
                    listLock.unlock();
                }
            }
        } finally {
            rw.readLock().unlock();
        }
        synchronized (counterLock) {
            if (data != null) hits++;
            else misses++;
        }
        return data;
    }

    void put(String key, byte[] data) {
        if (data.length > capacity) return;
        long evicted = 0;
        rw.writeLock().lock();
        try {
            if (map.containsKey(key)) return;   // another worker was first
            while (used + data.length > capacity) {
                Node victim = tail;
                unlink(victim);
                map.remove(victim.key);
                used -= victim.data.length;
                evicted++;
            }
            Node node = new Node(key, data);
            map.put(key, node);
            pushFront(node);
            used += data.length;
        } finally {
            rw.writeLock().unlock();
        }
        synchronized (counterLock) {
            evictions += evicted;
        }
    }

    /** {hits, misses, evictions} */
    long[] counters() {
        synchronized (counterLock) {
            return new long[] {hits, misses, evictions};
        }
    }

    private void unlink(Node n) {
        if (n.prev != null) n.prev.next = n.next; else head = n.next;
        if (n.next != null) n.next.prev = n.prev; else tail = n.prev;
    }

    private void pushFront(Node n) {
        n.prev = null;
        n.next = head;
        if (head != null) head.prev = n; else tail = n;
        head = n;
    }
}
