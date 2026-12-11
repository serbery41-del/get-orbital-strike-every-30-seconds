package com.voidfarlands;

import de.maxhenkel.voicechat.api.*;
import de.maxhenkel.voicechat.api.events.*;
import de.maxhenkel.voicechat.api.opus.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/** Loaded exclusively by SVC's optional entrypoint; no hard linkage in the main mod. */
public final class InvisibleVoicePlugin implements VoicechatPlugin {
    private final Map<UUID,Session> sessions=new ConcurrentHashMap<>();
    @Override public String getPluginId() { return "voidfarlands"; }
    @Override public void initialize(VoicechatApi api) {
        VoidFarlands.LOG.info("Simple Voice Chat deep invisible voice integration loaded");
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount()%200!=0) return;
            long cutoff=System.nanoTime()-30_000_000_000L;
            sessions.forEach((id,session) -> {
                if ((!VoidFarlands.INVISIBLE.contains(id) || session.lastUsed<cutoff) && sessions.remove(id,session)) session.close();
            });
            failures.entrySet().removeIf(e -> e.getValue()<System.nanoTime());
        });
    }
    private final Map<UUID,Long> failures=new ConcurrentHashMap<>();
    @Override public void registerEvents(EventRegistration events) {
        events.registerEvent(MicrophonePacketEvent.class,this::microphone);
        events.registerEvent(PlayerDisconnectedEvent.class,e -> { close(e.getPlayerUuid()); failures.remove(e.getPlayerUuid()); });
        events.registerEvent(VoicechatServerStoppedEvent.class,e -> {
            sessions.values().forEach(Session::close); sessions.clear(); failures.clear();
        });
    }
    private void close(UUID id) { Session s=sessions.remove(id); if(s!=null) s.close(); }
    private void microphone(MicrophonePacketEvent event) {
        var sender=event.getSenderConnection();
        if(sender==null) return;
        UUID uuid=sender.getPlayer().getUuid();
        byte[] data=event.getPacket().getOpusEncodedData();
        if (!VoidFarlands.INVISIBLE.contains(uuid)) { close(uuid); return; }
        // Silence/end markers are frequent. Keep codecs warm instead of recreating native
        // encoders on every sentence; state is reset before the next stream.
        if (data.length==0) { Session s=sessions.get(uuid); if(s!=null) s.endStream(); return; }
        if (failures.getOrDefault(uuid,0L)>System.nanoTime()) return;
        try {
            Session s=sessions.computeIfAbsent(uuid,key -> new Session(event.getVoicechat()));
            byte[] transformed=s.process(data,VoidFarlands.CONFIG.invisibleVoicePitch);
            if(transformed!=null) event.getPacket().setOpusEncodedData(transformed);
        } catch(RuntimeException | LinkageError ex) {
            // Preserve original audio if native Opus is unavailable. Don't crash the voice server.
            close(uuid);
            failures.put(uuid,System.nanoTime()+10_000_000_000L);
            VoidFarlands.LOG.debug("Could not transform invisible voice for {}",uuid,ex);
        }
    }
    private static final class Session {
        final OpusDecoder decoder; final OpusEncoder encoder;
        DeepVoicePitch pitch=new DeepVoicePitch();
        volatile long lastUsed=System.nanoTime();
        private boolean reset;
        Session(VoicechatApi api) {
            decoder=api.createDecoder();
            try { encoder=api.createEncoder(); }
            catch(RuntimeException | LinkageError e) { decoder.close(); throw e; }
        }
        synchronized byte[] process(byte[] data,double ratio) {
            if(decoder.isClosed() || encoder.isClosed()) return null;
            lastUsed=System.nanoTime();
            if(reset) { decoder.resetState(); encoder.resetState(); pitch=new DeepVoicePitch(); reset=false; }
            return encoder.encode(pitch.process(decoder.decode(data),ratio));
        }
        synchronized void endStream() { reset=true; }
        synchronized void close() { if(!decoder.isClosed()) decoder.close(); if(!encoder.isClosed()) encoder.close(); }
    }
}
