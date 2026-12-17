import { NextResponse } from 'next/server';
import { getTemplate, templates } from '@/lib/templates';
import { templateSvg } from '@/lib/visual';
export const dynamic='force-dynamic';
/** Catalog metadata and deterministic, read-only previews at a requested frame. */
export function GET(request:Request){
 const url=new URL(request.url),id=url.searchParams.get('preview');
 if(id){
  const template=getTemplate(id);if(!template)return NextResponse.json({error:'Unknown template'},{status:404});
  const requested=Number(url.searchParams.get('frame')??30);
  if(!Number.isInteger(requested)||requested<0||requested>119)return NextResponse.json({error:'Frame must be between 0 and 119'},{status:400});
  return new Response(templateSvg(template.id,template.defaults,requested),{headers:{'Content-Type':'image/svg+xml; charset=utf-8','Content-Security-Policy':"default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",'X-Content-Type-Options':'nosniff','Cache-Control':'public, max-age=3600'}});
 }
 return NextResponse.json({count:templates.length,templates:templates.map(({id,title,category,family,pack,decoration})=>({id,title,category,family:family||null,pack:pack||null,decoration:!!decoration}))});
}
