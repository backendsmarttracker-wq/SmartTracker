import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { readFileSync } from 'node:fs';
import ts from 'typescript';
const require=createRequire(import.meta.url),filename=new URL('../src/lib/gpsTrace.ts',import.meta.url);
const source=ts.transpileModule(readFileSync(filename,'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS}}).outputText;
const loaded={exports:{}};new Function('module','exports','require',source)(loaded,loaded.exports,require);
const {traceBreak,traceGeometry,validTracePoint}=loaded.exports;
const point=(seconds,lng=3,speed=0)=>({latitude:6,longitude:lng,eventTime:new Date(Date.UTC(2026,10,27)+seconds*1000).toISOString(),speedKph:speed});
test('gaps, reverse clocks and impossible jumps break trail geometry',()=>{
 assert.equal(traceBreak(point(0),point(301)),true);assert.equal(traceBreak(point(20),point(10)),true);
 assert.equal(traceBreak(point(0),point(1,4,60)),true);assert.equal(traceBreak(point(0),point(30,3.001,30)),false);
 assert.deepEqual(traceGeometry([point(0),point(30,3.001,30),point(600,4,30)]).breaks,[2]);
});
test('parked drift and broken legs do not inflate playback distance',()=>{
 assert.equal(traceGeometry([point(0),point(30,3.00001)]).cumulative[1],0);
 assert.equal(traceGeometry([point(0),point(600,4,30)]).cumulative[1],0);
 assert.ok(traceGeometry([point(0,3,30),point(30,3.001,30)]).cumulative[1]>100);
 assert.equal(validTracePoint({...point(0),latitude:NaN}),false);
});
