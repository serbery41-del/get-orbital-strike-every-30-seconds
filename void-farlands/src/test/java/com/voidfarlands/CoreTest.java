package com.voidfarlands;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
    @Test void voidHitsAreSpacedAndDoNotRepeat() {
        for(int interval:new int[]{2,20,40,200}) {
            java.util.List<Integer> hits=new java.util.ArrayList<>();
            for(int tick=1;tick<500;tick++) if(VoidHitSchedule.shouldHit(tick,interval)) hits.add(tick);
            assertEquals(java.util.List.of(1,interval+1),hits);
        }
    }
    @Test void lookupPreservesCrossfade() {
        for(int i=0;i<100_000;i++) {
            double phase=i/100_000.0;
            assertEquals(0.5-0.5*Math.cos(2*Math.PI*phase),DeepVoicePitch.weight(phase),2e-7);
        }
    }
    @Test void optimizedMatchesOriginalAudio() {
        var original=new LegacyPitchReference();
        var optimized=new DeepVoicePitch();
        var random=new java.util.Random(15);
        for(int frame=0;frame<100;frame++) {
            short[] pcm=new short[960];
            for(int i=0;i<pcm.length;i++) pcm[i]=(short)random.nextInt();
            short[] before=original.process(pcm,0.72),after=optimized.process(pcm,0.72);
            for(int i=0;i<pcm.length;i++) assertTrue(Math.abs(before[i]-after[i])<=1);
        }
    }
    @Test void voiceFrameBenchmark() {
        short[] input=new short[960];
        for(int i=0;i<input.length;i++) input[i]=(short)(12000*Math.sin(i*0.1));
        var original=new LegacyPitchReference();
        var optimized=new DeepVoicePitch();
        for(int i=0;i<2000;i++) { original.process(input,0.72); optimized.process(input,0.72); }
        long start=System.nanoTime();
        for(int i=0;i<10000;i++) original.process(input,0.72);
        long oldTime=System.nanoTime()-start;
        start=System.nanoTime();
        for(int i=0;i<10000;i++) optimized.process(input,0.72);
        long newTime=System.nanoTime()-start;
        System.out.println("DSP_BENCHMARK 10000 frames: original_ns="+oldTime+" optimized_ns="+newTime);
        // Informational, not a flaky wall-clock assertion; native Opus cost is not measured.
    }
    @Test void strictGate() {
        for(int bits=0;bits<16;bits++) {
            assertEquals(bits==15,FarlandsGate.active((bits&1)!=0,(bits&2)!=0,(bits&4)!=0,(bits&8)!=0,12_500_000,0));
        }
        assertFalse(FarlandsGate.far(12_499_999,-12_499_999));
        assertTrue(FarlandsGate.far(-12_500_000,0));
        assertTrue(FarlandsGate.far(0,12_500_000));
        assertTrue(FarlandsGate.far(Long.MIN_VALUE,0));
    }
    @Test void voiceIsLowerAndSameDuration() {
        int n=48000*2; short[] in=new short[n];
        for(int i=0;i<n;i++) in[i]=(short)(12000*Math.sin(2*Math.PI*440*i/48000));
        DeepVoicePitch dsp=new DeepVoicePitch(); short[] out=new short[n];
        for(int i=0;i<n;i+=960) {
            short[] p=java.util.Arrays.copyOfRange(in,i,i+960);
            short[] q=dsp.process(p,0.72);
            assertEquals(960,q.length); System.arraycopy(q,0,out,i,960);
        }
        double best=0; int hz=0;
        for(int f=200;f<=500;f++) {
            double re=0,im=0;
            for(int i=24000;i<48000;i++) { re+=out[i]*Math.cos(2*Math.PI*f*i/48000); im+=out[i]*Math.sin(2*Math.PI*f*i/48000); }
            double power=re*re+im*im;
            if(power>best) { best=power; hz=f; }
        }
        assertTrue(hz>=305 && hz<=330,"Expected ~317Hz, got "+hz);
        assertTrue(best>1e12);
    }
}
