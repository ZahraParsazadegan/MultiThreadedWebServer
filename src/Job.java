import java.net.Socket;

/** One accepted connection waiting in the bounded buffer. */
final class Job {
    final Socket socket;
    Request request;   // already read by the main thread (SFF), otherwise null
    long size;         // SFF key
    long seq;          // arrival order, set by the queue
    long enqueuedAt;   // System.nanoTime(), set by the queue

    Job(Socket socket) { this.socket = socket; }
}
