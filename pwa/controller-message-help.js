(function attachControllerMessageHelp(root) {
  const guidance = Object.freeze({
    ErH: 'Auto-Kamado manual: possible causes include a dirty main heat sensor or temperature above 750°F. The code alone does not identify the cause; check the panel and follow the manual’s overheat instructions if needed.',
    ErP: 'Auto-Kamado manual: check the main heat-sensor connection and pins, clean the sensor, and seek service if the code persists.',
    ErF: 'Auto-Kamado manual: check the fan connection and wiring for damage; seek service if the code persists.',
  });

  function guidanceFor(code) {
    return Object.prototype.hasOwnProperty.call(guidance, code) ? guidance[code] : null;
  }

  const api = Object.freeze({ guidanceFor });
  root.OpenAkornControllerMessageHelp = api;
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
})(typeof window === 'undefined' ? globalThis : window);
