import test from 'node:test';
import assert from 'node:assert/strict';
const base=process.env.TEST_BASE_URL||'http://localhost:3000';
const ids=['minecraft-objective-banner','youtube-comment-typing-reveal','playful-subscribe-pill','shiny-3d-kinetic-title','documentary-stat-counter','gaming-weapon-item-wheel','discord-message-notification','saas-feature-spotlight-card'];
const params={title:'Test title',subtitle:'Test subtitle',accent:'#abcdef',secondary:'#ffffff',value:42,font:'Inter',speed:1,sfx:true,volume:.5,avatar:''};
async function post(path,body){return fetch(base+path,{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(body)})}
test('all 8 editor routes render and unknown routes 404',async()=>{for(const id of ids){const r=await fetch(base+'/editor/'+id);assert.equal(r.status,200,id)}assert.equal((await fetch(base+'/editor/not-a-template')).status,404)});
test('collections persist a validated variant and reject invalid input',async()=>{let r=await post('/api/collections',{action:'save',templateId:ids[0],params:{...params,accent:'not-a-color'}});assert.equal(r.status,400);r=await post('/api/collections',{action:'save',templateId:ids[0],params});assert.equal(r.status,200);const data=await (await fetch(base+'/api/collections')).json();const saved=data.variants.find(x=>JSON.parse(x.params).title==='Test title');assert.ok(saved);assert.equal(JSON.parse(saved.params).accent,'#abcdef');assert.equal((await post('/api/collections',{action:'delete',id:saved.id})).status,200)});
test('render endpoint rejects unknown formats',async()=>{const r=await post('/api/render',{templateId:ids[0],params,format:'bad',resolution:720,fps:24,ratio:'16:9',includeSfx:true});assert.equal(r.status,400)});
