import assert from 'node:assert/strict';
import test from 'node:test';
import { clearProbePreferences, defaults, isExitIp, orderMembers, probeKey, probeTitle, readProbePreferences } from '../src/utils/probe-preferences.ts';

function storage(t) {
  const original = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  const mock = Object.create({
    getItem(key) { return this[key] ?? null; },
    setItem(key, value) { this[key] = String(value); },
    removeItem(key) { delete this[key]; },
    clear() { for (const key of Object.keys(this)) delete this[key]; },
  });
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: mock });
  t.after(() => original ? Object.defineProperty(globalThis, 'localStorage', original) : delete globalThis.localStorage);
  return mock;
}

test('saved order uses node IDs and only sorts the current visible group', () => {
  const roster = [12, 55, 3, 9, 8].map(id => ({ id }));
  const members = [4, 3, 1, 2];
  assert.deepEqual(orderMembers(members, roster, [3, 12, 55, 404]), [2, 1, 4, 3]);
  assert.deepEqual(members, [4, 3, 1, 2]);
  assert.deepEqual(orderMembers(members, roster), members);
});

test('malformed preferences fall back safely', t => {
  const data = storage(t);
  data.setItem(probeKey(1), '{');
  assert.deepEqual(readProbePreferences(probeKey(1)), defaults);
  data.setItem(probeKey(1), JSON.stringify({
    theme: 'invalid', interval: -1, notes: { 1: 'memo', 2: {} },
    orders: { 4: [1, 2], 6: ['a'] }, title: 'invalid', viewAsUser: 'false',
  }));
  assert.deepEqual(readProbePreferences(probeKey(1)), {
    ...defaults, theme: undefined, notes: { 1: 'memo' }, orders: { 4: [1, 2] },
  });
});

test('foreground and background intervals use milliseconds and migrate saved seconds', t => {
  const data = storage(t);
  const key = probeKey(1);
  const read = () => {
    const { foregroundMs, backgroundMs } = readProbePreferences(key);
    return [foregroundMs, backgroundMs];
  };
  assert.deepEqual(read(), [2000, 10000]);
  data.setItem(key, JSON.stringify({ interval: 5 }));
  assert.deepEqual(read(), [5000, 10000]);
  data.setItem(key, JSON.stringify({ foregroundMs: 375, backgroundMs: 12345 }));
  assert.deepEqual(read(), [375, 12345]);
  data.setItem(key, JSON.stringify({ foregroundMs: 0, backgroundMs: 2147483648 }));
  assert.deepEqual(read(), [2000, 10000]);
  data.setItem(key, JSON.stringify({ foregroundMs: 1.5, backgroundMs: 15000 }));
  assert.deepEqual(read(), [2000, 15000]);
  clearProbePreferences();
  assert.deepEqual(read(), [2000, 10000]);
});

test('logout keeps preferences by account and reset removes only probe preferences', async t => {
  const data = storage(t);
  const { safeLogout } = await import('../src/utils/logout.ts');
  data.setItem('heroui-theme', 'dark');
  data.setItem('token', 'previous');
  for (const id of [5, 17]) data.setItem(probeKey(id), JSON.stringify({ notes: { 2: 'node-' + id } }));
  safeLogout();
  assert.equal(data.getItem('token'), null);
  assert.equal(readProbePreferences(probeKey(5)).notes[2], 'node-5');
  assert.equal(readProbePreferences(probeKey(17)).notes[2], 'node-17');
  data.setItem('token', 'current');
  data.setItem('flux-probe:v1:unrelated', 'keep');
  clearProbePreferences();
  assert.deepEqual({ ...data }, { token: 'current', 'heroui-theme': 'dark', 'flux-probe:v1:unrelated': 'keep' });
});

test('only administrator view can use a locally entered exit IP as title', t => {
  const data = storage(t);
  const node = { id: 23, name: 'West' };
  for (const value of ['2001:db8::1', '192.0.2.45']) assert.ok(isExitIp(value));
  for (const value of ['2001:::1', '10.2.3.256', 'host', '192.0.2.1:80']) assert.ok(!isExitIp(value));
  data.setItem(probeKey(1), JSON.stringify({ exitIps: { 23: '2001:db8::1' }, notes: { 23: 'Lab' } }));
  const preferences = readProbePreferences(probeKey(1));
  assert.equal(probeTitle(node, preferences, true), '2001:db8::1');
  assert.equal(probeTitle(node, preferences, false), 'West');
  assert.equal(probeTitle(node, defaults, true), 'West');
  assert.equal(probeTitle(node, { ...preferences, title: 'note' }, true), 'Lab');
});
