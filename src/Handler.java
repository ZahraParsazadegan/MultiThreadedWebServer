import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Routes a request and writes the response. */
final class Handler {
    private final String root;
    private final BoundedQueue queue;
    private final LruCache cache;
    private final Stats stats;

    Handler(String root, BoundedQueue queue, LruCache cache, Stats stats) {
        this.root = root;
        this.queue = queue;
        this.cache = cache;
        this.stats = stats;
    }

    /** SFF key. Special paths and errors count as zero. */
    long sizeOf(Request r) {
        if (r.bad() || !r.method().equals("GET") || r.path().contains("..")
                || r.path().equals("/stats") || r.path().equals("/spin"))
            return 0;
        File f = new File(root, r.path());
        return f.isFile() ? f.length() : 0;
    }

    void serve(Socket socket, Request r) throws IOException {
        OutputStream out = socket.getOutputStream();
        if (r.bad()) {
            text(out, 400, "bad request\n");
            drain(socket);
        } else if (!r.method().equals("GET")) {
            text(out, 501, "not implemented\n");
            drain(socket);
        } else if (r.path().contains("..")) {       // before any file lookup
            text(out, 403, "forbidden\n");
        } else if (r.path().equals("/stats")) {
            text(out, 200, stats.format(queue.lengths(), cache.counters()));
        } else if (r.path().equals("/spin")) {
            spin(out, r.query());
        } else {
            file(out, r.path());
        }
    }

    private void spin(OutputStream out, String query) throws IOException {
        int ms = -1;
        if (query.startsWith("ms=")) {
            String value = query.substring(3).split("&", 2)[0];
            if (value.matches("[0-9]+")) {
                try {
                    ms = Integer.parseInt(value);
                } catch (NumberFormatException tooBig) {
                    ms = -1;
                }
            }
        }
        if (ms < 0) {
            text(out, 400, "invalid ms\n");
            return;
        }
        try {
            Thread.sleep(ms);   // simulates a long request, not a polling loop
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        text(out, 200, "done\n");
    }

    private void file(OutputStream out, String path) throws IOException {
        File f = new File(root, path);
        if (!f.isFile()) {
            text(out, 404, "not found\n");
            return;
        }
        String type = contentType(path);
        if (cache.enabled()) {
            byte[] cached = cache.get(path);
            if (cached != null) {
                // no lock held while sending; the GC keeps evicted data alive
                header(out, 200, type, cached.length);
                out.write(cached);
                return;
            }
        }

        InputStream in;
        try {
            in = new FileInputStream(f);
        } catch (IOException e) {
            text(out, 404, "not found\n");
            return;
        }
        try (in) {
            long size = f.length();
            if (cache.enabled() && size <= cache.capacity() && size < Integer.MAX_VALUE - 8) {
                byte[] data = in.readNBytes((int) size);
                if (data.length != size) {      // file changed while reading
                    text(out, 500, "read error\n");
                    return;
                }
                header(out, 200, type, size);
                try {
                    out.write(data);
                } finally {
                    cache.put(path, data);      // even if this client went away
                }
            } else {
                header(out, 200, type, size);
                byte[] buf = new byte[65536];
                long left = size;
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(left, buf.length));
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    left -= n;
                }
            }
        }
    }

    private static String contentType(String path) {
        String ext = path.substring(path.lastIndexOf('.') + 1);
        return switch (ext) {
            case "html" -> "text/html";
            case "txt" -> "text/plain";
            case "css" -> "text/css";
            case "js" -> "text/javascript";
            case "png" -> "image/png";
            case "jpg" -> "image/jpeg";
            default -> "application/octet-stream";
        };
    }

    private static void header(OutputStream out, int status, String type, long length)
            throws IOException {
        String reason = switch (status) {
            case 200 -> "OK";
            case 400 -> "Bad Request";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 501 -> "Not Implemented";
            default -> "Internal Server Error";
        };
        String h = "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + length + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
    }

    private static void text(OutputStream out, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        header(out, status, "text/plain; charset=utf-8", bytes.length);
        out.write(bytes);
    }

    /** Consumes an unread body so that close() does not reset the connection. */
    private static void drain(Socket socket) throws IOException {
        socket.shutdownOutput();
        long deadline = System.nanoTime() + 500_000_000L;
        byte[] junk = new byte[4096];
        InputStream in = socket.getInputStream();
        long left;
        while ((left = (deadline - System.nanoTime()) / 1_000_000) > 0) {
            socket.setSoTimeout((int) left);
            if (in.read(junk) < 0) break;
        }
    }
}
