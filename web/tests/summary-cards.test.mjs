import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { readFileSync } from 'node:fs';
import ts from 'typescript';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';

const require = createRequire(import.meta.url);
const previous = require.extensions['.tsx'];
require.extensions['.tsx'] = (module, filename) => module._compile(ts.transpileModule(readFileSync(filename, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true } }).outputText, filename);
const SummaryCards = require('../src/components/signature/SummaryCards.tsx').default;
if (previous) require.extensions['.tsx'] = previous; else delete require.extensions['.tsx'];
const cards = [
  { label: 'Total devices', value: 42, accent: 'blue', icon: 'cpu', filter: '' },
  { label: 'Online', value: 0, accent: 'green', icon: 'activity', filter: 'online' },
];
const render = (props = {}) => renderToStaticMarkup(createElement(SummaryCards, { cards, ...props }));

test('summary cards render labels, real counts including zero, and distinct semantic colours', () => {
  const html = render();
  assert.match(html, /Total devices/); assert.match(html, />42<\/strong>/);
  assert.match(html, /Online/); assert.match(html, />0<\/strong>/);
  assert.match(html, /data-accent="blue"/); assert.match(html, /data-accent="green"/);
});
test('loading cards retain their labels and colour instead of becoming empty shells', () => {
  const html = render({ loading: true });
  assert.match(html, /aria-busy="true"/); assert.match(html, /Total devices/); assert.match(html, /Loading count/);
  assert.doesNotMatch(html, />42<\/strong>/);
});
test('failed counts show unavailable and a retry action rather than invented zeroes', () => {
  const html = render({ cards: cards.map(card => ({ ...card, value: null })), error: 'Counts unavailable', onRetry() {} });
  assert.match(html, /role="alert"/); assert.match(html, /Count unavailable/); assert.match(html, /Retry counts/);
  assert.doesNotMatch(html, />0<\/strong>/);
});
test('selected summary filters remain keyboard accessible and indicate selection', () => {
  const html = render({ active: 'online', onFilter() {} });
  assert.match(html, /role="button" tabindex="0" aria-pressed="true"/);
});
