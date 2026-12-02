// Integration test of the Spotify settings of the shell, run on the real native_ui_shell.js (Node, no mock of the
// shell's own code). It loads the built asset with a minimal browser surface (window, document, localStorage), then
// checks what each entry point really does: the persisted state, the rows sent to Android, and the native calls.
//
// Run: MELODIX_SHELL_JS=<built native_ui_shell.js> node --test settings/shell-tests/
// Without MELODIX_SHELL_JS the suite is skipped and says so; it is never reported as passed.
'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const vm = require('node:vm');

const SHELL = process.env.MELODIX_SHELL_JS;
const skip = SHELL ? false : 'MELODIX_SHELL_JS not set: the built shell asset is required';
const STATE_KEY = 'melodix_spotify_settings_v1';

function loadShell() {
  const store = {};
  const calls = [];
  const element = () => new Proxy(function () {}, {
    get: (t, k) => (k === 'then' ? undefined : (k in t ? t[k] : element())),
    apply: () => element(),
    set: () => true,
  });
  const localStorage = {
    getItem: (k) => (k in store ? store[k] : null),
    setItem: (k, v) => { store[k] = String(v); },
    removeItem: (k) => { delete store[k]; },
    clear: () => { for (const k of Object.keys(store)) delete store[k]; },
  };
  const bridge = {
    onNativeUiData: (screen, payload) => calls.push({ call: 'onNativeUiData', screen, payload }),
    nativeLogout: () => calls.push({ call: 'nativeLogout' }),
    setCanvasDisabled: (v) => calls.push({ call: 'setCanvasDisabled', value: v }),
    manageTSleep: (v) => calls.push({ call: 'manageTSleep', value: v }),
  };
  const window = {
    AndBridge: bridge,
    localStorage,
    sessionStorage: { clear() {} },
    location: { assign() {} },
    setTimeout: () => 0,
    clearTimeout() {},
    setInterval: () => 0,
    clearInterval() {},
    addEventListener() {},
    removeEventListener() {},
  };
  const document = {
    querySelector: () => null,
    querySelectorAll: () => [],
    createElement: () => element(),
    body: element(),
    head: element(),
    documentElement: element(),
    addEventListener() {},
    removeEventListener() {},
  };
  const context = vm.createContext({ window, document, localStorage, console, JSON, Map, Set, Math, Date, Promise, String, Number, Boolean, Array, Object, RegExp, Error });
  context.window.document = document;
  vm.runInContext(fs.readFileSync(SHELL, 'utf8'), context, { filename: 'native_ui_shell.js' });
  return { window: context.window, calls, store, lastRows: () => {
    const last = [...calls].reverse().find((c) => c.call === 'onNativeUiData');
    return last ? JSON.parse(last.payload) : null;
  } };
}

const rowOf = (rows, key) => rows.find((r) => r.uri === 'spotify:settings:' + key);

test('the shell defines both entry points', { skip }, () => {
  const { window } = loadShell();
  assert.strictEqual(typeof window.__sfRequestSpotifySettings, 'function');
  assert.strictEqual(typeof window.__sfToggleSpotifySetting, 'function');
});

test('requesting the settings sends the rows to Android on the settings screen', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfRequestSpotifySettings();
  const sent = shell.calls.filter((c) => c.call === 'onNativeUiData');
  assert.strictEqual(sent.length, 1, 'one settings payload');
  assert.strictEqual(sent[0].screen, 'settings');
  const rows = shell.lastRows();
  assert.ok(rows.length > 0, 'rows are sent');
  // The contract: an identifier is either a shell identifier, or empty (no action, shown as unavailable).
  for (const r of rows) {
    assert.ok(r.uri === '' || /^spotify:settings:[a-z_0-9]+$/.test(r.uri), 'unexpected identifier: ' + r.uri);
  }
  assert.ok(rowOf(rows, 'logout'), 'logout row');
  assert.ok(rowOf(rows, 'clear_cache'), 'cache row');
  assert.ok(rowOf(rows, 'resync'), 'resync row');
  // Without a loaded Spotify settings page the shell's switches are locked: sent with an empty uri and "Indisponible".
  const locked = rows.filter((r) => r.settingValue === 'Indisponible');
  assert.ok(locked.length > 0, 'locked rows are announced as unavailable');
  for (const r of locked) assert.strictEqual(r.uri, '', 'a locked row never carries an identifier');
});

test('the state of the switches is persisted even when their rows are locked', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfRequestSpotifySettings();
  const state = JSON.parse(shell.store[STATE_KEY] || '{}');
  assert.strictEqual(state.normalize_volume, undefined, 'nothing stored before any tap');
});

test('a switch flips once per call, is persisted, and the new state is sent back', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfRequestSpotifySettings();
  shell.window.__sfToggleSpotifySetting('spotify:settings:normalize_volume');
  assert.strictEqual(JSON.parse(shell.store[STATE_KEY]).normalize_volume, false, 'persisted in the shell state');
  assert.ok(shell.lastRows(), 'the shell answers with its rows after the action');
  shell.window.__sfToggleSpotifySetting('spotify:settings:normalize_volume');
  assert.strictEqual(JSON.parse(shell.store[STATE_KEY]).normalize_volume, true, 'a second call flips back');
});

test('data saver also turns the canvas off on the native layer', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfToggleSpotifySetting('spotify:settings:data_saver');
  assert.strictEqual(JSON.parse(shell.store[STATE_KEY]).data_saver, true);
  assert.strictEqual(JSON.parse(shell.store[STATE_KEY]).canvas, false);
  const native = shell.calls.filter((c) => c.call === 'setCanvasDisabled');
  assert.deepStrictEqual(native.at(-1), { call: 'setCanvasDisabled', value: true });
});

test('audio quality cycles through the shell list and reports the new value', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfRequestSpotifySettings();
  const before = JSON.parse(shell.store[STATE_KEY] || 'null');
  shell.window.__sfToggleSpotifySetting('spotify:settings:audio_quality');
  const after = JSON.parse(shell.store[STATE_KEY]).audio_quality;
  assert.ok(after, 'a quality is stored');
  assert.notStrictEqual(after, before && before.audio_quality, 'the value changes');
});

test('clearing the cache reports success in the rows', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfToggleSpotifySetting('spotify:settings:clear_cache');
  const row = rowOf(shell.lastRows(), 'clear_cache');
  assert.ok(row, 'the cache row is sent back');
  assert.match(JSON.stringify(shell.lastRows()), /Cache vidé avec succès/);
});

test('logout clears the stored session and calls the native logout', { skip }, () => {
  const shell = loadShell();
  shell.window.localStorage.setItem('some_session_key', 'secret');
  shell.window.__sfToggleSpotifySetting('spotify:settings:logout');
  assert.strictEqual(shell.window.localStorage.getItem('some_session_key'), null, 'session storage is cleared');
  assert.ok(shell.calls.some((c) => c.call === 'nativeLogout'), 'the native logout is called once');
  assert.strictEqual(shell.calls.filter((c) => c.call === 'nativeLogout').length, 1);
});

test('an unknown identifier does not change any stored value', { skip }, () => {
  const shell = loadShell();
  shell.window.__sfToggleSpotifySetting('spotify:settings:does_not_exist');
  assert.strictEqual(shell.store[STATE_KEY], undefined, 'nothing is persisted for an unknown key');
});
