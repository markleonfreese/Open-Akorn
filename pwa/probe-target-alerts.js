(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.OpenAkornProbeTargetAlerts = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  function createProbeTargetAlertTracker() {
    const previous = new Map();
    const alerted = new Set();
    return {
      update(reading) {
        const events = [];
        for (const [number, key] of [[1, 'probe1'], [2, 'probe2']]) {
          const probe = reading?.[key];
          const nativeUnit = reading?.native_unit;
          const current = nativeUnit === 'celsius' ? probe?.current_c : nativeUnit === 'fahrenheit' ? probe?.current_f : null;
          const target = nativeUnit === 'celsius' ? probe?.target_c : nativeUnit === 'fahrenheit' ? probe?.target_f : null;
          if (!Number.isFinite(current) || !Number.isFinite(target) || !Number.isFinite(probe?.target_c) || !Number.isFinite(probe?.target_f)) {
            previous.delete(number);
            continue;
          }
          const before = previous.get(number);
          if (!alerted.has(number) && before && before.nativeUnit === nativeUnit && before.target === target && before.current < target && current >= target) {
            events.push({ probeNumber: number, targetC: probe.target_c, targetF: probe.target_f, nativeUnit });
            alerted.add(number);
          }
          previous.set(number, { current, target, nativeUnit });
        }
        return events;
      },
      breakContinuity() { previous.clear(); },
      reset() { previous.clear(); alerted.clear(); },
    };
  }

  function createPitTargetAlertTracker() {
    let previous = null;
    let alerted = false;
    return {
      update(reading) {
        const pit = reading?.pit;
        const nativeUnit = reading?.native_unit;
        const current = nativeUnit === 'celsius' ? pit?.current_c : nativeUnit === 'fahrenheit' ? pit?.current_f : null;
        const target = nativeUnit === 'celsius' ? pit?.target_c : nativeUnit === 'fahrenheit' ? pit?.target_f : null;
        if (!Number.isFinite(current) || !Number.isFinite(target) || !Number.isFinite(pit?.target_c) || !Number.isFinite(pit?.target_f)) {
          previous = null;
          return [];
        }
        const before = previous;
        previous = { current, target, nativeUnit };
        if (!alerted && before && before.nativeUnit === nativeUnit && before.target === target && before.current < target && current >= target) {
          alerted = true;
          return [{ targetC: pit.target_c, targetF: pit.target_f, nativeUnit }];
        }
        return [];
      },
      breakContinuity() { previous = null; },
      reset() { previous = null; alerted = false; },
    };
  }
  return { createProbeTargetAlertTracker, createPitTargetAlertTracker };
});
