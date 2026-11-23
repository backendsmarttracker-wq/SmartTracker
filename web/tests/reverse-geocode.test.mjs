import test from 'node:test';
import assert from 'node:assert/strict';
import { createReverseGeocoder, geocodeKey } from '../src/lib/reverseGeocode.ts';

const reply = (status, body) => ({ ok: status >= 200 && status < 300, status, json: async () => body });

test('coordinates round to four decimals and reject invalid values', () => {
  assert.equal(geocodeKey(6.524412, 3.379206), '6.5244,3.3792');
  assert.equal(geocodeKey(null, 3), null);
  assert.equal(geocodeKey(91, 0), null);
  assert.equal(geocodeKey('x', 0), null);
});

test('nearby positions share one request and concurrent callers share work', async () => {
  const urls = []; const lookup = createReverseGeocoder(async (url) => { urls.push(url); return reply(200, { label: 'Main Street' }); });
  const values = await Promise.all([lookup(6.52441, 3.37921), lookup(6.524412, 3.379206)]);
  assert.deepEqual(values, ['Main Street', 'Main Street']);
  assert.deepEqual(urls, ['/api/geocode/reverse?lat=6.5244&lon=3.3792']);
  assert.equal(await lookup(6.52440, 3.37920), 'Main Street');
  assert.equal(urls.length, 1);
});

test('no-content is remembered while failures can be retried', async () => {
  let calls = 0; const lookup = createReverseGeocoder(async () => { calls++; return reply(calls === 1 ? 503 : 204, null); });
  assert.equal(await lookup(1, 1), null);
  assert.equal(await lookup(1, 1), null);
  assert.equal(await lookup(1, 1), null);
  assert.equal(calls, 2);
});

test('an unavailable provider can recover within the same browser session', async () => {
  const original = Date.now;
  let now = original(), calls = 0;
  Date.now = () => now;
  try {
    const lookup = createReverseGeocoder(async () => ++calls === 1 ? reply(204, null) : reply(200, { label: 'Lagos, Nigeria' }));
    assert.equal(await lookup(6.5, 3.3), null);
    assert.equal(await lookup(6.5, 3.3), null);
    now += 16000;
    assert.equal(await lookup(6.5, 3.3), 'Lagos, Nigeria');
    assert.equal(calls, 2);
  } finally { Date.now = original; }
});
