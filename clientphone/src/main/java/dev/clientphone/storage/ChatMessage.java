package dev.clientphone.storage;

/**
 * Single persisted chat message inside a 1-on-1 DM or group conversation.
 */
public final class ChatMessage {
    public enum Kind {
        TEXT,
        COORDS,
        IMAGE,
        SYSTEM
    }

    public String messageId = "";
    public String senderCode = "";
    public String senderIgn = "";
    public Kind kind = Kind.TEXT;
    public String text = "";
    public long timestampEpochMs = 0L;

    // Optional coordinate payload
    public int coordX;
    public int coordY;
    public int coordZ;
    public String dimension = "";

    // Optional inline image payload (persisted on disk under config/clientphone/media/<imageId>.jpg)
    public String imageId = "";
    public int imageWidth;
    public int imageHeight;

    public ChatMessage() {
    }

    public static ChatMessage text(String id, String senderCode, String senderIgn, String body, long ts) {
        ChatMessage m = new ChatMessage();
        m.messageId = id;
        m.senderCode = senderCode;
        m.senderIgn = senderIgn;
        m.kind = Kind.TEXT;
        m.text = body;
        m.timestampEpochMs = ts;
        return m;
    }

    public static ChatMessage coords(String id, String senderCode, String senderIgn, int x, int y, int z, String dim, long ts) {
        ChatMessage m = new ChatMessage();
        m.messageId = id;
        m.senderCode = senderCode;
        m.senderIgn = senderIgn;
        m.kind = Kind.COORDS;
        m.coordX = x;
        m.coordY = y;
        m.coordZ = z;
        m.dimension = dim == null ? "minecraft:overworld" : dim;
        m.text = String.format("📍 %d, %d, %d (%s)", x, y, z, shortDimension(m.dimension));
        m.timestampEpochMs = ts;
        return m;
    }

    public static ChatMessage image(String id, String senderCode, String senderIgn, String imageId, int w, int h, String caption, long ts) {
        ChatMessage m = new ChatMessage();
        m.messageId = id;
        m.senderCode = senderCode;
        m.senderIgn = senderIgn;
        m.kind = Kind.IMAGE;
        m.imageId = imageId;
        m.imageWidth = w;
        m.imageHeight = h;
        m.text = (caption == null || caption.isBlank()) ? "📷 Photo" : caption;
        m.timestampEpochMs = ts;
        return m;
    }

    public static ChatMessage system(String id, String text, long ts) {
        ChatMessage m = new ChatMessage();
        m.messageId = id;
        m.kind = Kind.SYSTEM;
        m.text = text;
        m.timestampEpochMs = ts;
        return m;
    }

    public static String shortDimension(String dim) {
        if (dim == null || dim.isBlank()) return "Overworld";
        int colon = dim.indexOf(':');
        String path = colon >= 0 ? dim.substring(colon + 1) : dim;
        return switch (path) {
            case "overworld" -> "Overworld";
            case "the_nether" -> "Nether";
            case "the_end" -> "The End";
            default -> path;
        };
    }
}
