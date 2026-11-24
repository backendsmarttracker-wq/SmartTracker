import test from 'node:test';
import assert from 'node:assert/strict';
import { applyRuleType, buildRuleInput, emptyRuleForm, groupTypes, parseNumber, ruleToForm, serverMessage, thresholdText, validateRuleForm } from '../src/lib/alertRules.ts';

const ORG = '11111111-2222-4333-8444-555555555555';
const DEVICE = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee';
const ZONE = 'bbbbbbbb-cccc-4ddd-8eee-ffffffffffff';
const types = [
  { type: 'OVERSPEED', label: 'Overspeed', category: 'Driving', conditionFields: ['speedKph', 'schedule'], defaults: { speedKph: 100 } },
  { type: 'GEOFENCE_ENTER', label: 'Geofence enter', category: 'Zones & places', conditionFields: ['geofenceIds', 'schedule'], defaults: {} },
  { type: 'POI_EXIT', label: 'Place exit', category: 'Zones & places', conditionFields: ['placeIds'], defaults: {} },
  { type: 'LOW_INTERNAL_BATTERY', label: 'Low internal battery', category: 'Power & battery', conditionFields: ['voltage'], defaults: { voltage: 3.4 } },
  { type: 'POWER_CUT', label: 'Power cut', category: 'Power & battery', conditionFields: [], defaults: {} },
];
const byType = (name) => types.find((type) => type.type === name);

test('choosing a type fills defaults and follows the type label until the name is edited', () => {
  let form = applyRuleType(emptyRuleForm(ORG), byType('OVERSPEED'));
  assert.equal(form.name, 'Overspeed');
  assert.equal(form.speedKph, '100');
  form = applyRuleType(form, byType('LOW_INTERNAL_BATTERY'));
  assert.equal(form.name, 'Low internal battery');
  assert.equal(form.voltage, '3.4');
  form = applyRuleType({ ...form, name: 'Backup cell', nameEdited: true }, byType('POWER_CUT'));
  assert.equal(form.name, 'Backup cell');
});

test('payload sends only the fields of the type, as numbers, with no undefined or NaN', () => {
  const form = { ...applyRuleType(emptyRuleForm(ORG), byType('OVERSPEED')), name: '  Highway  ', speedKph: ' 120 ', voltage: 'abc', geofenceIds: [ZONE],
    vehicleIds: [DEVICE, DEVICE, '359339077123456'], emails: [' ops@example.com ', 'OPS@example.com'], cooldownMinutes: '15' };
  const body = buildRuleInput(form, byType('OVERSPEED'), { includeOrganisation: true });
  assert.deepEqual(body, {
    organisationId: ORG, name: 'Highway', type: 'OVERSPEED', enabled: true,
    conditions: { speedKph: 120, schedule: null }, vehicleIds: [DEVICE],
    notifyWeb: true, notifyEmail: false, emails: ['ops@example.com'], cooldownMinutes: 15,
  });
  const json = JSON.stringify(body);
  assert.ok(!/NaN|undefined/.test(json));
});

test('zone, place and schedule conditions are built per type', () => {
  const geofence = buildRuleInput({ ...applyRuleType(emptyRuleForm(), byType('GEOFENCE_ENTER')), geofenceIds: [ZONE, 'nope'], scheduled: true, days: [5, 1, 1], start: '22:00', end: '06:00' }, byType('GEOFENCE_ENTER'), { includeOrganisation: false });
  assert.deepEqual(geofence.conditions, { geofenceIds: [ZONE], schedule: { days: [1, 5], start: '22:00', end: '06:00' } });
  assert.equal('organisationId' in geofence, false);
  const place = buildRuleInput({ ...applyRuleType(emptyRuleForm(), byType('POI_EXIT')), placeIds: [], scheduled: true }, byType('POI_EXIT'), { includeOrganisation: false });
  assert.deepEqual(place.conditions, { placeIds: [] });
  const plain = buildRuleInput(applyRuleType(emptyRuleForm(), byType('POWER_CUT')), byType('POWER_CUT'), { includeOrganisation: false });
  assert.deepEqual(plain.conditions, {});
});

