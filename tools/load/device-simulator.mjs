#!/usr/bin/env node
// Smart Tracker device load simulator: opens N persistent tracker connections speaking the
// GT06 (port 5023) and Teltonika Codec 8 (port 5027) wire formats accepted by the native ingest,
// sends timestamped positions at a fixed interval and measures acknowledgement latency.
//
// Teltonika acknowledgements are only written after the packet is durably committed, so their
// latency is the ingest commit latency. GT06 position frames are not acknowledged by protocol;
// for GT06 the simulator reports send counts and connection health only.
//
// Usage (devices must already be registered with these IMEIs):
//   node tools/load/device-simulator.mjs --host 127.0.0.1 --devices 200 --interval 10 --duration 300 \
//        --mix 0.5 --imei-base 990000000100000 --records 1 --out result.json
// No dependencies; Node 20+.
import net from 'node:net';
import fs from 'node:fs';

const args = Object.fromEntries(process.argv.slice(2).reduce((pairs, value, index, all) => {
  if (value.startsWith('--')) pairs.push([value.slice(2), all[index + 1] && !all[index + 1].startsWith('--') ? all[index + 1] : 'true']);
  return pairs;
}, []));
const option = (name, fallback) => (args[name] === undefined ? fallback : args[name]);
const host = option('host', '127.0.0.1');
const gt06Port = Number(option('gt06-port', 5023));
const teltonikaPort = Number(option('teltonika-port', 5027));
const devices = Number(option('devices', 10));
const intervalMs = Number(option('interval', 10)) * 1000;
const durationMs = Number(option('duration', 60)) * 1000;
const teltonikaShare = Number(option('mix', 0.5));
const imeiBase = BigInt(option('imei-base', '990000000100000'));
const recordsPerPacket = Math.max(1, Math.min(100, Number(option('records', 1))));
const rampMs = Number(option('ramp', Math.min(30, durationMs / 4000))) * 1000;
const out = option('out', null);
const centre = { lat: Number(option('lat', 6.5244)), lon: Number(option('lon', 3.3792)) };

// CRC-16/X.25 over GT06 length..serial; CRC-16/IBM (ARC) over the Teltonika AVL payload.
function crc(bytes, init, polynomial) {
  let value = init;
  for (const byte of bytes) {
    value ^= byte;
    for (let bit = 0; bit < 8; bit++) value = value & 1 ? (value >>> 1) ^ polynomial : value >>> 1;
  }
  return value & 0xffff;
}
const x25 = (bytes) => crc(bytes, 0xffff, 0x8408) ^ 0xffff;
const ibm = (bytes) => crc(bytes, 0, 0xa001);

function gt06Frame(protocol, data, serial) {
  const length = 1 + data.length + 2 + 2;
  const body = Buffer.concat([Buffer.from([length, protocol]), data, Buffer.from([serial >> 8 & 0xff, serial & 0xff])]);
  const check = x25(body);
  return Buffer.concat([Buffer.from([0x78, 0x78]), body, Buffer.from([check >> 8, check & 0xff, 0x0d, 0x0a])]);
}
function gt06Login(imei, serial) {
  const digits = ('0' + imei).padStart(16, '0');
  const bcd = Buffer.alloc(8);
  for (let i = 0; i < 8; i++) bcd[i] = (Number(digits[2 * i]) << 4) | Number(digits[2 * i + 1]);
  return gt06Frame(0x01, bcd, serial);
}
function gt06Position(sample, serial) {
  const t = new Date(sample.time);
  const data = Buffer.alloc(18);
  data.set([t.getUTCFullYear() - 2000, t.getUTCMonth() + 1, t.getUTCDate(), t.getUTCHours(), t.getUTCMinutes(), t.getUTCSeconds()], 0);
  data[6] = 0xc0 | Math.min(15, sample.satellites);
  data.writeUInt32BE(Math.round(Math.abs(sample.lat) * 1800000), 7);
  data.writeUInt32BE(Math.round(Math.abs(sample.lon) * 1800000), 11);
  data[15] = Math.min(255, Math.round(sample.speed));
  // Course/status: bit 12 GPS positioned, bit 10 north, bit 11 west, bit 15 ignition (as decoded by the ingest).
  let status = Math.round(sample.heading) & 0x03ff;
  status |= 0x1000;
  if (sample.lat >= 0) status |= 0x0400;
  if (sample.lon < 0) status |= 0x0800;
  if (sample.ignition) status |= 0x8000;
  data.writeUInt16BE(status, 16);
  return gt06Frame(0x12, data, serial);
}
function teltonikaLogin(imei) {
  const text = Buffer.from(imei, 'ascii');
  const head = Buffer.alloc(2); head.writeUInt16BE(text.length);
  return Buffer.concat([head, text]);
}
function teltonikaRecord(sample) {
  const record = Buffer.alloc(8 + 1 + 4 + 4 + 2 + 2 + 1 + 2);
  record.writeBigUInt64BE(BigInt(sample.time), 0);
  record[8] = 0;
  record.writeInt32BE(Math.round(sample.lon * 1e7), 9);
  record.writeInt32BE(Math.round(sample.lat * 1e7), 13);
  record.writeInt16BE(20, 17);
  record.writeUInt16BE(Math.round(sample.heading) % 360, 19);
  record[21] = sample.satellites;
  record.writeUInt16BE(Math.round(sample.speed), 22);
  // IO: event 0, total 3; one-byte IDs 239 ignition and 240 movement; two-byte ID 66 external voltage.
  const io = Buffer.from([0, 3, 2, 239, sample.ignition ? 1 : 0, 240, sample.speed > 0 ? 1 : 0, 1, 66, 0, 0, 0, 0]);
  io.writeUInt16BE(12600, 9);
  return Buffer.concat([record, io]);
}
function teltonikaPacket(samples) {
  const payload = Buffer.concat([Buffer.from([0x08, samples.length]), ...samples.map(teltonikaRecord), Buffer.from([samples.length])]);
  const head = Buffer.alloc(8); head.writeUInt32BE(payload.length, 4);
  const tail = Buffer.alloc(4); tail.writeUInt32BE(ibm(payload));
  return Buffer.concat([head, payload, tail]);
}

