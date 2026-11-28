import { test } from 'node:test';
import assert from 'node:assert/strict';
import { videoLiveOperation, videoRecorderOperation, videoMediaQuery } from '../src/lib/videoRoutePolicy.ts';
const id='12345678-1234-1234-1234-123456789012';
test('Live proxy exposes only managed viewer and scoped media operations',()=>{
  assert.equal(videoLiveOperation('POST',[]),true);
  assert.equal(videoLiveOperation('GET',[id]),true);
  assert.equal(videoLiveOperation('DELETE',[id]),true);
  assert.equal(videoLiveOperation('GET',[id,'hls','seg_1.ts']),true);
  assert.equal(videoLiveOperation('POST',[id,'whep']),true);
  assert.equal(videoLiveOperation('PATCH',[id,'whep',id]),true);
  for(const path of [[id,'hls','../secret.ts'],[id,'hls','https://other.test/file.ts'],[id,'private'],['invalid']])assert.equal(videoLiveOperation('GET',path),false);
  assert.equal(videoLiveOperation('POST',[id,'hls','seg.ts']),false);
});
test('Media query rejects extra parameters and duplicate or malformed grants',()=>{
  const token='1795860000.'+'a'.repeat(43);
  assert.equal(videoMediaQuery(new URLSearchParams({token})),'?token='+token);
  assert.equal(videoMediaQuery(new URLSearchParams({token,url:'https://other.test'})),null);
  assert.equal(videoMediaQuery(new URLSearchParams('token='+token+'&token='+token)),null);
  assert.equal(videoMediaQuery(new URLSearchParams({token:'bad'})),null);
});
test('Recorder proxy exposes commissioning, command history and managed recording control only',()=>{
  assert.equal(videoRecorderOperation('POST',['enrolment']),true);
  assert.equal(videoRecorderOperation('GET',['commands']),true);
  assert.equal(videoRecorderOperation('GET',['recordings',id]),true);
  assert.equal(videoRecorderOperation('POST',['recordings',id]),false);
  assert.equal(videoRecorderOperation('GET',['recordings','invalid']),false);
  assert.equal(videoRecorderOperation('POST',['recording-upload',id,'control']),true);
  assert.equal(videoRecorderOperation('GET',['enrolment']),false);
  assert.equal(videoRecorderOperation('POST',['raw-socket']),false);
});
