import test from 'node:test';
import assert from 'node:assert/strict';
const base=process.env.TEST_BASE_URL||'http://localhost:3000';
const ids=['minecraft-objective-banner','youtube-comment-typing-reveal','playful-subscribe-pill','shiny-3d-kinetic-title','documentary-stat-counter','gaming-weapon-item-wheel','discord-message-notification','saas-feature-spotlight-card','challenge-progress-tracker','creator-lower-third','chapter-title-card','stream-goal-alert','product-release-banner'];
const params={title:'Test title',subtitle:'Test subtitle',accent:'#abcdef',secondary:'#ffffff',value:42,font:'Inter',speed:1,sfx:true,volume:.5,avatar:''};
async function post(path,body){return fetch(base+path,{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(body)})}
test('all 13 editor routes render and unknown routes 404',async()=>{for(const id of ids){const r=await fetch(base+'/editor/'+id);assert.equal(r.status,200,id)}assert.equal((await fetch(base+'/editor/not-a-template')).status,404)});
test('collections persist a validated variant and reject invalid input',async()=>{let r=await post('/api/collections',{action:'save',templateId:ids[0],params:{...params,accent:'not-a-color'}});assert.equal(r.status,400);r=await post('/api/collections',{action:'save',templateId:ids[0],params});assert.equal(r.status,200);const data=await (await fetch(base+'/api/collections')).json();const saved=data.variants.find(x=>JSON.parse(x.params).title==='Test title');assert.ok(saved);assert.equal(JSON.parse(saved.params).accent,'#abcdef');assert.equal(JSON.parse(saved.params).startValue,0);assert.equal(JSON.parse(saved.params).endValue,100);assert.equal((await post('/api/collections',{action:'delete',id:saved.id})).status,200)});
test('render endpoint rejects unknown formats',async()=>{const r=await post('/api/render',{templateId:ids[0],params,format:'bad',resolution:720,fps:24,ratio:'16:9',includeSfx:true});assert.equal(r.status,400)});

test('collections can be renamed, variants duplicated and moved, then deleted',async()=>{
 let r=await post('/api/collections',{action:'create',name:'Integration test'});assert.equal(r.status,200);const collection=await r.json();
 r=await post('/api/collections',{action:'renameCollection',id:collection.id,name:'Renamed integration test'});assert.equal(r.status,200);
 r=await post('/api/collections',{action:'save',templateId:ids[0],params,collectionId:collection.id});assert.equal(r.status,200);
 let data=await (await fetch(base+'/api/collections')).json();let variant=data.variants.find(x=>x.collection_id===collection.id);assert.ok(variant);
 r=await post('/api/collections',{action:'duplicate',id:variant.id,collectionId:1});assert.equal(r.status,200);
 r=await post('/api/collections',{action:'move',id:variant.id,collectionId:1});assert.equal(r.status,200);
 data=await (await fetch(base+'/api/collections')).json();assert.equal(data.variants.filter(x=>JSON.parse(x.params).title==='Test title').length,2);
 for(const v of data.variants.filter(x=>JSON.parse(x.params).title==='Test title'))await post('/api/collections',{action:'delete',id:v.id});
 assert.equal((await post('/api/collections',{action:'deleteCollection',id:collection.id})).status,200);
 assert.equal((await post('/api/collections',{action:'deleteCollection',id:1})).status,400);
});
test('in-flight video export can be cancelled',async()=>{
 const r=await post('/api/render',{templateId:ids[0],params,format:'webm',resolution:1080,fps:60,ratio:'16:9',includeSfx:true});assert.equal(r.status,200);const job=await r.json();
 // Wait for actual frame writes, so cancellation exercises FFmpeg pipe backpressure.
 let before;for(let i=0;i<100;i++){await new Promise(r=>setTimeout(r,100));before=await (await fetch(base+'/api/render?id='+job.id)).json();if(before.message.startsWith('Rendering frame')||before.status!=='rendering')break;}
 assert.equal(before.status,'rendering',JSON.stringify(before));assert.match(before.message,/^Rendering frame/);
 const cancel=await fetch(base+'/api/render?id='+job.id,{method:'DELETE'});assert.equal(cancel.status,200);
 let state;for(let i=0;i<40;i++){await new Promise(r=>setTimeout(r,250));state=await (await fetch(base+'/api/render?id='+job.id)).json();if(state.status!=='rendering')break;}
 assert.equal(state.status,'cancelled',JSON.stringify(state));
});

