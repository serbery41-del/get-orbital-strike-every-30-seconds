export type SoundStyle = 'chime' | 'pop' | 'retro' | 'click';
/** Shared deterministic synthesis: t is seconds since the sound cue. */
export function soundSample(t:number,style:SoundStyle,volume:number):number {
 if(t<0 || t>.55)return 0;
 let value=0;
 if(style==='chime') for(const [i,hz] of [520,780,1040].entries()){const d=t-i*.1;if(d>=0&&d<.22)value+=Math.sin(2*Math.PI*hz*d)*Math.exp(-d*18)*.15;}
 else if(style==='pop') value=Math.sin(2*Math.PI*(220*t-120*t*t))*Math.exp(-t*14)*.45;
 else if(style==='retro') for(const [i,hz] of [440,660,880].entries()){const d=t-i*.09;if(d>=0&&d<.09)value+=(Math.sin(2*Math.PI*hz*d)>=0?1:-1)*Math.exp(-d*12)*.14;}
 else for(let i=0;i<3;i++){const d=t-i*.11;if(d>=0&&d<.045)value+=(Math.sin(2*Math.PI*1800*d)+Math.sin(2*Math.PI*2700*d))*.12*Math.exp(-d*70);}
 return Math.max(-1,Math.min(1,value*volume));
}
