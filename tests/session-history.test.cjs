const test = require('node:test');
const assert = require('node:assert/strict');
const { createSessionHistory, isFreshRealReading, STORAGE_KEY } = require('../pwa/session-history.js');

function memoryStorage(initial = null) {
  let value = initial;
  return {
    getItem: () => value,
    setItem: (_key, next) => { value = next; },
    value: () => value,
  };
}

function livePayload(source = 'tcp', current = 100) {
  const probe = (value) => ({ current_c: value, target_c: value + 10 });
  return {
    source,
    demo: false,
    state: 'live',
    age_seconds: 0,
    reading: { pit: probe(current), probe1: probe(current - 30), probe2: probe(current - 20) },
  };
}

test('fresh real reading contract requires supported transport and age from zero through five seconds', () => {
  for (const age of [0, 5]) {
    assert.equal(isFreshRealReading({ ...livePayload(), age_seconds: age }), true);
  }
  for (const age of [-0.01, 5.01, Infinity, NaN, undefined]) {
    assert.equal(isFreshRealReading({ ...livePayload(), age_seconds: age }), false);
  }
  for (const invalid of [
    { ...livePayload(), demo: true },
    { ...livePayload(), state: 'stale' },
    { ...livePayload(), source: 'unknown' },
    { ...livePayload(), reading: null },
  ]) {
    assert.equal(isFreshRealReading(invalid), false);
  }
});

test('local history stores only fresh real readings and excludes simulation', () => {
  const storage = memoryStorage();
  const history = createSessionHistory(storage);
  assert.equal(history.record({ ...livePayload(), demo: true }, 1_000), false);
  assert.equal(history.record({ ...livePayload(), state: 'disconnected' }, 2_000), false);
  assert.deepEqual(history.list(), []);
  assert.equal(storage.value(), null);

  assert.equal(history.record(livePayload(), 10_000), true);
  assert.equal(history.record(livePayload('tcp', 120), 20_000), false);
  assert.equal(history.record(livePayload('tcp', 120), 70_000), true);
  const session = history.list()[0];
  assert.equal(session.samples.length, 2);
  assert.equal(session.samples[1].values.pit.current, 120);
  assert.equal(session.samples[1].offsetMs, 60_000);
  assert.equal(JSON.parse(storage.value()).length, 1);
});

test('history refuses stale, future-dated and unaged readings', () => {
  for (const age of [5.01, -1, undefined]) {
    const history = createSessionHistory(memoryStorage());
    assert.equal(history.record({ ...livePayload(), age_seconds: age }, 10_000), false);
    assert.deepEqual(history.list(), []);
  }
});

test('changing transport closes the prior session and starts a new local record', () => {
  const history = createSessionHistory(memoryStorage());
  history.record(livePayload('tcp'), 100_000);
  history.record(livePayload('ble', 130), 160_000);
  const sessions = history.list();
  assert.equal(sessions.length, 2);
  assert.equal(sessions[0].source, 'tcp');
  assert.equal(sessions[0].endedAt, 160_000);
  assert.equal(sessions[1].source, 'ble');
  assert.equal(sessions[1].endedAt, null);
});

test('reload closes interrupted sessions and retains a bounded count', () => {
  const storage = memoryStorage();
  const history = createSessionHistory(storage, { maxSessions: 2 });
  history.record(livePayload(), 1_000);
  const restored = createSessionHistory(storage, { maxSessions: 2 });
  assert.equal(restored.list()[0].endedAt, 1_000);

  restored.record(livePayload(), 10_000);
  restored.finish(20_000);
  restored.record(livePayload(), 30_000);
  restored.finish(40_000);
  restored.record(livePayload(), 50_000);
  assert.equal(restored.list().length, 2);
  assert.equal(restored.list()[0].startedAt, 30_000);
});

test('sample count is capped and invalid temperatures become unavailable', () => {
  const history = createSessionHistory(memoryStorage(), { sampleIntervalMs: 1 });
  for (let index = 0; index < 725; index += 1) {
    history.record(livePayload('tcp', index === 0 ? 500 : 100), index * 1_000);
  }
  const samples = history.list()[0].samples;
  assert.equal(samples.length, 720);
  assert.equal(samples.at(-1).values.pit.current, 100);
  assert.equal(samples[0].values.pit.current, 100);
});

test('CSV export includes only session times, transport and temperature samples', () => {
  const history = createSessionHistory(memoryStorage());
  history.record(livePayload(), 1_700_000_000_000);
  history.record(livePayload('tcp', 120), 1_700_000_060_000);
  history.finish(1_700_000_070_000);

  const csv = history.toCsv(history.list());
  const lines = csv.trimEnd().split('\r\n');
  assert.equal(lines[0], 'session_started_at_utc,sample_time_utc,transport,elapsed_seconds,pit_c,pit_target_c,probe1_c,probe1_target_c,probe2_c,probe2_target_c');
  assert.equal(lines.length, 3);
  assert.match(lines[1], /^2023-11-14T22:13:20\.000Z,2023-11-14T22:13:20\.000Z,Wi-Fi,0,100,110,70,80,80,90$/);
  assert.match(lines[2], /,Wi-Fi,60,120,130,90,100,100,110$/);
  assert.doesNotMatch(csv, /1700000000000-tcp|session-id|grill-name|192\.168\./);
});

test('CSV export returns a safe header for empty or absent history', () => {
  const history = createSessionHistory(memoryStorage());
  assert.equal(history.toCsv([]), 'session_started_at_utc,sample_time_utc,transport,elapsed_seconds,pit_c,pit_target_c,probe1_c,probe1_target_c,probe2_c,probe2_target_c\r\n');
  assert.equal(history.toCsv(null), history.toCsv([]));
});

test('clear removes local records and storage failures do not break monitoring', () => {
  const storage = memoryStorage();
  const history = createSessionHistory(storage);
  history.record(livePayload(), 1_000);
  history.clear();
  assert.deepEqual(history.list(), []);
  assert.deepEqual(JSON.parse(storage.value()), []);
  assert.equal(STORAGE_KEY, 'open-akorn-cook-sessions-v1');

  const failing = { getItem: () => null, setItem: () => { throw new Error('quota'); } };
  const noStorage = createSessionHistory(failing);
  assert.doesNotThrow(() => noStorage.record(livePayload(), 1_000));
  assert.equal(noStorage.storageAvailable(), false);
});
