const mc = require('minecraft-protocol');
const readline = require('node:readline');
console.log('TEST_CLIENT_START', process.argv[2]);
const client = mc.createClient({
  host: '127.0.0.1', port: Number(process.argv[2]), username: 'OrbitalTest',
  version: '1.21.11', auth: 'offline'
});
const entities = require('minecraft-data')('1.21.11').entitiesByName;
const tntId = entities.tnt.id;
const skullId = entities.wither_skull.id;
const skullIds = new Set();
const tntIds = new Set();
const chargedIds = new Set();
const otherTypes = new Set();
let reportedFalling = false;
// Vanilla clients answer Fabric's configuration ping; minecraft-protocol does not.
client.on('ping', packet => client.write('pong', {id: packet.id}));
client.on('connect', () => console.log('TEST_CLIENT_CONNECT'));
client.on('state', (state) => console.log('TEST_CLIENT_STATE', state));
client.on('disconnect', packet => console.log('TEST_DISCONNECT', JSON.stringify(packet)));
client.on('login', () => console.log('TEST_CLIENT_READY'));
client.on('action_bar', packet => {
  if (JSON.stringify(packet.text).includes('ORBITAL CANNON LOCKED')) console.log('TEST_WARNING');
});
client.on('system_chat', packet => {
  if (packet.isActionBar && JSON.stringify(packet.content).includes('ORBITAL CANNON LOCKED')) console.log('TEST_WARNING');
});
client.on('spawn_entity', packet => {
  console.log('TEST_SPAWN', packet.type, packet.entityId);
  if (packet.type !== tntId && !otherTypes.has(packet.type)) {
    otherTypes.add(packet.type);
    console.log('TEST_ENTITY_TYPE', packet.type, 'expected_skull', skullId);
  }
  if (packet.type === tntId && !tntIds.has(packet.entityId)) {
    tntIds.add(packet.entityId);
    console.log('TEST_TNT', packet.x, packet.y, packet.z);
  }
  if (packet.type === skullId && !skullIds.has(packet.entityId)) {
    skullIds.add(packet.entityId);
    console.log('TEST_SKULL', packet.x, packet.y, packet.z);
  }
});
function observeMovement(packet) {
  if (!reportedFalling && tntIds.has(packet.entityId) && packet.dY < 0) {
    reportedFalling = true;
    console.log('TEST_TNT_FALLING');
  }
}
client.on('rel_entity_move', observeMovement);
client.on('entity_move_look', observeMovement);
client.on('entity_metadata', packet => {
  if (skullIds.has(packet.entityId) && !chargedIds.has(packet.entityId) && packet.metadata.some(item => item.key === 8 && item.value === true)) {
    chargedIds.add(packet.entityId);
    console.log('TEST_CHARGED', packet.entityId);
  }
});
client.on('error', error => { console.error(error); process.exitCode = 1; });
client.on('end', () => process.exit());
readline.createInterface({input: process.stdin}).on('line', line => {
  if (line === 'permission-test') client.write('chat_command', {command: 'orbitalcannon toggle'});
  if (line === 'exit') client.end();
});
