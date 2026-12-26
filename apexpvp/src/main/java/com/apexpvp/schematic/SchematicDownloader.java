package com.apexpvp.schematic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Hardened HTTPS downloader for schematics: host allowlist, private/loopback/link-local address blocking (checked on
 * every redirect hop), size cap enforced while streaming, connect/read timeouts, retries with backoff, and optional
 * SHA-256 verification. Blocking — always call from the schematic executor.
 */
public final class SchematicDownloader {
    public record Result(byte[] data, String finalUrl, String sha256) {}

    private final List<String> allowedHosts;
    private final int maxBytes, retries;
    private final Duration readTimeout;
    private final HttpClient client;

    public SchematicDownloader(List<String> allowedHosts, int maxBytes, int connectTimeoutSeconds, int readTimeoutSeconds, int retries) {
        this.allowedHosts = List.copyOf(allowedHosts);
        this.maxBytes = maxBytes;
        this.retries = retries;
        this.readTimeout = Duration.ofSeconds(readTimeoutSeconds);
        this.client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(connectTimeoutSeconds)).build();
    }

    public static boolean hostAllowed(String host, List<String> allowed) {
        String h = host.toLowerCase(Locale.ROOT);
        for (String a : allowed) {
            String e = a.toLowerCase(Locale.ROOT).trim();
            if (e.startsWith("*.")) { if (h.endsWith(e.substring(1)) && h.length() > e.length() - 1) return true; }
            else if (h.equals(e)) return true;
        }
        return false;
    }

    /** Validates scheme, port, host allowlist and that every resolved address is public. */
    public void checkUrl(URI uri) throws IOException {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) throw new IOException("Only https:// URLs are allowed");
        if (uri.getUserInfo() != null) throw new IOException("URLs with credentials are not allowed");
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IOException("URL has no host");
        if (uri.getPort() != -1 && uri.getPort() != 443) throw new IOException("Only the default HTTPS port is allowed");
        if (!hostAllowed(host, allowedHosts)) throw new IOException("Host " + host + " is not in schematics.allowed-hosts");
        InetAddress[] addresses;
        try { addresses = InetAddress.getAllByName(host); } catch (UnknownHostException e) { throw new IOException("Unknown host " + host); }
        for (InetAddress a : addresses) if (!isPublic(a)) throw new IOException("Host " + host + " resolves to a private address; blocked");
    }

    public static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) return isPublicV4(b);
        if (a instanceof Inet6Address) {
            int first = b[0] & 0xFF;
            if ((first & 0xFE) == 0xFC) return false;                  // fc00::/7 unique local
            if (first == 0xFE && (b[1] & 0xC0) == 0x80) return false;  // fe80::/10
            boolean mapped = true;
            for (int i = 0; i < 10; i++) if (b[i] != 0) { mapped = false; break; }
            if (mapped && ((b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF || (b[10] == 0 && b[11] == 0))) {
                return isPublicV4(new byte[]{b[12], b[13], b[14], b[15]});
            }
            if (first == 0x20 && (b[1] & 0xFF) == 0x01 && b[2] == 0x0d && (b[3] & 0xFF) == 0xb8) return false; // documentation
            if (first == 0x00) return false;
        }
        return true;
    }

    private static boolean isPublicV4(byte[] b) {
        int a0 = b[0] & 0xFF, a1 = b[1] & 0xFF, a2 = b[2] & 0xFF;
        if (a0 == 0 || a0 == 10 || a0 == 127 || a0 >= 224) return false;
        if (a0 == 100 && a1 >= 64 && a1 <= 127) return false;   // CGNAT
        if (a0 == 169 && a1 == 254) return false;
        if (a0 == 172 && a1 >= 16 && a1 <= 31) return false;
        if (a0 == 192 && a1 == 168) return false;
        if (a0 == 192 && a1 == 0 && (a2 == 0 || a2 == 2)) return false;
        if (a0 == 198 && (a1 == 18 || a1 == 19)) return false;
        if (a0 == 198 && a1 == 51 && a2 == 100) return false;
        if (a0 == 203 && a1 == 0 && a2 == 113) return false;
        return true;
    }

    public Result download(String url, String expectedSha256) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= retries; attempt++) {
            try {
                Result r = once(URI.create(url.trim()));
                if (expectedSha256 != null && !expectedSha256.isBlank() && !expectedSha256.equalsIgnoreCase(r.sha256())) {
                    throw new IOException("SHA-256 mismatch: expected " + expectedSha256 + ", got " + r.sha256());
                }
                return r;
            } catch (PermanentFailure e) {
                throw new IOException(e.getMessage());
            } catch (IOException e) {
                last = e;
                if (e.getMessage() != null && e.getMessage().startsWith("SHA-256 mismatch")) throw e;
                if (attempt < retries) {
                    try { Thread.sleep(1000L << (attempt - 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
                }
            } catch (IllegalArgumentException e) {
                throw new IOException("Bad URL: " + e.getMessage());
            }
        }
        throw last == null ? new IOException("Download failed") : last;
    }

    private static final class PermanentFailure extends IOException {
        PermanentFailure(String m) { super(m); }
    }

    private Result once(URI start) throws IOException {
        URI uri = start;
        for (int hop = 0; hop <= 5; hop++) {
            try { checkUrl(uri); } catch (IOException e) { throw new PermanentFailure(e.getMessage()); }
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(readTimeout).header("User-Agent", "ApexPvP-SchematicFetcher/1.0").GET().build();
            HttpResponse<InputStream> resp;
            try {
                resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted");
            }
            int code = resp.statusCode();
            if (code >= 300 && code < 400) {
                resp.body().close();
                String loc = resp.headers().firstValue("location").orElseThrow(() -> new PermanentFailure("Redirect without Location"));
                uri = uri.resolve(loc);
                continue;
            }
            if (code == 429 || code >= 500) { resp.body().close(); throw new IOException("HTTP " + code); }
            if (code != 200) { resp.body().close(); throw new PermanentFailure("HTTP " + code + " from " + uri.getHost()); }
            long declared = resp.headers().firstValueAsLong("content-length").orElse(-1);
            if (declared > maxBytes) { resp.body().close(); throw new PermanentFailure("File is " + declared + " bytes; limit is " + maxBytes); }
            byte[] data;
            try (InputStream in = resp.body()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.max(1024, Math.min(declared, maxBytes)));
                byte[] buf = new byte[16384];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) throw new PermanentFailure("File exceeds the " + maxBytes + " byte limit");
                    out.write(buf, 0, n);
                }
                data = out.toByteArray();
            }
            return new Result(data, uri.toString(), sha256(data));
        }
        throw new PermanentFailure("Too many redirects");
    }

    public static String sha256(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
