const test = require('node:test');
const assert = require('node:assert/strict');
const { createProfileStore, validProfile } = require('../pwa/grill-profiles.js');

function memoryStorage(initial = {}) {
  const values = new Map(Object.entries(initial));
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
  };
}

test('profile validation accepts only explicit private IPv4 and named Akorn BLE endpoints', () => {
  assert.equal(validProfile({ id: 'one', label: 'Kamado', transport: 'tcp', endpoint: '192.168.1.22' }), true);
  assert.equal(validProfile({ id: 'two', label: 'Patio', transport: 'ble', endpoint: 'Akorn-ABC_1' }), true);
  for (const endpoint of ['127.0.0.1', '169.254.1.2', '8.8.8.8', 'grill.local', '192.168.1.999']) {
    assert.equal(validProfile({ id: 'bad', label: 'Bad', transport: 'tcp', endpoint }), false, endpoint);
  }
  assert.equal(validProfile({ id: 'bad', label: 'Bad', transport: 'ble', endpoint: 'not-a-grill' }), false);
});

test('profile store preserves a cleaned local list and rejects duplicate endpoints', () => {
  const storage = memoryStorage();
  const store = createProfileStore(storage);
  store.add({ id: 'one', label: '  Patio  ', transport: 'tcp', endpoint: '192.168.1.22 ' });
  assert.deepEqual(store.list(), [{ id: 'one', label: 'Patio', transport: 'tcp', endpoint: '192.168.1.22' }]);
  assert.throws(() => store.add({ id: 'two', label: 'Other', transport: 'tcp', endpoint: '192.168.1.22' }), /already saved/);
  assert.deepEqual(createProfileStore(storage).list(), store.list());
});

test('profile store caps the list and removes only the selected local bookmark', () => {
  const store = createProfileStore(memoryStorage());
  for (let index = 0; index < 12; index += 1) {
    store.add({ id: `grill-${index}`, label: `Grill ${index}`, transport: 'tcp', endpoint: `192.168.1.${index + 1}` });
  }
  assert.throws(() => store.add({ id: 'too-many', label: 'Extra', transport: 'ble', endpoint: 'Akorn-Extra' }), /at most 12/);
  assert.equal(store.remove('grill-0'), true);
  assert.equal(store.remove('grill-0'), false);
  assert.equal(store.list().length, 11);
});
