(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.OpenAkornChamberDriftAlerts = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const DEFAULTS = Object.freeze({ highC: 300, lowC: 60, dwellSeconds: 120, hysteresisC: 5 });
  const LIVE_ALERTS_PROTOCOL_VALIDATED = false;

  function validConfig(config) {
    return Number.isFinite(config?.highC) && config.highC >= 0 && config.highC <= 400 &&
      Number.isFinite(config?.lowC) && config.lowC >= -17.8 && config.lowC < config.highC &&
      config.highC - config.lowC >= 1 && Number.isInteger(config.dwellSeconds) &&
      config.dwellSeconds >= 30 && config.dwellSeconds <= 3600 &&
      Number.isFinite(config.hysteresisC) && config.hysteresisC >= 0 && config.hysteresisC <= 50 &&
      config.highC - config.hysteresisC > config.lowC && config.lowC + config.hysteresisC < config.highC;
  }

  function createTracker() {
    let lastSampleAt = null;
    let highStartedAt = null;
    let lowStartedAt = null;
    let highLatched = false;
    let lowLatched = false;

    function breakContinuity() { lastSampleAt = null; highStartedAt = null; lowStartedAt = null; }

    return {
      update({ currentC, sampleAt, now, config, live }) {
        if (!live || !validConfig(config) || !Number.isFinite(currentC) || currentC < -17.8 || currentC > 400 ||
            !Number.isFinite(sampleAt) || !Number.isFinite(now) || sampleAt > now || now - sampleAt > 5_000) {
          breakContinuity();
          return [];
        }
        if (sampleAt === lastSampleAt) return [];
        const gap = lastSampleAt !== null && sampleAt - lastSampleAt > 5_000;
        lastSampleAt = sampleAt;
        if (gap) { highStartedAt = null; lowStartedAt = null; }
        if (highLatched && currentC <= config.highC - config.hysteresisC) highLatched = false;
        if (lowLatched && currentC >= config.lowC + config.hysteresisC) lowLatched = false;
        highStartedAt = currentC >= config.highC && !highLatched ? (highStartedAt ?? sampleAt) : null;
        lowStartedAt = currentC <= config.lowC && !lowLatched ? (lowStartedAt ?? sampleAt) : null;
        const events = [];
        if (highStartedAt !== null && sampleAt - highStartedAt >= config.dwellSeconds * 1000) {
          events.push({ direction: 'high', thresholdC: config.highC });
          highLatched = true;
          highStartedAt = null;
        }
        if (lowStartedAt !== null && sampleAt - lowStartedAt >= config.dwellSeconds * 1000) {
          events.push({ direction: 'low', thresholdC: config.lowC });
          lowLatched = true;
          lowStartedAt = null;
        }
        return events;
      },
      breakContinuity,
      reset() { breakContinuity(); highLatched = false; lowLatched = false; },
    };
  }

  return { DEFAULTS, LIVE_ALERTS_PROTOCOL_VALIDATED, validConfig, createTracker };
});