const stats = { connected: 0, connectFailures: 0, disconnects: 0, loginAcks: 0, packetsSent: 0, recordsSent: 0,
  packetsAcked: 0, ackTimeouts: 0, ackMismatches: 0, latencies: [] };
const percentile = (values, p) => {
  if (!values.length) return null;
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.min(sorted.length - 1, Math.ceil(p / 100 * sorted.length) - 1)];
};

function simulate(index, stopAt) {
  const imei = (imeiBase + BigInt(index)).toString();
  const teltonika = index < Math.round(devices * teltonikaShare);
  const port = teltonika ? teltonikaPort : gt06Port;
  let serial = 1, lat = centre.lat + (index % 100) / 1000, lon = centre.lon + Math.floor(index / 100) / 1000, heading = (index * 37) % 360;
  let timer = null, pending = null, buffer = Buffer.alloc(0), loggedIn = false;
  const socket = net.connect({ host, port });
  socket.setNoDelay(true);
  const next = () => {
    const samples = [];
    for (let i = 0; i < recordsPerPacket; i++) {
      heading = (heading + 3) % 360;
      lat += Math.cos(heading * Math.PI / 180) * 0.0001;
      lon += Math.sin(heading * Math.PI / 180) * 0.0001;
      samples.push({ time: Date.now() - (recordsPerPacket - 1 - i) * 1000, lat, lon, heading, speed: 35 + (index % 20), satellites: 9, ignition: true });
    }
    return samples;
  };
  const send = () => {
    if (Date.now() >= stopAt) { clearInterval(timer); socket.end(); return; }
    if (teltonika) {
      if (!loggedIn) return;
      if (pending) { stats.ackTimeouts++; pending = null; }
      const samples = next();
      pending = { sentAt: performance.now(), records: samples.length };
      socket.write(teltonikaPacket(samples));
      stats.recordsSent += samples.length;
    } else {
      for (const sample of next()) { socket.write(gt06Position(sample, serial++ & 0xffff)); stats.recordsSent++; }
    }
    stats.packetsSent++;
  };
  socket.on('connect', () => {
    stats.connected++;
    socket.write(teltonika ? teltonikaLogin(imei) : gt06Login(imei, serial++));
    if (!teltonika) loggedIn = true;
    timer = setInterval(send, intervalMs);
    setTimeout(send, Math.random() * intervalMs);
  });
  socket.on('data', (chunk) => {
    buffer = Buffer.concat([buffer, chunk]);
    if (teltonika) {
      if (!loggedIn && buffer.length >= 1) { loggedIn = buffer[0] === 1; stats.loginAcks += loggedIn ? 1 : 0; buffer = buffer.subarray(1); }
      while (buffer.length >= 4) {
        const count = buffer.readUInt32BE(0); buffer = buffer.subarray(4);
        if (pending) {
          if (count !== pending.records) stats.ackMismatches++;
          stats.latencies.push(performance.now() - pending.sentAt); stats.packetsAcked++; pending = null;
        }
      }
    } else {
      while (buffer.length >= 10) {
        if (buffer[3] === 0x01) stats.loginAcks++;
        buffer = buffer.subarray(10);
      }
    }
  });
  socket.on('error', () => { if (!stats.connected) stats.connectFailures++; });
  socket.on('close', () => { clearInterval(timer); if (Date.now() < stopAt) stats.disconnects++; });
}

const started = Date.now(), stopAt = started + durationMs;
for (let i = 0; i < devices; i++) setTimeout(() => simulate(i, stopAt), rampMs * i / Math.max(1, devices));
const report = setInterval(() => {
  console.log(`t=${Math.round((Date.now() - started) / 1000)}s connected=${stats.connected} sent=${stats.packetsSent} acked=${stats.packetsAcked} p95=${percentile(stats.latencies, 95)?.toFixed(1) ?? '-'}ms timeouts=${stats.ackTimeouts} disconnects=${stats.disconnects}`);
}, 10000);
setTimeout(() => {
  clearInterval(report);
  const summary = { host, devices, intervalSeconds: intervalMs / 1000, durationSeconds: durationMs / 1000, recordsPerPacket, teltonikaShare,
    connected: stats.connected, connectFailures: stats.connectFailures, disconnects: stats.disconnects, loginAcks: stats.loginAcks,
    packetsSent: stats.packetsSent, recordsSent: stats.recordsSent, recordsPerSecond: +(stats.recordsSent / (durationMs / 1000)).toFixed(1),
    teltonikaPacketsAcked: stats.packetsAcked, ackTimeouts: stats.ackTimeouts, ackMismatches: stats.ackMismatches,
    commitAckLatencyMs: { p50: percentile(stats.latencies, 50), p95: percentile(stats.latencies, 95), p99: percentile(stats.latencies, 99), max: percentile(stats.latencies, 100) } };
  console.log(JSON.stringify(summary, null, 2));
  if (out) fs.writeFileSync(out, JSON.stringify(summary, null, 2));
  process.exit(0);
}, durationMs + 5000);
