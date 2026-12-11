package com.voidfarlands;

import de.maxhenkel.voicechat.api.*;
import de.maxhenkel.voicechat.api.events.*;
import de.maxhenkel.voicechat.api.opus.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Loaded exclusively by SVC's optional entrypoint; no hard linkage in the main mod. */
public final class InvisibleVoicePlugin implements VoicechatPlugin {
    private final Map<UUID,Session> sessions=new ConcurrentHashMap<>();
    @Override public String getPluginId() { return "voidfarlands"; }
    @Override public void initialize(VoicechatApi api) { VoidFarlands.LOG.info("Simple Voice Chat deep invisible voice integration loaded"); }
    @Override public void registerEvents(EventRegistration events) {
        events.registerEvent(MicrophonePacketEvent.class,this::microphone);
        events.registerEvent(PlayerDisconnectedEvent.class,e -> close(e.getPlayerUuid()));
        events.registerEvent(VoicechatServerStoppedEvent.class,e -> {
            sessions.values().forEach(Session::close); sessions.clear();
        });
    }
    private void close(UUID id) { Session s=sessions.remove(id); if(s!=null) s.close(); }
    private void microphone(MicrophonePacketEvent event) {
        var sender=event.getSenderConnection();
        if(sender==null) return;
        UUID uuid=sender.getPlayer().getUuid();
        byte[] data=event.getPacket().getOpusEncodedData();
        if(data.length==0 || !VoidFarlands.INVISIBLE.contains(uuid)) { close(uuid); return; }
        try {
            Session s=sessions.computeIfAbsent(uuid,key -> new Session(event.getVoicechat()));
            byte[] transformed=s.process(data,VoidFarlands.CONFIG.invisibleVoicePitch);
            if(transformed!=null) event.getPacket().setOpusEncodedData(transformed);
        } catch(RuntimeException | LinkageError ex) {
            // Preserve original audio if native Opus is unavailable. Don't crash the voice server.
            close(uuid);
            VoidFarlands.LOG.debug("Could not transform invisible voice for {}",uuid,ex);
        }
    }
    private static final class Session {
        final OpusDecoder decoder; final OpusEncoder encoder;
        final DeepVoicePitch pitch=new DeepVoicePitch();
        Session(VoicechatApi api) {
            decoder=api.createDecoder();
            try { encoder=api.createEncoder(); }
            catch(RuntimeException | LinkageError e) { decoder.close(); throw e; }
        }
        synchronized byte[] process(byte[] data,double ratio) {
            if(decoder.isClosed() || encoder.isClosed()) return null;
            return encoder.encode(pitch.process(decoder.decode(data),ratio));
        }
        synchronized void close() { if(!decoder.isClosed()) decoder.close(); if(!encoder.isClosed()) encoder.close(); }
    }
}
