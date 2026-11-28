/* eslint-disable @typescript-eslint/no-this-alias -- Browser test doubles expose their constructed instance to the test. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CabinAudioSession } from '../src/lib/cabinAudioSession.ts';
test('Talkback waits for recent recorder audio and cleanup stops microphone and queued audio', async () => {
  const originals = Object.fromEntries(['AudioContext','AudioWorkletNode','WebSocket','fetch','location','navigator'].map(key=>[key,Object.getOwnPropertyDescriptor(globalThis,key)]));
  let capture, socket, tracksStopped=0, contextClosed=0, revoked=0;const sources=[],updates=[];
  const install=(key,value)=>Object.defineProperty(globalThis,key,{value,configurable:true,writable:true});
  install('location',{protocol:'https:',host:'example.test'});
  install('navigator',{mediaDevices:{getUserMedia:async()=>({getTracks:()=>[{stop(){tracksStopped++;}}]})}});
  install('AudioContext',class { currentTime=0; state='running';destination={};audioWorklet={addModule:async()=>{}};async resume(){}async close(){contextClosed++;}createGain(){return {gain:{value:1},connect(){},disconnect(){}};}createMediaStreamSource(){return {connect(){},disconnect(){}};}createBuffer(_c,size,rate){return {duration:size/rate,getChannelData:()=>new Float32Array(size)};}createBufferSource(){const source={stopped:false,connect(){},disconnect(){},start(){},stop(){this.stopped=true;}};sources.push(source);return source;} });
  install('AudioWorkletNode',class {port={};constructor(){capture=this;}connect(){}disconnect(){} });
  install('WebSocket',class {static OPEN=1;static CLOSING=2;readyState=1;bufferedAmount=0;sent=[];constructor(){socket=this;}send(value){this.sent.push(value);}close(){this.readyState=3;} });
  install('fetch',async(url,init={})=>{if(init.method==='DELETE'){revoked++;return new Response(null,{status:204});}const body=String(url).endsWith('/ticket')?{ticket:'one-use',path:'/ws/video-cabin'}:{id:'fixture',expiresAt:new Date(Date.now()+60000).toISOString()};return new Response(JSON.stringify(body),{status:200});});
  try {
    const session=new CabinAudioSession(value=>updates.push(value),assert.fail);await session.start('camera',1,60,true);socket.onopen();session.pushToTalk(true);
    capture.port.onmessage({data:new ArrayBuffer(1280)});assert.equal(socket.sent.filter(value=>value instanceof ArrayBuffer).length,0);
    socket.onmessage({data:new ArrayBuffer(1280)});capture.port.onmessage({data:new ArrayBuffer(1280)});assert.equal(socket.sent.filter(value=>value instanceof ArrayBuffer).length,1);
    for(let n=0;n<15;n++)socket.onmessage({data:new ArrayBuffer(1280)});assert.equal(sources[0].stopped,true);
    session.stop();session.stop();assert.equal(tracksStopped,1);assert.equal(contextClosed,1);assert.equal(revoked,1);assert.equal(sources.at(-1).stopped,true);assert.equal(updates.at(-1).state,'ENDED');assert.equal(capture.port.onmessage,null);
  } finally {for(const [key,descriptor] of Object.entries(originals)){if(descriptor)Object.defineProperty(globalThis,key,descriptor);else delete globalThis[key];}}
});
