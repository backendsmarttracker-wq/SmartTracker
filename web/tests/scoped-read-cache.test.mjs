import test from 'node:test';
import assert from 'node:assert/strict';
import { createScopedReadCache, scopedReadKey } from '../src/lib/scopedReadCache.ts';

test('simultaneous same-scope reads share work and TTL expiry revalidates', async () => {
  let now = 0, loads = 0; const cache = createScopedReadCache({clock: () => now});
  const load = async () => { loads++; return {total: 21}; };
  const values = await Promise.all([cache.get('actor/account/query',load),cache.get('actor/account/query',load)]);
  assert.deepEqual(values,[{total:21},{total:21}]);assert.equal(loads,1);
  now=4999;await cache.get('actor/account/query',load);assert.equal(loads,1);
  now=5001;await cache.get('actor/account/query',load);assert.equal(loads,2);
});
test('actor, permissions, selection and query all partition cached results', () => {
  const actor={id:'one',roles:['VIEWER'],moduleAccess:{control:'READ'}};
  const key=scopedReadKey(actor,['own'],'/api/devices?page=0');
  for(const candidate of [scopedReadKey({...actor,id:'two'},['own'],'/api/devices?page=0'),scopedReadKey({...actor,moduleAccess:{control:'NONE'}},['own'],'/api/devices?page=0'),scopedReadKey(actor,['child'],'/api/devices?page=0'),scopedReadKey(actor,['own'],'/api/devices?page=1')])assert.notEqual(candidate,key);
  assert.notEqual(scopedReadKey(actor,null,'x'),scopedReadKey(actor,[],'x'));
});
test('one aborted consumer does not cancel another consumer', async () => {
  const cache=createScopedReadCache();let complete;const load=async()=>new Promise(resolve=>{complete=resolve;});const controller=new AbortController();
  const one=cache.get('shared',load,controller.signal),two=cache.get('shared',load);await Promise.resolve();controller.abort();await assert.rejects(one,{name:'AbortError'});complete(7);assert.equal(await two,7);
});
test('invalidation rejects late answers and never repopulates a signed-out cache', async () => {
  const cache=createScopedReadCache();let complete;const answer=cache.get('old',async()=>new Promise(resolve=>{complete=resolve;}));await Promise.resolve();cache.clear();complete({old:true});await assert.rejects(answer,{name:'AbortError'});assert.equal(cache.stats().entries,0);
});
test('failed reads are retried and entry count and bytes remain bounded', async () => {
  const cache=createScopedReadCache({capacity:2,byteLimit:100});await assert.rejects(cache.get('failed',async()=>{throw Error('Unavailable');}));
  assert.equal(await cache.get('failed',async()=>1),1);
  for(let index=0;index<8;index++)await cache.get(String(index),async()=>({value:'small'}));
  assert.ok(cache.stats().entries<=2);assert.ok(cache.stats().bytes<=100);
});
