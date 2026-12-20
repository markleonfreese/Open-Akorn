(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.OpenAkornOpenLidMode = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const FALLING_INTERVALS = 3;
  const SIMULATED_DROP_THRESHOLD_C = 3.0;
  const RISING_SAMPLES = 3;
  const MAX_SAMPLE_GAP_MILLIS = 5000;
  const CONTEXT_EPSILON = 0.01;

  function createSimulation() {
    let state = 'IDLE';
    let previousFanMode = null;
    let previousFanPercent = null;
    let profileKey = null;
    let unit = null;
    let targetC = null;
    let lastElapsedMillis = null;
    let lastPitC = null;
    let fallingSamples = [];
    let risingSamples = 0;

    function reset() {
      state = 'IDLE';
      previousFanMode = null;
      previousFanPercent = null;
      profileKey = null;
      unit = null;
      targetC = null;
      lastElapsedMillis = null;
      lastPitC = null;
      fallingSamples = [];
      risingSamples = 0;
    }

    return {
      get state() { return state; },
      get previousFanMode() { return previousFanMode; },
      get previousFanPercent() { return previousFanPercent; },

      begin({ previousFanMode: fanMode, previousFanPercent: fanPercent, profileKey: profile,
        unit: sampleUnit, targetC: target, alarmActive } = {}) {
        reset();
        if (alarmActive === true) {
          state = 'ALARM_ACTIVE';
          return state;
        }
        if (fanMode !== 'auto' || typeof profile !== 'string' || !profile.trim() ||
            !['celsius', 'fahrenheit'].includes(sampleUnit) || !Number.isFinite(target)) {
          state = 'NOT_ELIGIBLE';
          return state;
        }
        previousFanMode = fanMode;
        previousFanPercent = Number.isInteger(fanPercent) ? fanPercent : null;
        profileKey = profile;
        unit = sampleUnit;
        targetC = target;
        state = 'WATCHING';
        return state;
      },

      observe(sample = {}) {
        if (!['WATCHING', 'POSSIBLE_OPEN', 'PAUSE_REQUESTED', 'PAUSE_CONFIRMED', 'PAUSE_UNKNOWN'].includes(state)) return state;
        const { elapsedMillis, pitC, profileKey: sampleProfile, unit: sampleUnit,
          targetC: sampleTarget, fresh = true, connected = true, alarmActive = false } = sample;
        const previousAt = lastElapsedMillis;
        if (alarmActive === true) {
          state = 'ALARM_ACTIVE';
          return state;
        }
        if (connected !== true || fresh !== true || !Number.isFinite(pitC)) {
          state = 'UNKNOWN';
          return state;
        }
        if (!Number.isSafeInteger(elapsedMillis) || elapsedMillis < 0) {
          state = 'UNKNOWN';
          return state;
        }
        if (sampleProfile !== profileKey || sampleUnit !== unit || !Number.isFinite(sampleTarget) ||
            Math.abs(sampleTarget - targetC) > CONTEXT_EPSILON) {
          state = 'UNKNOWN';
          return state;
        }
        if (previousAt !== null) {
          if (elapsedMillis < previousAt) {
            state = 'UNKNOWN';
            return state;
          }
          if (elapsedMillis === previousAt) return state;
          if (elapsedMillis - previousAt > MAX_SAMPLE_GAP_MILLIS) {
            state = 'UNKNOWN';
            return state;
          }
        }

        lastElapsedMillis = elapsedMillis;
        const previousPit = lastPitC;
        lastPitC = pitC;
        if (state === 'WATCHING') {
          if (previousPit === null || pitC >= previousPit) {
            fallingSamples = [];
          } else {
            if (fallingSamples.length === 0) fallingSamples.push(previousPit);
            fallingSamples.push(pitC);
            while (fallingSamples.length > FALLING_INTERVALS + 1) fallingSamples.shift();
            const drop = fallingSamples[0] - fallingSamples[fallingSamples.length - 1];
            if (fallingSamples.length === FALLING_INTERVALS + 1 && drop >= SIMULATED_DROP_THRESHOLD_C) {
              state = 'POSSIBLE_OPEN';
            }
          }
        } else if (state === 'PAUSE_CONFIRMED' && previousPit !== null) {
          risingSamples = pitC > previousPit ? risingSamples + 1 : 0;
          if (risingSamples >= RISING_SAMPLES) state = 'RESTORED';
        }
        return state;
      },

      requestSimulatedPause() {
        if (state === 'POSSIBLE_OPEN') state = 'PAUSE_REQUESTED';
        return state;
      },

      reportSimulatedPause(acknowledged) {
        if (state === 'PAUSE_REQUESTED') state = acknowledged === true ? 'PAUSE_CONFIRMED' : 'PAUSE_UNKNOWN';
        return state;
      },

      operatorOverride() {
        if (['WATCHING', 'POSSIBLE_OPEN', 'PAUSE_REQUESTED', 'PAUSE_CONFIRMED', 'PAUSE_UNKNOWN'].includes(state)) {
          state = 'OVERRIDDEN';
        }
        return state;
      },

      loseConnection() {
        if (['WATCHING', 'POSSIBLE_OPEN', 'PAUSE_REQUESTED', 'PAUSE_CONFIRMED', 'PAUSE_UNKNOWN'].includes(state)) {
          state = 'LINK_LOST';
        }
        return state;
      },

      reset,
    };
  }

  return { createSimulation };
});
