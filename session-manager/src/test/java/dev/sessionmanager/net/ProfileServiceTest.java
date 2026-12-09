package dev.sessionmanager.net;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class ProfileServiceTest {
    @Test void verifiesAndDistinguishesExpiredAndOtherErrors() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var header = new AtomicReference<String>();
        server.createContext("/", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization"); header.set(auth);
            int code = auth.equals("Bearer valid") ? 200 : auth.equals("Bearer expired") ? 401 : 503;
            byte[] body = (code == 200 ? "{\"name\":\"Player_1\",\"id\":\"986dec87b7ec47ff89ff033fdb95c4b5\"}" : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, body.length); exchange.getResponseBody().write(body); exchange.close();
        });
        server.start();
        try {
            var service = new ProfileService(HttpClient.newHttpClient(), URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"));
            assertEquals("Player_1", service.verify("valid").name());
            assertEquals("Bearer valid", header.get());
            assertTrue(assertThrows(ProfileService.Failure.class, () -> service.verify("expired")).getMessage().contains("expired"));
            assertTrue(assertThrows(ProfileService.Failure.class, () -> service.verify("other")).getMessage().contains("503"));
        } finally { server.stop(0); }
    }
}
