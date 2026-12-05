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
          const current = probe?.current_c;
          const target = probe?.target_c;
          if (!Number.isFinite(current) || !Number.isFinite(target)) {
            previous.delete(number);
            continue;
          }
          const before = previous.get(number);
          if (!alerted.has(number) && before && before.target === target && before.current < target && current >= target) {
            events.push({ probeNumber: number, targetC: target });
            alerted.add(number);
          }
          previous.set(number, { current, target });
        }
        return events;
      },
      breakContinuity() { previous.clear(); },
      reset() { previous.clear(); alerted.clear(); },
    };
  }
  return { createProbeTargetAlertTracker };
});
