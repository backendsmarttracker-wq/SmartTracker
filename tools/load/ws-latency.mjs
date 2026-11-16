#!/usr/bin/env node
// Measures ingest-to-screen latency: opens STOMP WebSocket sessions as a real signed-in user,
// subscribes to per-device telemetry destinations and records (receive time - device capture time)
// for each delivered frame. Run alongside device-simulator.mjs, whose samples are stamped "now".
// Clock skew between hosts is included, so run both tools on the same machine.
//
//   EMAIL=... PASSWORD=... node tools/load/ws-latency.mjs --api https://api.example.test \
//       --sessions 20 --devices 50 --duration 120 --out ws.json
// Node 22+ (global WebSocket); no dependencies. Credentials are read from the environment only.
import fs from 'node:fs';

const args = Object.fromEntries(process.argv.slice(2).reduce((pairs, value, index, all) => {
  if (value.startsWith('--')) pairs.push([value.slice(2), all[index + 1] && !all[index + 1].startsWith('--') ? all[index + 1] : 'true']);
  return pairs;
}, []));
const api = args.api || 'http://127.0.0.1:8080';
const sessions = Number(args.sessions || 5);
const deviceCount = Number(args.devices || 20);
const durationMs = Number(args.duration || 60) * 1000;
const origin = args.origin || api;
if (!process.env.EMAIL || !process.env.PASSWORD) throw new Error('EMAIL and PASSWORD environment variables are required');

const json = async (path, init = {}) => {
  const response = await fetch(api + path, { ...init, headers: { 'Content-Type': 'application/json', ...(init.headers || {}) } });
  if (!response.ok) throw new Error(`${init.method || 'GET'} ${path} returned ${response.status}`);
  return response.json();
};
const login = await json('/api/v1/auth/login', { method: 'POST', body: JSON.stringify({ email: process.env.EMAIL, password: process.env.PASSWORD }) });
const auth = { Authorization: `Bearer ${login.accessToken}` };
const objects = await json(`/api/v1/live-tracking/objects/page?limit=${Math.min(200, deviceCount)}`, { headers: auth });
const deviceIds = objects.content.map((row) => row.id).slice(0, deviceCount);
if (!deviceIds.length) throw new Error('No visible vehicles to subscribe to');

const latencies = [], stats = { opened: 0, connected: 0, errors: 0, frames: 0, unparsable: 0 };
const frame = (command, headers, body = '') => `${command}\n${Object.entries(headers).map(([k, v]) => `${k}:${v}`).join('\n')}\n\n${body}\0`;

async function open() {
  let ticket;
  for (let attempt = 1; !ticket; attempt++) {
    try { ({ ticket } = await json('/api/v1/realtime/ticket', { method: 'POST', headers: auth })); }
    catch (error) { stats.ticketFailures = (stats.ticketFailures || 0) + 1; if (attempt >= 10) throw error; await new Promise((resolve) => setTimeout(resolve, 2000 * attempt)); }
  }
  const socket = new WebSocket(api.replace(/^http/, 'ws') + '/ws/websocket', { headers: { Origin: origin } });
  socket.addEventListener('open', () => { stats.opened++; socket.send(frame('CONNECT', { 'accept-version': '1.2', 'heart-beat': '0,0', Authorization: `Bearer ${ticket}` })); });
  socket.addEventListener('message', (event) => {
    for (const message of String(event.data).split('\0').filter(Boolean)) {
      const [head, ...rest] = message.split('\n\n');
      const command = head.split('\n')[0].trim();
      if (command === 'CONNECTED') {
        stats.connected++;
        deviceIds.forEach((id, index) => socket.send(frame('SUBSCRIBE', { id: `sub-${index}`, destination: `/topic/devices/${id}/telemetry` })));
      } else if (command === 'MESSAGE') {
        stats.frames++;
        try {
          const body = JSON.parse(rest.join('\n\n'));
          const captured = Date.parse(body.eventTime);
          if (Number.isFinite(captured)) latencies.push(Date.now() - captured);
        } catch { stats.unparsable++; }
      } else if (command === 'ERROR') stats.errors++;
    }
  });
  socket.addEventListener('error', () => stats.errors++);
  return socket;
}

const sockets = [];
for (let i = 0; i < sessions; i++) sockets.push(await open());
await new Promise((resolve) => setTimeout(resolve, durationMs));
sockets.forEach((socket) => socket.close());
const pct = (p) => { if (!latencies.length) return null; const s = [...latencies].sort((a, b) => a - b); return s[Math.min(s.length - 1, Math.ceil(p / 100 * s.length) - 1)]; };
const summary = { sessions, subscribedDevices: deviceIds.length, ...stats, ingestToScreenMs: { p50: pct(50), p95: pct(95), p99: pct(99), max: pct(100) } };
console.log(JSON.stringify(summary, null, 2));
if (args.out) fs.writeFileSync(args.out, JSON.stringify(summary, null, 2));
process.exit(0);
