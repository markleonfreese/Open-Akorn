(function attachTemperatureDisplay(root) {
  function format(valueC, valueF, nativeUnit, displayUnit) {
    const nativeValue = nativeUnit === 'fahrenheit' ? valueF : valueC;
    if (displayUnit === nativeUnit && typeof nativeValue === 'number' && Number.isFinite(nativeValue)) {
      return nativeValue.toFixed(1);
    }
    if (typeof valueC !== 'number' || !Number.isFinite(valueC)) return '—';
    const displayed = displayUnit === 'fahrenheit' ? valueC * 9 / 5 + 32 : valueC;
    return displayed.toFixed(1);
  }

  const api = Object.freeze({ format });
  root.OpenAkornTemperatureDisplay = api;
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
})(typeof window === 'undefined' ? globalThis : window);
