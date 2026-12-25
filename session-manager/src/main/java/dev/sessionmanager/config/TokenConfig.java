package dev.sessionmanager.config;

public record TokenConfig(String accessToken, String refreshToken) {
    public TokenConfig {
        accessToken = accessToken == null ? "" : accessToken.trim();
        refreshToken = refreshToken == null ? "" : refreshToken.trim();
        if (accessToken.length() > 32767 || refreshToken.length() > 32767
                || accessToken.contains("\n") || accessToken.contains("\r")
                || refreshToken.contains("\n") || refreshToken.contains("\r")) {
            throw new IllegalArgumentException("Invalid token format");
        }
    }
}
