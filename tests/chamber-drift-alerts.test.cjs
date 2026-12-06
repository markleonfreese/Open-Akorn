const test = require('node:test');
const assert = require('node:assert/strict');
const { createTracker, DEFAULTS, validConfig } = require('../pwa/chamber-drift-alerts.js');

const config = { highC: 100, lowC: 20, dwellSeconds: 30, hysteresisC: 5 };
function update(tracker, currentC, sampleAt, opts = {}) {
  return tracker.update({ currentC, sampleAt, now: opts.now ?? sampleAt, config: opts.config ?? config, live: opts.live ?? true });
}

test('high and low conditions require dwell, then wait for hysteresis before rearming', () => {
  const tracker = createTracker();
  assert.deepEqual(update(tracker, 101, 1000), []);
  for (const at of [6000, 11000, 16000, 21000, 26000]) assert.deepEqual(update(tracker, 101, at), []);
  assert.deepEqual(update(tracker, 101, 31000), [{ direction: 'high', thresholdC: 100 }]);
  assert.deepEqual(update(tracker, 110, 32000), []);
  assert.deepEqual(update(tracker, 94, 33000), []);
  update(tracker, 101, 34000);
  for (const at of [39000, 44000, 49000, 54000, 59000]) assert.deepEqual(update(tracker, 101, at), []);
  assert.deepEqual(update(tracker, 101, 64000), [{ direction: 'high', thresholdC: 100 }]);
  assert.deepEqual(update(tracker, 19, 65000), []);
  for (const at of [70000, 75000, 80000, 85000, 90000]) assert.deepEqual(update(tracker, 19, at), []);
  assert.deepEqual(update(tracker, 19, 95000), [{ direction: 'low', thresholdC: 20 }]);
});

test('stale, disconnected, demo and broken sample continuity cannot complete dwell', () => {
  const tracker = createTracker();
  update(tracker, 101, 1000);
  assert.deepEqual(update(tracker, 101, 6000, { now: 11001 }), []);
  assert.deepEqual(update(tracker, 101, 11000), []);
  assert.deepEqual(update(tracker, 101, 16000, { live: false }), []);
  for (const at of [21000, 26000, 31000, 36000, 41000, 46000]) assert.deepEqual(update(tracker, 101, at), []);
  assert.deepEqual(update(tracker, 101, 51000), [{ direction: 'high', thresholdC: 100 }]);
});

test('duplicate sample timestamps and invalid configuration cannot trigger', () => {
  const tracker = createTracker();
  update(tracker, 101, 1000);
  assert.deepEqual(update(tracker, 101, 1000, { now: 31000 }), []);
  assert.deepEqual(update(tracker, 101, 6000, { config: { ...config, lowC: 99 } }), []);
  for (const at of [11000, 16000, 21000, 26000, 31000, 36000]) assert.deepEqual(update(tracker, 101, at), []);
  assert.deepEqual(update(tracker, 101, 41000), [{ direction: 'high', thresholdC: 100 }]);
  assert.equal(validConfig(DEFAULTS), true);
});
