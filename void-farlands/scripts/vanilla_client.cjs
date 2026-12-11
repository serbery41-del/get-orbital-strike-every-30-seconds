const mc = require('../../scripts/node_modules/minecraft-protocol');
const readline = require('node:readline');
const client = mc.createClient({host:'127.0.0.1',port:Number(process.argv[2]),username:process.argv[3],version:'1.21.11',auth:'offline'});
let modMessages=0;
client.on('system_chat',p=>{
  const text=JSON.stringify(p);
  if(/return rift|pearl tears open|Your pearl opens|No loaded ruin|Void Compass:|Reality surge!/.test(text)) modMessages++;
});
const listed=new Map();
client.on('player_info',p=>{
  if(p.action && p.action.update_listed) for(const e of p.data) listed.set(e.uuid,!!e.listed);
});
client.on('player_remove',p=>{ for(const uuid of p.players || []) listed.delete(uuid); });
client.on('ping',p=>client.write('pong',{id:p.id}));
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:25}));
client.on('login',()=>console.log('VANILLA_CLIENT_READY'));
client.on('position',p=>{
  client.write('teleport_confirm',{teleportId:p.teleportId});
  console.log('VANILLA_TELEPORT_CONFIRMED',p.x,p.y,p.z);
});
client.on('disconnect',p=>console.log('VANILLA_DISCONNECT',JSON.stringify(p)));
client.on('error',e=>{ console.error(e); process.exitCode=1; });
client.on('end',()=>process.exit());
readline.createInterface({input:process.stdin}).on('line',line=>{
  if(line==='use' || line==='pearl') client.write('use_item',{hand:0,sequence:2,rotation:{x:0,y:90}});
  if(line==='mod-chat-check') console.log('VANILLA_MOD_CHAT_CHECK',modMessages);
  if(line==='tab-check') console.log('VANILLA_TAB_CHECK',listed.size,[...listed.values()].filter(Boolean).length);
  if(line==='exit') client.end();
});
