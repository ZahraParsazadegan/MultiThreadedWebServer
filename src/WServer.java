import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

/** Entry point: the main thread produces jobs, a fixed set of workers consumes them. */
public final class WServer {
    public static void main(String[] args) {
        String basedir = ".";
        int port = 10000, threads = 1, buffers = 1;
        long cacheKb = 0;
        boolean sff = false;

        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 >= args.length) die("missing value for " + args[i]);
            String value = args[i + 1];
            switch (args[i]) {
                case "-d" -> basedir = value;
                case "-p" -> port = (int) number(value, 1024, 65535, "port must be 1024..65535");
                case "-t" -> threads = (int) number(value, 1, 10000, "threads must be 1..10000");
                case "-b" -> buffers = (int) number(value, 1, 100000, "buffers must be 1..100000");
                case "-c" -> cacheKb = number(value, 0, Long.MAX_VALUE / 1024, "invalid cache size");
                case "-s" -> {
                    if (value.equals("SFF")) sff = true;
                    else if (value.equals("FIFO")) sff = false;
                    else die("policy must be FIFO or SFF");
                }
                default -> die("unknown option " + args[i]);
            }
        }
        if (!new File(basedir).isDirectory()) die("basedir is not a directory");

        BoundedQueue queue = new BoundedQueue(buffers, sff);
        Stats stats = new Stats(threads);
        Handler handler = new Handler(basedir, queue, new LruCache(cacheKb * 1024), stats);

        try (ServerSocket server = new ServerSocket(port, 1024)) {
            for (int i = 0; i < threads; i++) {
                int id = i;
                new Thread(() -> work(id, queue, handler, stats), "worker-" + i).start();
            }
            while (true) {
                Job job = new Job(server.accept());
                if (sff) {
                    job.request = Request.read(job.socket);
                    if (job.request == null) {
                        close(job.socket);
                        continue;
                    }
                    job.size = handler.sizeOf(job.request);
                }
                queue.put(job);
            }
        } catch (IOException e) {
            System.err.println("wserver: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void work(int id, BoundedQueue queue, Handler handler, Stats stats) {
        while (true) {
            Job job = queue.take();
            long waited = System.nanoTime() - job.enqueuedAt;
            try (Socket socket = job.socket) {
                Request request = job.request != null ? job.request : Request.read(socket);
                // connections that never send a request are not counted
                if (request != null) {
                    stats.record(id, waited);
                    handler.serve(socket, request);
                }
            } catch (IOException e) {
                // the client went away; nothing to do
            } catch (RuntimeException | OutOfMemoryError e) {
                System.err.println("wserver: request failed: " + e);   // keep the worker alive
            }
        }
    }

    private static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private static long number(String s, long min, long max, String error) {
        try {
            long v = Long.parseLong(s);
            if (v >= min && v <= max) return v;
        } catch (NumberFormatException e) {
            // reported below
        }
        die(error);
        return 0;
    }

    private static void die(String message) {
        System.err.println("wserver: " + message);
        System.err.println("usage: java -jar wserver.jar [-d basedir] [-p port] [-t threads] "
                + "[-b buffers] [-s FIFO|SFF] [-c cachekb]");
        System.exit(1);
    }
}
