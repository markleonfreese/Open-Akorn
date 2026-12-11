const test = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const path = require('node:path');
const { createSimulation } = require('../pwa/open-lid-mode.js');

const fixture = readFileSync(path.join(__dirname, '../simulation-fixtures/open-lid-mode.csv'), 'utf8');
const header = fixture.trimEnd().split(/\r?\n/, 1)[0].split(',');
const scenarios = new Map();
for (const line of fixture.trimEnd().split(/\r?\n/).slice(1)) {
  const values = line.split(',');
  assert.equal(values.length, header.length, `fixture row has ${values.length} columns: ${line}`);
  const row = Object.fromEntries(header.map((key, index) => [key, values[index]]));
  if (!scenarios.has(row.scenario)) scenarios.set(row.scenario, []);
  scenarios.get(row.scenario).push(row);
}

for (const [name, rows] of scenarios) {
  test(`shared Open Lid simulator fixture: ${name}`, () => {
    const simulation = createSimulation();
    for (const row of rows) {
      let state;
      switch (row.action) {
        case 'begin':
          state = simulation.begin({
            previousFanMode: row.fan_mode || null,
            previousFanPercent: null,
            profileKey: row.profile,
            unit: row.unit,
            targetC: row.target_c === '' ? null : Number(row.target_c),
            alarmActive: row.alarm === 'true',
          });
          break;
        case 'observe':
          state = simulation.observe({
            elapsedMillis: Number(row.elapsed_ms),
            pitC: Number(row.pit_c),
            profileKey: row.profile || 'demo',
            unit: row.unit || 'celsius',
            targetC: row.target_c === '' ? 110 : Number(row.target_c),
            fresh: row.fresh !== 'false',
            connected: row.connected !== 'false',
            alarmActive: row.alarm === 'true',
          });
          break;
        case 'pause': state = simulation.requestSimulatedPause(); break;
        case 'ack': state = simulation.reportSimulatedPause(row.acknowledged === 'true'); break;
        case 'override': state = simulation.operatorOverride(); break;
        case 'disconnect': state = simulation.loseConnection(); break;
        default: assert.fail(`unknown action ${row.action}`);
      }
      assert.equal(state, row.expected, `${name} ${row.action} at ${row.elapsed_ms || 'start'}`);
    }
  });
}
