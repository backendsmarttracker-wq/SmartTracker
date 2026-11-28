import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ManagedVideoSession } from '../src/lib/managedVideoSession.ts';
const flush=()=>new Promise(resolve=>setImmediate(resolve));
const view=id=>new Response(JSON.stringify({id,token:'signed',state:'STARTING'}),{status:200});
test('A delayed start is closed before its replacement opens and duplicate cleanup is harmless',async()=>{
  const calls=[];let complete;
  const session=new ManagedVideoSession(async(url,init)=>{calls.push([url,init.method]);if(calls.length===1)return new Promise(resolve=>{complete=resolve;});return init.method==='DELETE'?new Response(null,{status:204}):view('second');});
  let updates=0;
  const closeFirst=session.open('camera',1,'SD',()=>updates++,assert.fail);await flush();closeFirst();closeFirst();
  const closeSecond=session.open('camera',1,'SD',()=>updates++,assert.fail);complete(view('first'));await flush();await flush();
  assert.deepEqual(calls,[['/api/video/live','POST'],['/api/video/live/first','DELETE'],['/api/video/live','POST']]);assert.equal(updates,1);
  closeSecond();await flush();assert.equal(calls.at(-1)[0],'/api/video/live/second');
});
test('Closing before an enqueued start avoids issuing a recorder command',async()=>{
  let calls=0;const session=new ManagedVideoSession(async()=>{calls++;return view('unused');});const close=session.open('camera',1,'SD',assert.fail,assert.fail);close();await flush();assert.equal(calls,0);
});
test('Licence or capacity denial is surfaced without claiming video is live',async()=>{
  let message='';const session=new ManagedVideoSession(async()=>new Response(JSON.stringify({message:'Video licence required'}),{status:403}));const close=session.open('camera',1,'SD',assert.fail,error=>{message=error.message;});await flush();await flush();assert.equal(message,'Video licence required');close();
});
test('Starting viewers poll readiness quickly before switching to the normal lease interval',async()=>{
  const previousSet=globalThis.setTimeout,previousClear=globalThis.clearTimeout,timers=[];let calls=0;
  globalThis.setTimeout=(callback,delay)=>{timers.push({callback,delay});return timers.length;};globalThis.clearTimeout=()=>{};
  try{
    const session=new ManagedVideoSession(async(_url,init)=>{if(init.method==='DELETE')return new Response(null,{status:204});calls++;return new Response(JSON.stringify({id:'viewer',token:'signed',state:calls<3?'STARTING':'PLAYING'}),{status:200});});
    const close=session.open('camera',1,'SD',()=>{},assert.fail);await flush();await flush();assert.equal(timers.at(-1).delay,2000);
    timers.at(-1).callback();await flush();await flush();assert.equal(timers.at(-1).delay,2000);
    timers.at(-1).callback();await flush();await flush();assert.equal(timers.at(-1).delay,15000);close();await flush();
  }finally{globalThis.setTimeout=previousSet;globalThis.clearTimeout=previousClear;}
});
