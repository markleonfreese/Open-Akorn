const test = require('node:test');
const assert = require('node:assert/strict');
const { createProbeTargetAlertTracker } = require('../pwa/probe-target-alerts.js');

function reading(probe1, probe2 = null) {
  return {
    probe1: probe1 ? { current_c: probe1[0], target_c: probe1[1] } : null,
    probe2: probe2 ? { current_c: probe2[0], target_c: probe2[1] } : null,
  };
}

test('alerts once when a probe crosses its unchanged reported target', () => {
  const tracker = createProbeTargetAlertTracker();
  assert.deepEqual(tracker.update(reading([60, 65])), []);
  assert.deepEqual(tracker.update(reading([65, 65])), [{ probeNumber: 1, targetC: 65 }]);
  assert.deepEqual(tracker.update(reading([66, 65])), []);
});

test('does not alert on first sample already above target or target changes', () => {
  const tracker = createProbeTargetAlertTracker();
  assert.deepEqual(tracker.update(reading([70, 65])), []);
  tracker.update(reading([60, 65]));
  assert.deepEqual(tracker.update(reading([66, 70])), []);
});

test('missing probe or broken continuity requires a new below-target sample', () => {
  const tracker = createProbeTargetAlertTracker();
  tracker.update(reading([60, 65]));
  tracker.update(reading());
  assert.deepEqual(tracker.update(reading([66, 65])), []);
  tracker.breakContinuity();
  assert.deepEqual(tracker.update(reading([70, 65])), []);
});

test('allows one notification per probe again after a new connection reset', () => {
  const tracker = createProbeTargetAlertTracker();
  tracker.update(reading([60, 65], [50, 55]));
  assert.deepEqual(tracker.update(reading([65, 65], [55, 55])), [
    { probeNumber: 1, targetC: 65 }, { probeNumber: 2, targetC: 55 },
  ]);
  tracker.reset();
  tracker.update(reading([60, 65]));
  assert.deepEqual(tracker.update(reading([65, 65])), [{ probeNumber: 1, targetC: 65 }]);
});
