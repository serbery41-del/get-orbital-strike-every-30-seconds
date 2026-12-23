package dev.clientphone.identity;

/**
 * Persistent local cryptographic identity stored in {@code .minecraft/config/clientphone/identity.json}.
 * Works identically on cracked/offline accounts and premium accounts without Mojang session checks.
 */
public final class IdentityRecord {
    public String friendCode = "";
    public String publicKeyBase64 = "";
    public String privateKeyBase64 = "";
    public String lastKnownIgn = "Player";
    public long createdAtEpochMs = 0L;

    public IdentityRecord() {
    }

    public IdentityRecord(
            String friendCode,
            String publicKeyBase64,
            String privateKeyBase64,
            String lastKnownIgn,
            long createdAtEpochMs
    ) {
        this.friendCode = friendCode;
        this.publicKeyBase64 = publicKeyBase64;
        this.privateKeyBase64 = privateKeyBase64;
        this.lastKnownIgn = lastKnownIgn;
        this.createdAtEpochMs = createdAtEpochMs;
    }

    public boolean isValid() {
        return friendCode != null && !friendCode.isBlank()
                && publicKeyBase64 != null && !publicKeyBase64.isBlank()
                && privateKeyBase64 != null && !privateKeyBase64.isBlank();
    }
}
