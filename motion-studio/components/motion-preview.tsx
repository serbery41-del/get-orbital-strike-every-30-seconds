'use client';
import React from 'react';
import { Player } from '@remotion/player';
import { useCurrentFrame, useVideoConfig } from 'remotion';
import { templateSvg } from '@/lib/visual';
import type { Params } from '@/lib/templates';
export function Scene({id,params}:{id:string;params:Params}) { const frame=useCurrentFrame(); const {fps}=useVideoConfig(); return <div style={{width:'100%',height:'100%'}} dangerouslySetInnerHTML={{__html:templateSvg(id,params,frame,fps)}}/>; }
export function MotionPreview({id,params,playing=true,controls=false,playerRef,loop=true,playbackRate=1}:{id:string;params:Params;playing?:boolean;controls?:boolean;playerRef?:React.Ref<any>;loop?:boolean;playbackRate?:number}) { return <Player ref={playerRef} component={Scene} inputProps={{id,params}} durationInFrames={120} fps={30} compositionWidth={1200} compositionHeight={675} style={{width:'100%',height:'100%'}} autoPlay={playing} loop={loop} playbackRate={playbackRate} controls={controls} clickToPlay={false} />; }
