package dev.clientphone.identity;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;

/**
 * Manages the local Ed25519 keypair and Friend Code (e.g. {@code JUDE-4829}) stored in
 * {@code .minecraft/config/clientphone/identity.json}.
 *
 * <p>Never contacts {@code sessionserver.mojang.com} or inspects Mojang access tokens, guaranteeing
 * identical operation on offline/cracked launchers and premium accounts.
 */
public final class IdentityManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Identity");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    public static final String AUTH_DOMAIN = "CLIENTPHONE-AUTH-v1";

    private final Path identityFile;
    private volatile IdentityRecord record;
    private volatile PrivateKey privateKey;
    private volatile PublicKey publicKey;

    public IdentityManager(Path configDir) {
        this.identityFile = Objects.requireNonNull(configDir, "configDir").resolve("identity.json");
    }

    public synchronized IdentityRecord loadOrCreate(String currentIgn) {
        String safeIgn = sanitizeIgn(currentIgn);
        if (Files.isRegularFile(identityFile)) {
            try {
                String raw = Files.readString(identityFile, StandardCharsets.UTF_8);
                IdentityRecord loaded = GSON.fromJson(raw, IdentityRecord.class);
                if (loaded != null && loaded.isValid()) {
                    KeyFactory kf = KeyFactory.getInstance("Ed25519");
                    PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(loaded.publicKeyBase64)));
                    PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(loaded.privateKeyBase64)));
                    this.publicKey = pub;
                    this.privateKey = priv;
                    if (!safeIgn.equals(loaded.lastKnownIgn)) {
                        loaded.lastKnownIgn = safeIgn;
                        saveInternal(loaded);
                    }
                    this.record = loaded;
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.warn("Could not load existing identity.json, generating fresh Ed25519 identity", e);
            }
        }
        return regenerate(safeIgn);
    }

    public synchronized IdentityRecord regenerate(String currentIgn) {
        String safeIgn = sanitizeIgn(currentIgn);
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
            KeyPair kp = kpg.generateKeyPair();
            byte[] pubBytes = kp.getPublic().getEncoded();
            byte[] privBytes = kp.getPrivate().getEncoded();

            String pubB64 = Base64.getEncoder().encodeToString(pubBytes);
            String privB64 = Base64.getEncoder().encodeToString(privBytes);
            String friendCode = deriveFriendCode(safeIgn, pubBytes);

            IdentityRecord created = new IdentityRecord(
                    friendCode,
                    pubB64,
                    privB64,
                    safeIgn,
                    System.currentTimeMillis()
            );
            this.publicKey = kp.getPublic();
            this.privateKey = kp.getPrivate();
            this.record = created;
            saveInternal(created);
            LOGGER.info("Initialized ClientPhone Ed25519 identity {} for IGN '{}'", friendCode, safeIgn);
            return created;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Java 25 Ed25519 provider unavailable", e);
        }
    }

    public synchronized void updateCurrentIgn(String currentIgn) {
        if (record == null) {
            loadOrCreate(currentIgn);
            return;
        }
        String safeIgn = sanitizeIgn(currentIgn);
        if (!safeIgn.equals(record.lastKnownIgn)) {
            record.lastKnownIgn = safeIgn;
            saveInternal(record);
        }
    }

    public IdentityRecord getRecord() {
        return record;
    }

    public String getFriendCode() {
        IdentityRecord r = record;
        return r != null ? r.friendCode : "ANON-0000";
    }

    public String getPublicKeyBase64() {
        IdentityRecord r = record;
        return r != null ? r.publicKeyBase64 : "";
    }

    public String getCurrentIgn() {
        IdentityRecord r = record;
        return r != null ? r.lastKnownIgn : "Player";
    }

    /**
     * Signs a relay challenge nonce using the local Ed25519 private key.
     */
    public synchronized String signChallenge(String nonce, String currentIgn, long timestampMs) {
        if (privateKey == null || record == null) {
            loadOrCreate(currentIgn);
        }
        String payload = buildChallengePayload(nonce, record.friendCode, sanitizeIgn(currentIgn), timestampMs);
        return signUtf8(payload);
    }

    public synchronized String signUtf8(String payload) {
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initSign(privateKey);
            sig.update(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to sign payload with Ed25519 key", e);
        }
    }

    public static String buildChallengePayload(String nonce, String friendCode, String ign, long timestampMs) {
        return AUTH_DOMAIN + "|" + nonce + "|" + normalizeFriendCode(friendCode) + "|" + ign + "|" + timestampMs;
    }

    public static boolean verifySignature(String publicKeyBase64, String payload, String signatureBase64) {
        if (publicKeyBase64 == null || payload == null || signatureBase64 == null) {
            return false;
        }
        try {
            KeyFactory kf = KeyFactory.getInstance("Ed25519");
            PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyBase64)));
            Signature sig = Signature.getInstance("Ed25519");
            sig.initVerify(pub);
            sig.update(payload.getBytes(StandardCharsets.UTF_8));
            return sig.verify(Base64.getDecoder().decode(signatureBase64));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Produces a memorable StrengthSMP-style Friend Code like {@code JUDE-4829} derived from the
     * player's IGN letters and the SHA-256 digest of their Ed25519 public key.
     */
    public static String deriveFriendCode(String ign, byte[] publicKeyDer) {
        String lettersOnly = sanitizeIgn(ign).replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        if (lettersOnly.length() < 4) {
            lettersOnly = (lettersOnly + "USER").substring(0, 4);
        } else {
            lettersOnly = lettersOnly.substring(0, 4);
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] hash = sha.digest(publicKeyDer);
            int num = ((hash[0] & 0xFF) << 16 | (hash[1] & 0xFF) << 8 | (hash[2] & 0xFF)) % 10_000;
            return String.format(Locale.ROOT, "%s-%04d", lettersOnly, num);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String normalizeFriendCode(String raw) {
        if (raw == null) return "";
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean looksLikeFriendCode(String query) {
        if (query == null) return false;
        return query.trim().matches("(?i)^[A-Z0-9]{3,6}-[0-9]{4}$");
    }

    public static String sanitizeIgn(String ign) {
        if (ign == null || ign.isBlank()) {
            return "Player";
        }
        String trimmed = ign.trim();
        return trimmed.length() > 32 ? trimmed.substring(0, 32) : trimmed;
    }

    private void saveInternal(IdentityRecord rec) {
        try {
            Files.createDirectories(identityFile.getParent());
            Path tmp = identityFile.resolveSibling("identity.json.tmp");
            Files.writeString(tmp, GSON.toJson(rec), StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(tmp, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            } catch (UnsupportedOperationException ignored) {
                // Windows filesystem
            }
            try {
                Files.move(tmp, identityFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.move(tmp, identityFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Failed to save identity.json", e);
        }
    }
}
