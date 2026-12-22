import { soundSample, type SoundStyle } from './sound';
/** Procedural preview cue; the browser requires an initial user gesture. */
export function playSound(volume:number, style:SoundStyle='chime', speed=1) {
 if(typeof window==='undefined'||volume<=0)return;
 const ctx=new AudioContext();const count=Math.ceil(ctx.sampleRate*.55/speed);const buffer=ctx.createBuffer(1,count,ctx.sampleRate),channel=buffer.getChannelData(0);
 for(let i=0;i<count;i++)channel[i]=soundSample(i/ctx.sampleRate*speed,style,volume);
 const source=ctx.createBufferSource();source.buffer=buffer;source.connect(ctx.destination);source.onended=()=>void ctx.close();source.start();
}
