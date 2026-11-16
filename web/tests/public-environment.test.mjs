import test from 'node:test';
import assert from 'node:assert/strict';
import { validatePublicEnvironment } from '../src/lib/publicEnvironment.ts';

test('reviewed public origins, browser tokens and feature flags are accepted', () => {
  assert.doesNotThrow(() => validatePublicEnvironment({
    NEXT_PUBLIC_API_BASE_URL: 'https://api.smarttracker.cloud',
    NEXT_PUBLIC_MAPBOX_TOKEN: `pk.${crypto.randomUUID()}`,
    NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED: 'true',
  }));
  assert.doesNotThrow(() => validatePublicEnvironment({NEXT_PUBLIC_API_BASE_URL: 'http://127.0.0.1:8080'}));
});

test('credentials, private keys, paths, insecure remote origins and unreviewed variables fail without echoing values', () => {
  const privateValue = crypto.randomUUID();
  for (const environment of [
    {NEXT_PUBLIC_API_BASE_URL: `https://user:${privateValue}@example.test`},
    {NEXT_PUBLIC_API_BASE_URL: 'https://api.smarttracker.cloud/path'},
    {NEXT_PUBLIC_API_BASE_URL: 'http://api.smarttracker.cloud'},
    {NEXT_PUBLIC_MAPBOX_TOKEN: `sk.${privateValue}`},
    {NEXT_PUBLIC_ADMIN_SECRET: privateValue},
    {NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED: 'anything'},
  ]) {
    let rejected;
    try { validatePublicEnvironment(environment); } catch (error) { rejected = error; }
    assert.ok(rejected instanceof Error);
    assert.equal(rejected.message.includes(privateValue), false);
  }
});
