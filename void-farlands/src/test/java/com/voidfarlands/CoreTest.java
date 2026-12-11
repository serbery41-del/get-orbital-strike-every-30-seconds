package com.voidfarlands;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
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
