package com.voidfarlands;

/** Dual-window variable-delay pitch shifter. Constant output length and bounded memory.
 * Crossfaded read heads avoid discontinuities when the delay wraps. 48 kHz mono PCM.
 */
public final class DeepVoicePitch {
    private static final int SIZE=8192, WINDOW=2048, MIN_DELAY=64;
    private final double[] ring=new double[SIZE];
    private long written;
    private double phase;
    public short[] process(short[] pcm,double ratio) {
        short[] out=new short[pcm.length];
        ratio=Double.isFinite(ratio) ? Math.clamp(ratio,0.5,1.0) : 0.72;
        for(int i=0;i<pcm.length;i++) {
            ring[(int)(written&(SIZE-1))]=pcm[i];
            double second=(phase+0.5)%1.0;
            double w=0.5-0.5*Math.cos(2*Math.PI*phase);
            double value=w*read(MIN_DELAY+phase*WINDOW)+(1-w)*read(MIN_DELAY+second*WINDOW);
            out[i]=(short)Math.clamp(Math.round(value),Short.MIN_VALUE,Short.MAX_VALUE);
            written++;
            phase=(phase+(1-ratio)/WINDOW)%1.0;
        }
        return out;
    }
    private double read(double delay) {
        double p=written-delay;
        if(p<0) return 0;
        long a=(long)Math.floor(p); double f=p-a;
        return ring[(int)(a&(SIZE-1))]*(1-f)+ring[(int)((a+1)&(SIZE-1))]*f;
    }
}
