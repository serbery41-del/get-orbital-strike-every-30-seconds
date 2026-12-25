package net.donutsmp.core.database;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.donutsmp.core.config.CoreConfig;

/**
 * Minimal Redis pub/sub bridge (raw RESP over a socket, no extra dependency).
 * Publishes economy/marketplace events on channel {@code donutsmp:events} and logs subscribed
 * events from peer servers. Disabled unless redis.enabled is set — single-node servers never touch it.
 */
public final class RedisBridge {
    public static final String CHANNEL = "donutsmp:events";

    private final Logger log;
    private final CoreConfig cfg;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DonutSMP-Redis");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean running;
    private Thread subscribeThread;

    public RedisBridge(Logger log, CoreConfig cfg) {
        this.log = log;
        this.cfg = cfg;
    }

    public boolean enabled() { return cfg.redisEnabled; }

    public void start() {
        if (!cfg.redisEnabled) return;
        running = true;
        subscribeThread = new Thread(this::subscribeLoop, "DonutSMP-Redis-Sub");
        subscribeThread.setDaemon(true);
        subscribeThread.start();
        log.info("Redis bridge enabled (" + cfg.redisHost + ":" + cfg.redisPort + ", channel " + CHANNEL + ")");
    }

    public void publish(String type, String detail) {
        if (!cfg.redisEnabled || !running) return;
        String payload = type + "|" + detail + "|" + System.currentTimeMillis();
        exec.submit(() -> {
            try (Socket socket = connect()) {
                writeResp(socket.getOutputStream(), "PUBLISH", CHANNEL, payload);
                readLine(socket);
            } catch (Exception e) {
                log.log(Level.WARNING, "Redis publish failed: " + e.getMessage());
            }
        });
    }

    private void subscribeLoop() {
        while (running) {
            try (Socket socket = connect()) {
                writeResp(socket.getOutputStream(), "SUBSCRIBE", CHANNEL);
                log.info("Redis subscribed to " + CHANNEL);
                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                while (running) {
                    String payload = readMessagePayload(in);
                    if (payload != null) log.info("[redis] " + payload);
                }
            } catch (Exception e) {
                if (running) {
                    log.warning("Redis subscription lost (" + e.getMessage() + "), retrying in 5s");
                    try { Thread.sleep(5000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
        }
    }

    private Socket connect() throws IOException {
        Socket socket = new Socket(cfg.redisHost, cfg.redisPort);
        socket.setSoTimeout(0);
        if (cfg.redisPass != null && !cfg.redisPass.isEmpty()) {
            writeResp(socket.getOutputStream(), "AUTH", cfg.redisPass);
            readLine(socket);
        }
        return socket;
    }

    private static void writeResp(OutputStream out, String... parts) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append('*').append(parts.length).append("\r\n");
        for (String part : parts) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(bytes.length).append("\r\n");
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            sb.setLength(0);
        }
        out.flush();
    }

    private static String readLine(Socket socket) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.readLine();
        }
    }

    /** Reads one RESP reply; for subscribe messages returns the payload bulk string. */
    private static String readMessagePayload(BufferedInputStream in) throws IOException {
        int first = in.read();
        if (first < 0) throw new IOException("connection closed");
        String header = readRestOfLine(in);
        if (first == '+') return header; // subscribe confirmation
        if (first != '*') return header;
        int count = parseInt(header);
        String payload = null;
        for (int i = 0; i < count; i++) {
            int b = in.read();
            if (b < 0) throw new IOException("connection closed");
            String lenLine = readRestOfLine(in);
            int len = parseInt(lenLine);
            byte[] data = in.readNBytes(len);
            in.readNBytes(2); // CRLF
            if (i == count - 1) payload = new String(data, StandardCharsets.UTF_8);
        }
        return payload;
    }

    private static String readRestOfLine(BufferedInputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int prev = -1;
        int cur;
        while ((cur = in.read()) >= 0) {
            if (prev == '\r' && cur == '\n') break;
            if (prev >= 0) sb.append((char) prev);
            prev = cur;
        }
        return sb.toString();
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    public void shutdown() {
        running = false;
        exec.shutdownNow();
        if (subscribeThread != null) subscribeThread.interrupt();
    }
}
