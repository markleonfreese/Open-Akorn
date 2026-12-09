import assert from 'node:assert/strict';
import test from 'node:test';
import display from '../pwa/temperature-display.js';

const { format } = display;

test('keeps native Fahrenheit integers exact in the live display', () => {
  assert.equal(format(93.3, 200, 'fahrenheit', 'fahrenheit'), '200.0');
  assert.equal(format(26.7, 80, 'fahrenheit', 'fahrenheit'), '80.0');
});

test('keeps native Celsius values exact when the dashboard uses Celsius', () => {
  assert.equal(format(93, 199, 'celsius', 'celsius'), '93.0');
});

test('converts from canonical Celsius when the selected unit differs from native', () => {
  assert.equal(format(93.3, 200, 'fahrenheit', 'celsius'), '93.3');
  assert.equal(format(100, 212, 'celsius', 'fahrenheit'), '212.0');
});

test('shows unavailable when no valid current or native temperature exists', () => {
  assert.equal(format(null, null, 'fahrenheit', 'fahrenheit'), '—');
  assert.equal(format(Number.NaN, 200, 'celsius', 'fahrenheit'), '—');
});

test('does not round-trip a missing native Fahrenheit value through rounded Celsius', () => {
  assert.equal(format(93.3, null, 'fahrenheit', 'fahrenheit'), '—');
});
