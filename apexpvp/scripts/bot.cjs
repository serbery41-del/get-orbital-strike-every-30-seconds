// Protocol-only vanilla client used by smoke_paper.py. Prints machine-readable lines, takes commands on stdin.
const mc = require('../../scripts/node_modules/minecraft-protocol');
const readline = require('node:readline');
const [port, username] = [Number(process.argv[2]), process.argv[3]];
const client = mc.createClient({host: '127.0.0.1', port, username, version: '1.21.11', auth: 'offline'});
let pos = null;
client.on('ping', p => client.write('pong', {id: p.id}));
client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 25.0}));
client.on('login', () => console.log('BOT_READY'));
client.on('position', p => {
  client.write('teleport_confirm', {teleportId: p.teleportId});
  pos = {x: p.x, y: p.y, z: p.z};
  console.log('BOT_POS', p.x.toFixed(2), p.y.toFixed(2), p.z.toFixed(2));
  client.write('position_look', {x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch, flags: {onGround: true, hasHorizontalCollision: false}});
});
// Flattens a chat component (JSON string, plain object or prismarine NBT) into its visible text.
function plain(c) {
  if (c == null) return '';
  if (typeof c === 'string') { try { return plain(JSON.parse(c)); } catch { return c; } }
  if (typeof c !== 'object') return String(c);
  if (c.type && 'value' in c) {
    if (c.type === 'compound') return plain(c.value);
    if (c.type === 'list') return (c.value.value || []).map(plain).join('');
    if (c.type === 'string') return c.value;
    return '';
  }
  if (Array.isArray(c)) return c.map(plain).join('');
  let out = '';
  if (c.text !== undefined) out += plain(c.text);
  if (c[''] !== undefined) out += plain(c['']);
  if (c.translate !== undefined) out += '{' + plain(c.translate) + '}' + plain(c.with);
  if (c.extra !== undefined) out += plain(c.extra);
  return out;
}
client.on('system_chat', p => console.log('BOT_CHAT', plain(p.content)));
client.on('set_title_text', p => console.log('BOT_TITLE', plain(p.text)));
client.on('show_dialog', p => console.log('BOT_DIALOG', JSON.stringify(p).slice(0, 300)));
client.on('open_window', p => console.log('BOT_WINDOW', JSON.stringify(p).slice(0, 300)));
client.on('disconnect', p => console.log('BOT_DISCONNECT', JSON.stringify(p)));
client.on('kick_disconnect', p => console.log('BOT_KICKED', JSON.stringify(p)));
client.on('error', e => { console.log('BOT_ERROR', String(e)); });
client.on('end', () => { console.log('BOT_END'); process.exit(0); });
setInterval(() => { if (pos) client.write('position', {x: pos.x, y: pos.y, z: pos.z, flags: {onGround: true, hasHorizontalCollision: false}}); }, 1000);
readline.createInterface({input: process.stdin}).on('line', line => {
  const t = line.trim();
  if (t.startsWith('/')) { client.chat(t); console.log('BOT_SENT', t); return; }
  if (t.startsWith('slot ')) { client.write('held_item_slot', {slotId: Number(t.split(' ')[1])}); return; }
  if (t === 'exit') client.end();
});
