// Protocol-only vanilla client. It does not load Fabric or Null Arena.
const mc = require('../../scripts/node_modules/minecraft-protocol');
const readline = require('node:readline');
const pearlId = require('../../scripts/node_modules/minecraft-data')('1.21.11').entitiesByName.ender_pearl.id;
let watchingPearl = false;
const fallingId = require('../../scripts/node_modules/minecraft-data')('1.21.11').entitiesByName.falling_block.id;
const client = mc.createClient({host: '127.0.0.1', port: Number(process.argv[2]), username: process.argv[3] || 'NullTester', version: '1.21.11', auth: 'offline'});
let falling = new Set();
const playerListings = new Map();
client.on('player_info', packet => {
  if (packet.action && packet.action.update_listed) {
    for (const entry of packet.data) playerListings.set(entry.uuid, !!entry.listed);
  }
});
let movementReported = false;
let watchingStrike = false;
client.on('ping', packet => client.write('pong', {id: packet.id}));
client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 25.0}));
client.on('login', () => console.log('VANILLA_CLIENT_READY'));
client.on('position', packet => {
  client.write('teleport_confirm', {teleportId: packet.teleportId});
  console.log('VANILLA_TELEPORT_CONFIRMED', packet.x, packet.y, packet.z);
});
client.on('spawn_entity', packet => {
  if (watchingPearl && packet.type === pearlId) { watchingPearl = false; console.log('VANILLA_PEARL_VISIBLE'); }
  if (watchingStrike && packet.type === fallingId) console.log('VANILLA_FALLING_SPAWN', packet.x, packet.y, packet.z);
  if (watchingStrike && packet.type === fallingId && Math.abs(packet.x) < 15 && Math.abs(packet.z) < 15 && packet.y >= 120) {
    falling.add(packet.entityId);
    if (falling.size === 1) console.log('VANILLA_FALLING_BLOCK_VISIBLE');
  }
});
function move(packet) {
  if (!movementReported && falling.has(packet.entityId) && packet.dY < 0) {
    movementReported = true;
    console.log('VANILLA_ANVIL_FALLING');
  }
}
client.on('rel_entity_move', move);
client.on('entity_move_look', move);
client.on('system_chat', packet => console.log('VANILLA_SYSTEM_CHAT', JSON.stringify(packet)));
client.on('profileless_chat', packet => console.log('VANILLA_PROFILELESS_CHAT', JSON.stringify(packet)));
client.on('disconnect', packet => console.log('VANILLA_DISCONNECT', JSON.stringify(packet)));
client.on('error', error => { console.error(error); process.exitCode = 1; });
client.on('end', () => process.exit());
readline.createInterface({input: process.stdin}).on('line', line => {
  if (line === 'use') {
    falling.clear(); movementReported = false; watchingStrike = true;
    client.write('use_item', {hand: 0, sequence: 1, rotation: {x: 0, y: 90}});
  }
  if (line === 'watch-strike') { falling.clear(); movementReported = false; watchingStrike = true; console.log('VANILLA_STRIKE_WATCHING'); }
  if (line === 'pearl') { watchingPearl = true; client.write('use_item', {hand: 0, sequence: 2, rotation: {x: 0, y: 0}}); }
  if (line === 'tab-check') {
    const listed = [...playerListings.values()].filter(Boolean).length;
    console.log('VANILLA_TAB_CHECK', playerListings.size, listed);
  }
  if (line === 'exit') client.end();
});