test('cross-origin and non-JSON state changes are rejected',async()=>{
 let r=await fetch(base+'/api/collections',{method:'POST',headers:{'content-type':'text/plain'},body:'{}'});assert.equal(r.status,403);
 r=await fetch(base+'/api/collections',{method:'POST',headers:{'content-type':'application/json',origin:'https://untrusted.example'},body:'{}'});assert.equal(r.status,403);
});
test('720p WebM export contains alpha', {skip:process.env.TEST_RENDER!=='1', timeout:120000},async()=>{
 const {mkdtemp,writeFile,rm}=await import('node:fs/promises');const {join}=await import('node:path');const {tmpdir}=await import('node:os');const {execFile}=await import('node:child_process');const {promisify}=await import('node:util');
 const r=await post('/api/render',{templateId:'corner-number-counter',params:{...params,startValue:-25,endValue:500},format:'webm',resolution:720,fps:24,ratio:'16:9',includeSfx:true});assert.equal(r.status,200);const {id}=await r.json();
 let state;for(let i=0;i<300;i++){await new Promise(r=>setTimeout(r,300));state=await (await fetch(base+'/api/render?id='+id)).json();if(state.status!=='rendering')break;}
 assert.equal(state.status,'done',JSON.stringify(state));const result=await fetch(base+'/api/render?id='+id+'&download=1');assert.equal(result.status,200);const video=Buffer.from(await result.arrayBuffer());assert.ok(video.length>1000);
 const dir=await mkdtemp(join(tmpdir(),'leaf-test-'));try{const file=join(dir,'video.webm');await writeFile(file,video);const ffmpeg=process.env.TEST_FFMPEG||'ffmpeg';const {stdout}=await promisify(execFile)(ffmpeg,['-v','error','-c:v','libvpx-vp9','-i',file,'-ss','1','-frames:v','1','-vf','alphaextract','-f','rawvideo','-pix_fmt','gray','pipe:1'],{encoding:'buffer',maxBuffer:2_000_000});assert.ok(stdout.includes(0),'transparent pixels missing');assert.ok(stdout.includes(255),'opaque pixels missing');}finally{await rm(dir,{recursive:true,force:true})}
});

test('catalog has one preset per old layout and 20 distinct two-asset packs', {timeout:120000},async()=>{
 const response=await fetch(base+'/api/templates');assert.equal(response.status,200);const data=await response.json();
 assert.equal(data.count,74);assert.equal(new Set(data.templates.map(t=>t.id)).size,74);assert.equal(new Set(data.templates.map(t=>t.title.toLowerCase())).size,74);
 const presets=data.templates.filter(t=>t.family);assert.equal(presets.length,20);assert.equal(new Set(presets.map(t=>t.family)).size,20);
 const packs=data.templates.filter(t=>t.pack);assert.equal(packs.length,40);const groups=new Map();for(const t of packs)groups.set(t.pack,[...(groups.get(t.pack)||[]),t]);
 assert.equal(groups.size,20);for(const pair of groups.values()){assert.equal(pair.length,2);assert.deepEqual(pair.map(t=>t.decoration).sort(),[false,true]);}
 const sharp=(await import('sharp')).default;const visible=new Set();for(const template of data.templates){
  assert.equal((await fetch(base+'/editor/'+encodeURIComponent(template.id))).status,200,template.id);
  const query=base+'/api/templates?preview='+encodeURIComponent(template.id)+'&frame=45';const first=await (await fetch(query)).text();
  assert.ok(first.includes('<svg')&&first.length>400,template.id+' has no visible content');assert.ok(first.includes('opacity="1"'),template.id+' is not visible by frame 45');visible.add(first);if(template.pack){const {data:raw,info}=await sharp(Buffer.from(first)).resize(120,68).ensureAlpha().raw().toBuffer({resolveWithObject:true});let count=0;for(let i=3;i<raw.length;i+=info.channels)if(raw[i]>0)count++;assert.ok(count>5,template.id+' has no rendered pixels');}
 }
 assert.equal(visible.size,data.count,'previews should differ');
 const first=await (await fetch(base+'/api/templates?preview=pack-orbit-title&frame=45')).text();const again=await (await fetch(base+'/api/templates?preview=pack-orbit-title&frame=45')).text();assert.equal(first,again);
 assert.equal((await fetch(base+'/api/templates?preview=pack-orbit-title&frame=120')).status,400);
 // Old saved links are still addressable even though duplicate-layout presets are hidden.
 assert.equal((await fetch(base+'/editor/preset-mission-level-up')).status,200);
 assert.equal((await fetch(base+'/studio')).status,200);
});

test('counter saves start and finish, validates bounds and supports legacy params',async()=>{
 const save={action:'save',templateId:'corner-number-counter',params:{...params,title:'Counter integration test',startValue:-250,endValue:4500}};
 let r=await post('/api/collections',save);assert.equal(r.status,200);let data=await(await fetch(base+'/api/collections')).json();const item=data.variants.find(v=>JSON.parse(v.params).title==='Counter integration test');assert.ok(item);assert.equal(JSON.parse(item.params).startValue,-250);assert.equal(JSON.parse(item.params).endValue,4500);
 assert.equal((await post('/api/collections',{...save,params:{...save.params,startValue:1000001}})).status,400);
 assert.equal((await post('/api/collections',{...save,params:{...save.params,endValue:1.5}})).status,400);
 assert.equal((await post('/api/collections',{action:'delete',id:item.id})).status,200);
});
