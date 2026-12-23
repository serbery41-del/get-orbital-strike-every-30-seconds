import { NextResponse } from 'next/server';
import { createReadStream } from 'node:fs';
import { stat, rm } from 'node:fs/promises';
import { Readable } from 'node:stream';
import { dirname } from 'node:path';
import { getTemplate, paramsSchema } from '@/lib/templates';
import { jobs, newJob, renderVideo, cleanJobs } from '@/lib/render';
import { trustedWrite } from '@/lib/request';
export const runtime='nodejs';
export const dynamic='force-dynamic';
export async function POST(req:Request){
 if(!trustedWrite(req))return NextResponse.json({error:'Cross-origin or non-JSON request rejected'},{status:403});
 try{
  if(Number(req.headers.get('content-length')||0)>1000000)return NextResponse.json({error:'Request too large'},{status:413});
  const raw=await req.text();if(raw.length>1000000)return NextResponse.json({error:'Request too large'},{status:413});
  const body=JSON.parse(raw),parsed=paramsSchema.safeParse(body.params);await cleanJobs();
  if(!getTemplate(body.templateId)||!parsed.success||!['mp4','webm','mov','gif'].includes(body.format)||![720,1080,1440,2160].includes(body.resolution)||![16,24,25,30,60].includes(body.fps)||!['16:9','9:16','1:1'].includes(body.ratio)||typeof body.includeSfx!=='boolean'||(body.background!==undefined&&!/^#[0-9a-f]{6}$/i.test(body.background)))return NextResponse.json({error:'Invalid export settings'},{status:400});
  if([...jobs.values()].some(j=>j.status==='rendering'))return NextResponse.json({error:'Another export is in progress. Please try again shortly.'},{status:429});
  const id=newJob(body.format);void renderVideo(id,{...body,background:body.background||'#111413',params:parsed.data});return NextResponse.json({id});
 }catch{return NextResponse.json({error:'Could not start render'},{status:500})}
}
export async function GET(req:Request){
 const url=new URL(req.url),id=url.searchParams.get('id')||'',job=jobs.get(id);if(!job)return NextResponse.json({error:'Export not found'},{status:404});
 if(url.searchParams.get('download')==='1'&&job.status==='done'&&job.path){
  const path=job.path;
  try{
   const size=(await stat(path)).size;const stream=createReadStream(path);jobs.delete(id);
   stream.on('close',()=>void rm(dirname(path),{recursive:true,force:true}));
   return new Response(Readable.toWeb(stream) as ReadableStream<Uint8Array>,{headers:{'Content-Type':job.format==='mp4'?'video/mp4':job.format==='webm'?'video/webm':job.format==='mov'?'video/quicktime':'image/gif','Content-Length':String(size),'Content-Disposition':`attachment; filename="leafmotion.${job.format}"`,'Cache-Control':'no-store'}});
  }catch{return NextResponse.json({error:'Export file unavailable'},{status:404})}
 }
 return NextResponse.json({status:job.status,message:job.message});
}
export async function DELETE(req:Request){
 if(!trustedWrite(req,false))return NextResponse.json({error:'Cross-origin request rejected'},{status:403});
 const id=new URL(req.url).searchParams.get('id')||'',job=jobs.get(id);if(!job)return NextResponse.json({error:'Export not found'},{status:404});
 if(job.status!=='rendering')return NextResponse.json({error:'Export is no longer running'},{status:409});
 job.cancelRequested=true;job.message='Cancelling export…';job.stop?.();return NextResponse.json({ok:true});
}
