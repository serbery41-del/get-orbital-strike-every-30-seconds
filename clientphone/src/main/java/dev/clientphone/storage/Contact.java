package dev.clientphone.storage;

/**
 * Represents a saved phone contact paired by Friend Code and/or IGN.
 */
public final class Contact {
    public String friendCode = "";
    public String ign = "";
    public String displayName = "";
    public String publicKeyBase64 = "";
    public String mcUuid = "";
    public long addedAtEpochMs = 0L;

    // Transient live presence fields updated by the relay and server tab-list
    public transient volatile boolean online = false;
    public transient volatile String serverStatus = "Offline";
    public transient volatile boolean onSameServer = false;

    public Contact() {
    }

    public Contact(String friendCode, String ign, String displayName) {
        this.friendCode = friendCode == null ? "" : friendCode.trim().toUpperCase();
        this.ign = ign == null ? "" : ign.trim();
        this.displayName = (displayName == null || displayName.isBlank())
                ? (!this.ign.isEmpty() ? this.ign : this.friendCode)
                : displayName.trim();
        this.addedAtEpochMs = System.currentTimeMillis();
    }

    public String bestTitle() {
        if (displayName != null && !displayName.isBlank()) return displayName;
        if (ign != null && !ign.isBlank()) return ign;
        return friendCode;
    }

    public String keyId() {
        if (friendCode != null && !friendCode.isBlank()) {
            return friendCode.toUpperCase();
        }
        return "IGN:" + (ign == null ? "UNKNOWN" : ign.toLowerCase());
    }
}
