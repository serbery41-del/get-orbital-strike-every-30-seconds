import { NextResponse } from 'next/server';
import { db } from '@/lib/database';
import { getTemplate, paramsSchema } from '@/lib/templates';
import { randomUUID } from 'node:crypto';
import { trustedWrite } from '@/lib/request';
export const runtime='nodejs';
export const dynamic='force-dynamic';
const bad=(error:string,status=400)=>NextResponse.json({error},{status});
export async function GET(){
 try{const d=db();return NextResponse.json({collections:d.prepare('SELECT c.*, (SELECT COUNT(*) FROM variants v WHERE v.collection_id=c.id) AS count FROM collections c ORDER BY c.id').all(),variants:d.prepare('SELECT * FROM variants ORDER BY id DESC').all()});}
 catch{return bad('Could not read collections',500)}
}
export async function POST(req:Request){
 if(!trustedWrite(req))return bad('Cross-origin or non-JSON request rejected',403);
 try{
  if(Number(req.headers.get('content-length')||0)>1_000_000)return bad('Request too large',413);
  const raw=await req.text();if(raw.length>1_000_000)return bad('Request too large',413);
  const data=JSON.parse(raw),d=db();
  if(data.action==='create'){
   const name=typeof data.name==='string'?data.name.trim().slice(0,60):'';if(!name)return bad('Name is required');
   const slug=(name.toLowerCase().replace(/[^a-z0-9]+/g,'-').replace(/^-|-$/g,'').slice(0,40)||'collection')+'-'+randomUUID().slice(0,6);
   const result=d.prepare('INSERT INTO collections(name,slug) VALUES (?,?)').run(name,slug);return NextResponse.json({id:Number(result.lastInsertRowid),slug});
  }
  if(data.action==='save'||data.action==='bookmark'){
   const template=getTemplate(String(data.templateId));if(!template)return bad('Unknown template');
   const result=paramsSchema.safeParse(data.action==='bookmark'?template.defaults:data.params);if(!result.success)return bad('Invalid parameters');
   const id=Number(data.collectionId)||1;if(!d.prepare('SELECT id FROM collections WHERE id=?').get(id))return bad('Collection not found',404);
   d.prepare('INSERT INTO variants(collection_id,template_id,name,params) VALUES (?,?,?,?)').run(id,template.id,template.title,JSON.stringify(result.data));return NextResponse.json({ok:true});
  }
  if(data.action==='delete'){d.prepare('DELETE FROM variants WHERE id=?').run(Number(data.id));return NextResponse.json({ok:true});}
  if(data.action==='renameCollection'){
   const name=typeof data.name==='string'?data.name.trim().slice(0,60):'';if(!name)return bad('Name is required');
   const result=d.prepare('UPDATE collections SET name=? WHERE id=?').run(name,Number(data.id));return result.changes?NextResponse.json({ok:true}):bad('Collection not found',404);
  }
  if(data.action==='deleteCollection'){
   const id=Number(data.id);if(id===1)return bad('The default collection cannot be deleted');
   if(!d.prepare('SELECT id FROM collections WHERE id=?').get(id))return bad('Collection not found',404);
   d.exec('BEGIN');try{d.prepare('DELETE FROM variants WHERE collection_id=?').run(id);d.prepare('DELETE FROM collections WHERE id=?').run(id);d.exec('COMMIT');}catch(error){d.exec('ROLLBACK');throw error;}return NextResponse.json({ok:true});
  }
  if(data.action==='move'||data.action==='duplicate'){
   const id=Number(data.id),target=Number(data.collectionId);if(!d.prepare('SELECT id FROM collections WHERE id=?').get(target))return bad('Collection not found',404);
   const row=d.prepare('SELECT template_id,name,params FROM variants WHERE id=?').get(id) as {template_id:string;name:string;params:string}|undefined;
   if(!row)return bad('Variant not found',404);
   if(data.action==='move')d.prepare('UPDATE variants SET collection_id=? WHERE id=?').run(target,id);
   else d.prepare('INSERT INTO variants(collection_id,template_id,name,params) VALUES (?,?,?,?)').run(target,row.template_id,row.name,row.params);
   return NextResponse.json({ok:true});
  }
  return bad('Unknown action');
 }catch{return bad('Could not update collection',500)}
}
