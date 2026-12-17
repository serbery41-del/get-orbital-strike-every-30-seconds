// Protocol-only vanilla client used by smoke_paper.py. Prints machine-readable lines, takes commands on stdin.
const mc = require('../../scripts/node_modules/minecraft-protocol');
const readline = require('node:readline');
const [port, username] = [Number(process.argv[2]), process.argv[3]];
const client = mc.createClient({host: '127.0.0.1', port, username, version: '1.21.11', auth: 'offline'});
let sequence = 10;
let pos = null;
client.on('ping', p => client.write('pong', {id: p.id}));
client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 25.0}));
client.on('login', () => console.log('BOT_READY'));
client.on('position', p => {
  client.write('teleport_confirm', {teleportId: p.teleportId});
  pos = {x: p.x, y: p.y, z: p.z};
  console.log('BOT_POS', p.x.toFixed(2), p.y.toFixed(2), p.z.toFixed(2));
  // tell the server we are standing there so movement checks stay happy
  client.write('position_look', {x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch, flags: {onGround: true, hasHorizontalCollision: false}});
});
client.on('acknowledge_player_digging', p => console.log('BOT_ACK', JSON.stringify(p)));
client.on('block_change', p => console.log('BOT_BLOCK_CHANGE', JSON.stringify(p.location), p.type));
client.on('set_slot', p => { if (p.windowId === 0) console.log('BOT_SET_SLOT', p.slot); });
client.on('system_chat', p => console.log('BOT_CHAT', JSON.stringify(p.content)));
client.on('disconnect', p => console.log('BOT_DISCONNECT', JSON.stringify(p)));
client.on('kick_disconnect', p => console.log('BOT_KICKED', JSON.stringify(p)));
client.on('error', e => { console.log('BOT_ERROR', String(e)); });
client.on('end', () => { console.log('BOT_END'); process.exit(0); });
setInterval(() => { if (pos) client.write('position', {x: pos.x, y: pos.y, z: pos.z, flags: {onGround: true, hasHorizontalCollision: false}}); }, 1000);
const DIRS = {down: 0, up: 1, north: 2, south: 3, west: 4, east: 5};
readline.createInterface({input: process.stdin}).on('line', line => {
  const a = line.trim().split(/\s+/);
  if (a[0] === 'click') { // click x y z face  -> right click a block face with the main hand
    const [x, y, z] = a.slice(1, 4).map(Number);
    const face = DIRS[a[4]];
    const cur = {0: [0.5, 0, 0.5], 1: [0.5, 1, 0.5], 2: [0.5, 0.5, 0], 3: [0.5, 0.5, 1], 4: [0, 0.5, 0.5], 5: [1, 0.5, 0.5]}[face];
    client.write('arm_animation', {hand: 0});
    client.write('block_place', {hand: 0, location: {x, y, z}, direction: face, cursorX: cur[0], cursorY: cur[1], cursorZ: cur[2],
      insideBlock: false, worldBorderHit: false, sequence: sequence++});
    console.log('BOT_CLICKED', x, y, z, a[4]);
  }
  if (a[0] === 'slot') { client.write('held_item_slot', {slotId: Number(a[1])}); console.log('BOT_SLOT', a[1]); }
  if (a[0] === 'exit') client.end();
});
