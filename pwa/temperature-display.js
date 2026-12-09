(function attachTemperatureDisplay(root) {
  function format(valueC, valueF, nativeUnit, displayUnit) {
    const nativeValue = nativeUnit === 'fahrenheit' ? valueF : valueC;
    if (displayUnit === nativeUnit) {
      return typeof nativeValue === 'number' && Number.isFinite(nativeValue)
        ? nativeValue.toFixed(1)
        : '—';
    }
    if (typeof valueC !== 'number' || !Number.isFinite(valueC)) return '—';
    const displayed = displayUnit === 'fahrenheit' ? valueC * 9 / 5 + 32 : valueC;
    return displayed.toFixed(1);
  }

  function graphRange(values) {
    const valid = Array.from(values || []).filter((value) =>
      typeof value === 'number' && Number.isFinite(value) && value >= 0 && value <= 400);
    if (!valid.length) return { minimumC: 0, maximumC: 100 };

    const low = Math.min(...valid);
    const high = Math.max(...valid);
    let minimumC = Math.max(0, Math.floor(low / 10) * 10 - 10);
    let maximumC = Math.min(400, Math.ceil(high / 10) * 10 + 10);
    if (maximumC - minimumC < 40) {
      const center = (minimumC + maximumC) / 2;
      minimumC = Math.max(0, Math.floor((center - 20) / 10) * 10);
      maximumC = Math.min(400, minimumC + 40);
      if (maximumC - minimumC < 40) minimumC = Math.max(0, maximumC - 40);
    }
    return { minimumC, maximumC };
  }

  const api = Object.freeze({ format, graphRange });
  root.OpenAkornTemperatureDisplay = api;
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
})(typeof window === 'undefined' ? globalThis : window);
