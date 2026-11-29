import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import ts from 'typescript';
const loaded={exports:{}};
new Function('module','exports',ts.transpileModule(readFileSync(new URL('../src/lib/calibration.ts',import.meta.url),'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS}}).outputText)(loaded,loaded.exports);
const {parseCalibration}=loaded.exports;
test('manual example and CSV header preserve measured points',()=>{
 assert.deepEqual(parseCalibration('\uFEFFraw,litres\r\n150,10\r\n500,20\r\n1200,40',100,3200),[[150,10],[500,20],[1200,40]]);
 assert.deepEqual(parseCalibration('10;0\n20;0\n30;10'),[[10,0],[20,0],[30,10]]);
});
test('rejects missing, invalid, unsorted and out-of-range measurements',()=>{
 for(const input of ['', '1,1', '1,\n2,3','1,1\n1,2','2,1\n1,2','1,2\n2,1','1,NaN\n2,3','1,1,1\n2,2','-1,0\n2,2']) assert.throws(()=>parseCalibration(input));
 assert.throws(()=>parseCalibration('1,1\n2,101',100));
 assert.throws(()=>parseCalibration('1,1\n200,10',100,100));
 assert.throws(()=>parseCalibration(Array.from({length:257},(_,i)=>`${i},${i}`).join('\n')));
});
