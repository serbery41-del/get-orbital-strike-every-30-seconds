// Protocol-only vanilla client. It does not load Fabric or Null Arena.
const mc = require('../../scripts/node_modules/minecraft-protocol');
const readline = require('node:readline');
const fallingId = require('../../scripts/node_modules/minecraft-data')('1.21.11').entitiesByName.falling_block.id;
const client = mc.createClient({host: '127.0.0.1', port: Number(process.argv[2]), username: 'NullTester', version: '1.21.11', auth: 'offline'});
let falling = new Set();
let movementReported = false;
client.on('ping', packet => client.write('pong', {id: packet.id}));
client.on('login', () => console.log('VANILLA_CLIENT_READY'));
client.on('position', packet => {
  client.write('teleport_confirm', {teleportId: packet.teleportId});
  console.log('VANILLA_TELEPORT_CONFIRMED', packet.x, packet.y, packet.z);
});
client.on('spawn_entity', packet => {
  if (packet.type === fallingId) {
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
client.on('disconnect', packet => console.log('VANILLA_DISCONNECT', JSON.stringify(packet)));
client.on('error', error => { console.error(error); process.exitCode = 1; });
client.on('end', () => process.exit());
readline.createInterface({input: process.stdin}).on('line', line => {
  if (line === 'use') client.write('use_item', {hand: 0, sequence: 1, rotation: {x: 0, y: 90}});
  if (line === 'exit') client.end();
});
