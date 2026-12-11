package dev.clientphone;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.clientphone.config.PhoneConfigManager;
import dev.clientphone.identity.IdentityManager;
import dev.clientphone.identity.IdentityRecord;
import dev.clientphone.storage.ChatMessage;
import dev.clientphone.storage.ChatStorageManager;
import dev.clientphone.storage.Contact;
import dev.clientphone.storage.ContactManager;
import dev.clientphone.storage.Conversation;
import dev.clientphone.voice.OpusRelayAudioEngine;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class ClientPhoneCoreTest {

    @Test
    void ed25519IdentityPersistsAndVerifiesChallenge(@TempDir Path tempDir) {
        IdentityManager mgr = new IdentityManager(tempDir);
        IdentityRecord created = mgr.loadOrCreate("JudeLow");

        assertTrue(created.friendCode.startsWith("JUDE-"), "Expected JUDE-XXXX friend code, got " + created.friendCode);
        assertTrue(IdentityManager.looksLikeFriendCode(created.friendCode));

        long ts = 1_765_000_000_000L;
        String nonce = "nonce_abc123";
        String sig = mgr.signChallenge(nonce, "JudeLow", ts);
        String payload = IdentityManager.buildChallengePayload(nonce, created.friendCode, "JudeLow", ts);

        assertTrue(IdentityManager.verifySignature(created.publicKeyBase64, payload, sig));
        assertFalse(IdentityManager.verifySignature(created.publicKeyBase64, payload + "_tampered", sig));

        // Reload from disk and ensure Friend Code and keys remain stable across offline IGN changes
        IdentityManager reloadedMgr = new IdentityManager(tempDir);
        IdentityRecord reloaded = reloadedMgr.loadOrCreate("CrackedAltName");
        assertEquals(created.friendCode, reloaded.friendCode);
        assertEquals("CrackedAltName", reloaded.lastKnownIgn);
    }

    @Test
    void concentusOpusEncodesAndDecodes20msVoipFrame() throws Exception {
        OpusEncoder encoder = OpusRelayAudioEngine.createVoipEncoder();
        OpusDecoder decoder = OpusRelayAudioEngine.createVoipDecoder();

        short[] pcmIn = new short[OpusRelayAudioEngine.FRAME_SAMPLES];
        byte[] packet = new byte[OpusRelayAudioEngine.MAX_OPUS_BYTES];
        short[] pcmOut = new short[OpusRelayAudioEngine.FRAME_SAMPLES];

        // Warm up 3 frames + verify reconstructed energy on 4th frame
        int lastLen = 0;
        double decodedRms = 0.0;
        for (int f = 0; f < 4; f++) {
            for (int i = 0; i < pcmIn.length; i++) {
                double t = (f * pcmIn.length + i) / (double) OpusRelayAudioEngine.SAMPLE_RATE;
                pcmIn[i] = (short) Math.round(10_000.0 * Math.sin(2.0 * Math.PI * 440.0 * t));
            }
            lastLen = encoder.encode(pcmIn, 0, pcmIn.length, packet, 0, packet.length);
            assertTrue(lastLen > 0 && lastLen < 200, "Unexpected Opus packet size: " + lastLen);

            int samples = decoder.decode(packet, 0, lastLen, pcmOut, 0, pcmOut.length, false);
            assertEquals(OpusRelayAudioEngine.FRAME_SAMPLES, samples);
        }

        double sumSq = 0.0;
        for (short s : pcmOut) {
            sumSq += (double) s * s;
        }
        decodedRms = Math.sqrt(sumSq / pcmOut.length);
        assertTrue(decodedRms > 1_500.0, "Decoded Opus RMS too low: " + decodedRms);
    }

    @Test
    void contactsTabListSuggestionsAndBlockListWork(@TempDir Path tempDir) {
        ContactManager cm = new ContactManager(tempDir);
        cm.load();

        UUID alexUuid = UUID.randomUUID();
        cm.updateTabListSnapshot(Map.of(
                "JudeLow", UUID.randomUUID(),
                "AlexBuilder", alexUuid,
                "StrengthKing", UUID.randomUUID()
        ), "JudeLow");

        List<String> suggestions = cm.getTabListSuggestions("al", "JudeLow");
        assertEquals(List.of("AlexBuilder"), suggestions);

        Contact added = cm.addOrUpdate("ALEX-4829", "AlexBuilder", "Alex");
        assertNotNull(added);
        assertEquals(alexUuid, cm.resolveMcUuid("ALEX-4829"));

        assertFalse(cm.isBlocked("ALEX-4829", "AlexBuilder"));
        cm.block("ALEX-4829");
        assertTrue(cm.isBlocked("ALEX-4829", "OtherIgn"));
        assertTrue(cm.isBlocked("", "AlexBuilder"));

        cm.unblock("ALEX-4829");
        assertFalse(cm.isBlocked("ALEX-4829", "AlexBuilder"));
    }

    @Test
    void chatStoragePersistsDmsGroupsAndCoords(@TempDir Path tempDir) {
        ChatStorageManager storage = new ChatStorageManager(tempDir);
        storage.loadAll();

        Conversation dm = storage.getOrCreateDm("JUDE-1111", "ALEX-2222", "Alex");
        ChatMessage coords = ChatMessage.coords("msg_1", "ALEX-2222", "Alex", 120, 64, -450, "minecraft:the_nether", 1_000L);
        assertTrue(storage.appendMessage(dm.conversationId, coords, true));
        assertFalse(storage.appendMessage(dm.conversationId, coords, true)); // duplicate rejected
        assertEquals(1, storage.getTotalUnreadCount());
        assertTrue(coords.text.contains("Nether"));

        storage.markRead(dm.conversationId);
        assertEquals(0, storage.getTotalUnreadCount());
        storage.shutdown();

        ChatStorageManager reloaded = new ChatStorageManager(tempDir);
        reloaded.loadAll();
        Conversation loadedDm = reloaded.getConversation(dm.conversationId);
        assertNotNull(loadedDm);
        assertEquals(1, loadedDm.messages.size());
        assertEquals(-450, loadedDm.messages.get(0).coordZ);
        reloaded.shutdown();
    }

    @Test
    void configRoundtripsPerCallerVolume(@TempDir Path tempDir) {
        PhoneConfigManager cfgMgr = new PhoneConfigManager(tempDir);
        cfgMgr.load();
        cfgMgr.get().setCallerVolume("alex-2222", 1.65f);
        cfgMgr.get().doNotDisturb = true;
        cfgMgr.save();

        PhoneConfigManager reloaded = new PhoneConfigManager(tempDir);
        reloaded.load();
        assertTrue(reloaded.get().doNotDisturb);
        assertEquals(1.65f, reloaded.get().getCallerVolume("ALEX-2222"), 0.001f);
    }

    @Test
    void minecraft26_2UnobfuscatedTargetsExist() throws Exception {
        assertNotNull(Screen.class.getMethod("extractRenderState", GuiGraphicsExtractor.class, int.class, int.class, float.class));
        assertNotNull(Screenshot.class.getMethod("takeScreenshot", RenderTarget.class, Consumer.class));
        assertNotNull(ClientLevel.class.getMethod("getDefaultClockTime"));
    }
}