test('validation mirrors the contract ranges', () => {
  const base = applyRuleType(emptyRuleForm(ORG), byType('OVERSPEED'));
  assert.deepEqual(validateRuleForm(base, byType('OVERSPEED'), { requireOrganisation: true }), {});
  const bad = validateRuleForm({ ...base, organisationId: '', name: '   ', speedKph: '301', cooldownMinutes: '1441', emails: ['a@b.co', 'not-an-email'], scheduled: true, days: [] }, byType('OVERSPEED'), { requireOrganisation: true });
  assert.deepEqual(Object.keys(bad).sort(), ['cooldownMinutes', 'emails', 'name', 'organisationId', 'schedule', 'speedKph']);
  assert.match(bad.emails, /not-an-email/);
  assert.ok(validateRuleForm({ ...base, speedKph: '1e2' }, byType('OVERSPEED'), { requireOrganisation: false }).speedKph);
  assert.ok(validateRuleForm({ ...base, speedKph: '99.5' }, byType('OVERSPEED'), { requireOrganisation: false }).speedKph);
  assert.ok(validateRuleForm({ ...base, name: 'x'.repeat(121) }, byType('OVERSPEED'), { requireOrganisation: false }).name);
  assert.ok(validateRuleForm({ ...base, emails: Array.from({ length: 11 }, (_, i) => `u${i}@example.com`) }, byType('OVERSPEED'), { requireOrganisation: false }).emails);
  assert.ok(validateRuleForm({ ...base, scheduled: true, start: '08:00', end: '08:00' }, byType('OVERSPEED'), { requireOrganisation: false }).schedule);
  assert.ok(validateRuleForm({ ...base, vehicleIds: ['359339077123456'] }, byType('OVERSPEED'), { requireOrganisation: false }).vehicleIds);
  assert.ok(validateRuleForm({ ...base, type: '' }, undefined, { requireOrganisation: false }).type);
  const battery = applyRuleType(emptyRuleForm(), byType('LOW_INTERNAL_BATTERY'));
  assert.ok(validateRuleForm({ ...battery, voltage: '11.5' }, byType('LOW_INTERNAL_BATTERY'), { requireOrganisation: false }).voltage);
  assert.deepEqual(validateRuleForm({ ...battery, voltage: '3.3' }, byType('LOW_INTERNAL_BATTERY'), { requireOrganisation: false }), {});
  assert.equal(parseNumber('0', { min: 0, max: 1440, integer: true }), 0);
  assert.equal(parseNumber('', { min: 0, max: 1440, integer: true }), null);
});

test('editing and duplicating keep the saved settings', () => {
  const rule = { id: 'r1', organisationId: ORG, name: 'Overspeed', type: 'OVERSPEED', enabled: false, conditions: { speedKph: 80, schedule: { days: [7, 6], start: '00:00', end: '23:59' } },
    vehicleIds: [DEVICE], notifyWeb: false, notifyEmail: true, emails: ['ops@example.com'], cooldownMinutes: 0 };
  const edit = ruleToForm(rule, byType('OVERSPEED'));
  assert.equal(edit.nameEdited, false);
  assert.equal(edit.enabled, false);
  assert.equal(edit.cooldownMinutes, '0');
  assert.deepEqual(edit.days, [6, 7]);
  const body = buildRuleInput(edit, byType('OVERSPEED'), { includeOrganisation: false });
  assert.deepEqual(body.conditions, { speedKph: 80, schedule: { days: [6, 7], start: '00:00', end: '23:59' } });
  assert.equal(body.cooldownMinutes, 0);
  const copy = ruleToForm(rule, byType('OVERSPEED'), true);
  assert.equal(copy.name, 'Copy of Overspeed');
  assert.equal(copy.enabled, true);
});

test('helpers group types, describe thresholds and surface server messages', () => {
  assert.deepEqual(groupTypes(types).map((group) => group.category), ['Driving', 'Zones & places', 'Power & battery']);
  assert.equal(thresholdText({ type: 'OVERSPEED', conditions: { speedKph: 90 } }), '> 90 km/h');
  assert.equal(thresholdText({ type: 'POWER_CUT', conditions: {} }), '—');
  assert.equal(serverMessage({ message: 'conditions.speedKph must be between 5 and 300' }, 'x'), 'conditions.speedKph must be between 5 and 300');
  assert.equal(serverMessage(null, 'fallback'), 'fallback');
});
