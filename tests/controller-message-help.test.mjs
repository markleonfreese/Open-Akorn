import assert from 'node:assert/strict';
import test from 'node:test';
import help from '../pwa/controller-message-help.js';

test('reports official Auto-Kamado manual context for APK-derived codes', () => {
  assert.match(help.guidanceFor('ErH'), /dirty main heat sensor.*above 750°F/);
  assert.match(help.guidanceFor('ErP'), /heat-sensor connection and pins/);
  assert.match(help.guidanceFor('ErF'), /fan connection and wiring/);
});

test('does not guess guidance for missing or unknown controller messages', () => {
  assert.equal(help.guidanceFor(null), null);
  assert.equal(help.guidanceFor('ErU'), null);
  assert.equal(help.guidanceFor('unexpected'), null);
});
