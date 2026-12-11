package dev.sessionmanager.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.UUID;

/** GET only, no redirects: credentials go to the fixed Minecraft Services host. */
public final class ProfileService {
    public record Profile(String name, UUID id) {}
    public static class Failure extends Exception {
        public Failure(String message) { super(message); }
    }
    private final HttpClient client;
    private final URI endpoint;
    public ProfileService() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build(),
                URI.create("https://api.minecraftservices.com/minecraft/profile"));
    }
    ProfileService(HttpClient client, URI endpoint) { this.client = client; this.endpoint = endpoint; }
    public Profile verify(String token) throws Failure {
        if (token.isBlank() || token.length() > 32767 || token.contains("\r") || token.contains("\n")) throw new Failure("Enter a Minecraft access token.");
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(12))
                .header("Authorization", "Bearer " + token).header("Accept", "application/json").GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401) throw new Failure("Token rejected or expired; update it.");
            if (response.statusCode() == 403) throw new Failure("Minecraft Services refused this token (HTTP 403).");
            if (response.statusCode() != 200) throw new Failure("Minecraft Services returned HTTP " + response.statusCode() + ".");
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            String id = obj.get("id").getAsString();
            String name = obj.get("name").getAsString();
            if (!id.matches("[0-9a-fA-F]{32}") || !name.matches("[A-Za-z0-9_]{1,16}")) throw new IllegalArgumentException();
            String uuid = id.substring(0,8)+"-"+id.substring(8,12)+"-"+id.substring(12,16)+"-"+id.substring(16,20)+"-"+id.substring(20);
            return new Profile(name, UUID.fromString(uuid));
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Failure("Verification interrupted."); }
        catch (IOException e) { throw new Failure("Network error while contacting Minecraft Services."); }
        catch (RuntimeException e) { throw new Failure("Invalid response or token format."); }
    }
}
