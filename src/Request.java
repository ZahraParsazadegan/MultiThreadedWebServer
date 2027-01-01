import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Request line of an HTTP request; path excludes the query string. */
record Request(boolean bad, String method, String path, String query) {
    private static final int MAX_HEADER = 8192;
    private static final long DEADLINE_MS = 2000;
    private static final Request BAD = new Request(true, "", "", "");

    /** Reads the whole header. Returns null if there is nothing to answer. */
    static Request read(Socket socket) {
        byte[] buf = new byte[MAX_HEADER];
        int len = 0;
        long deadline = System.nanoTime() + DEADLINE_MS * 1_000_000;
        try {
            InputStream in = socket.getInputStream();
            while (!complete(buf, len)) {
                if (len == MAX_HEADER) return BAD;
                // one deadline for the whole header, not per read
                long left = (deadline - System.nanoTime()) / 1_000_000;
                if (left <= 0) return null;
                socket.setSoTimeout((int) left);
                int n = in.read(buf, len, MAX_HEADER - len);
                if (n < 0) return null;
                len += n;
            }
        } catch (IOException e) {
            return null;
        }
        return parse(new String(buf, 0, len, StandardCharsets.UTF_8));
    }

    private static boolean complete(byte[] b, int len) {
        for (int i = 1; i < len; i++) {
            if (b[i] != '\n') continue;
            if (b[i - 1] == '\n') return true;
            if (i >= 3 && b[i - 1] == '\r' && b[i - 2] == '\n') return true;
        }
        return false;
    }

    private static Request parse(String header) {
        String[] parts = header.substring(0, header.indexOf('\n')).strip().split(" +");
        if (parts.length != 3 || !parts[1].startsWith("/") || !parts[2].startsWith("HTTP/"))
            return BAD;
        int q = parts[1].indexOf('?');
        String path = q < 0 ? parts[1] : parts[1].substring(0, q);
        String query = q < 0 ? "" : parts[1].substring(q + 1);
        return new Request(false, parts[0], path, query);
    }
}
