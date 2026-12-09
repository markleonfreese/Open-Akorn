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

test('scales the graph to typical pit and meat-probe readings', () => {
  assert.deepEqual(display.graphRange([107.2, 121.1, 21.1, 71.1]), {
    minimumC: 10,
    maximumC: 140,
  });
});

test('keeps a readable graph span and clamps its scale at zero and 400 Celsius', () => {
  assert.deepEqual(display.graphRange([0]), { minimumC: 0, maximumC: 40 });
  assert.deepEqual(display.graphRange([400]), { minimumC: 360, maximumC: 400 });
});

test('ignores invalid graph values and uses a useful range before readings arrive', () => {
  assert.deepEqual(display.graphRange([]), { minimumC: 0, maximumC: 100 });
  assert.deepEqual(display.graphRange([Number.NaN, -1, 401]), { minimumC: 0, maximumC: 100 });
});
