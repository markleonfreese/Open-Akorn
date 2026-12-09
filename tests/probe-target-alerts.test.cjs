const test = require('node:test');
const assert = require('node:assert/strict');
const { createProbeTargetAlertTracker, createPitTargetAlertTracker } = require('../pwa/probe-target-alerts.js');

function reading(probe1, probe2 = null) {
  const toFahrenheit = (valueC) => valueC == null ? null : Math.round(valueC * 9 / 5 + 32);
  return {
    native_unit: 'celsius',
    probe1: probe1 ? { current_c: probe1[0], target_c: probe1[1], current_f: toFahrenheit(probe1[0]), target_f: toFahrenheit(probe1[1]) } : null,
    probe2: probe2 ? { current_c: probe2[0], target_c: probe2[1], current_f: toFahrenheit(probe2[0]), target_f: toFahrenheit(probe2[1]) } : null,
  };
}

test('alerts once when a probe crosses its unchanged reported target', () => {
  const tracker = createProbeTargetAlertTracker();
  assert.deepEqual(tracker.update(reading([60, 65])), []);
  assert.deepEqual(tracker.update(reading([65, 65])), [{ probeNumber: 1, targetC: 65, targetF: 149, nativeUnit: 'celsius' }]);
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
    { probeNumber: 1, targetC: 65, targetF: 149, nativeUnit: 'celsius' },
    { probeNumber: 2, targetC: 55, targetF: 131, nativeUnit: 'celsius' },
  ]);
  tracker.reset();
  tracker.update(reading([60, 65]));
  assert.deepEqual(tracker.update(reading([65, 65])), [{ probeNumber: 1, targetC: 65, targetF: 149, nativeUnit: 'celsius' }]);
});

test('probe alert compares controller-native Fahrenheit when converted Celsius is rounded', () => {
  const tracker = createProbeTargetAlertTracker();
  const fahrenheitReading = (currentF) => ({
    native_unit: 'fahrenheit',
    probe1: { current_c: 93.3, target_c: 93.3, current_f: currentF, target_f: 200 },
    probe2: null,
  });
  assert.deepEqual(tracker.update(fahrenheitReading(199)), []);
  assert.deepEqual(tracker.update(fahrenheitReading(200)), [
    { probeNumber: 1, targetC: 93.3, targetF: 200, nativeUnit: 'fahrenheit' },
  ]);
});

function pitReading(currentF, targetF, nativeUnit = 'fahrenheit') {
  return {
    pit: {
      current_f: currentF,
      target_f: targetF,
      target_c: targetF == null ? null : Math.round(((targetF - 32) * 5 / 9) * 10) / 10,
    },
    native_unit: nativeUnit,
  };
}

test('pit alert fires once on a fresh crossing of an unchanged controller target', () => {
  const tracker = createPitTargetAlertTracker();
  assert.deepEqual(tracker.update(pitReading(199, 200)), []);
  assert.deepEqual(tracker.update(pitReading(200, 200)), [{ targetC: 93.3, targetF: 200, nativeUnit: 'fahrenheit' }]);
  assert.deepEqual(tracker.update(pitReading(201, 200)), []);
});

test('pit alert ignores first above-target samples, target changes and broken continuity', () => {
  const tracker = createPitTargetAlertTracker();
  assert.deepEqual(tracker.update(pitReading(205, 200)), []);
  tracker.update(pitReading(199, 200));
  assert.deepEqual(tracker.update(pitReading(203, 202)), []);
  tracker.breakContinuity();
  assert.deepEqual(tracker.update(pitReading(205, 202)), []);
  tracker.update(pitReading(201, 202));
  assert.deepEqual(tracker.update(pitReading(202, 202)), [{ targetC: 94.4, targetF: 202, nativeUnit: 'fahrenheit' }]);
});

test('pit alert requires both a current and reported target and rearms on a new session', () => {
  const tracker = createPitTargetAlertTracker();
  assert.deepEqual(tracker.update(pitReading(199, null)), []);
  tracker.update(pitReading(199, 200));
  assert.equal(tracker.update({ pit: { current_f: null, target_f: 200 } }).length, 0);
  tracker.update(pitReading(199, 200));
  assert.equal(tracker.update(pitReading(200, 200)).length, 1);
  tracker.reset();
  tracker.update(pitReading(199, 200));
  assert.equal(tracker.update(pitReading(200, 200)).length, 1);
});

test('pit alert compares the controller native unit to avoid rounded Fahrenheit crossings', () => {
  const tracker = createPitTargetAlertTracker();
  const celsiusReading = (currentC) => ({
    native_unit: 'celsius',
    pit: { current_c: currentC, current_f: 199, target_c: 93, target_f: 199 },
  });
  assert.deepEqual(tracker.update(celsiusReading(92)), []);
  assert.deepEqual(tracker.update(celsiusReading(93)), [{ targetC: 93, targetF: 199, nativeUnit: 'celsius' }]);
});
