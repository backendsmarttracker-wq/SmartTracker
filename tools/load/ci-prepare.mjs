#!/usr/bin/env node
// Prepares a disposable performance environment through the public API: raises the default fleet
// account's vehicle limit, registers simulated trackers and assigns each one a tracking licence.
// Used by the performance workflow; never point it at a real deployment.
//   EMAIL=... PASSWORD=... node tools/load/ci-prepare.mjs --api http://127.0.0.1:8080 --devices 500
import crypto from 'node:crypto';

const args = Object.fromEntries(process.argv.slice(2).reduce((pairs, value, index, all) => {
  if (value.startsWith('--')) pairs.push([value.slice(2), all[index + 1]]);
  return pairs;
}, []));
const api = args.api || 'http://127.0.0.1:8080';
const devices = Number(args.devices || 500);
const imeiBase = BigInt(args['imei-base'] || '990000000100000');

async function call(path, method = 'GET', body, token, idempotent = false) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (idempotent) headers['Idempotency-Key'] = crypto.randomUUID();
  const response = await fetch(api + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  if (!response.ok) throw new Error(`${method} ${path.split('?')[0]} returned ${response.status}: ${(await response.text()).slice(0, 300)}`);
  return response.status === 204 ? null : response.json();
}

let token;
for (let attempt = 0; attempt < 60 && !token; attempt++) {
  try { token = (await call('/api/v1/auth/login', 'POST', { email: process.env.EMAIL, password: process.env.PASSWORD })).accessToken; }
  catch (error) { if (attempt === 59) throw error; await new Promise((resolve) => setTimeout(resolve, 2000)); }
}
const accounts = await call('/api/v1/admin/organisations?size=100', 'GET', null, token);
const fleet = accounts.content.find((account) => account.name === 'SmartTracker');
if (!fleet) throw new Error('Default fleet account missing');
await call(`/api/v1/accounts/${fleet.id}`, 'PUT', { vehicleLimit: devices + 100 }, token);

const imeis = Array.from({ length: devices }, (_, i) => (imeiBase + BigInt(i)).toString());
const registered = [];
for (let i = 0; i < imeis.length; i += 1000) {
  registered.push(...await call('/api/v1/admin/devices/bulk', 'POST', { imeis: imeis.slice(i, i + 1000), deviceType: 'Tracker', name: 'Load vehicle' }, token));
}
const pack = await call('/api/v1/licences', 'POST', { plan: 'ADVANCED_AI', organisationId: fleet.id, quantity: Math.min(1000, devices), durationDays: 365 }, token, true);
const packId = pack.id ?? pack.pack?.id;
if (!packId) throw new Error('Licence issuance did not return a pack id');
let assigned = 0;
for (const device of registered) {
  await call(`/api/v1/licences/${packId}/assign`, 'POST', { deviceId: device.id }, token, true);
  assigned++;
}
// Password-confirmed engine control against real Redis: a wrong password is refused, the issued
// confirmation is accepted once by the control endpoint and cannot be replayed with a new request key.
async function raw(path, body, headers = {}) {
  const response = await fetch(api + path, { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, ...headers }, body: JSON.stringify(body ?? {}) });
  return { status: response.status, body: await response.json().catch(() => null) };
}
const target = registered[0].id;
const wrong = await raw('/api/v1/auth/reauth', { password: 'not-the-owner-password', deviceId: target, action: 'IMMOBILISE' });
if (wrong.status !== 403) throw new Error(`Wrong password should be refused with 403, got ${wrong.status}`);
const confirmation = await raw('/api/v1/auth/reauth', { password: process.env.PASSWORD, deviceId: target, action: 'IMMOBILISE' });
if (confirmation.status !== 200 || !confirmation.body?.token) throw new Error(`Reauth with the correct password failed: ${confirmation.status}`);
const first = await raw(`/api/v1/devices/${target}/immobilise`, {}, { 'Idempotency-Key': crypto.randomUUID(), 'X-Reauth-Token': confirmation.body.token });
if (first.status === 403 || first.status >= 500) throw new Error(`Confirmed control was not accepted for evaluation: ${first.status} ${JSON.stringify(first.body)}`);
const replay = await raw(`/api/v1/devices/${target}/immobilise`, {}, { 'Idempotency-Key': crypto.randomUUID(), 'X-Reauth-Token': confirmation.body.token });
if (replay.status !== 403) throw new Error(`A used confirmation must not authorise another command, got ${replay.status}`);
const missingKey = await raw(`/api/v1/devices/${target}/immobilise`, {}, {});
if (missingKey.status < 400 || missingKey.status >= 500) throw new Error(`Control without confirmation or key must be refused, got ${missingKey.status}`);
console.log(JSON.stringify({ account: fleet.id, registered: registered.length, assigned,
  controlChecks: { wrongPassword: wrong.status, confirmedControl: first.status, confirmedControlMessage: first.body?.message ?? null, tokenReplay: replay.status, missingConfirmation: missingKey.status } }));
