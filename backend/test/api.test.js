import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { createServer } from '../src/server.js';
import { JsonStore } from '../src/store.js';
import { loadEncryptionKey } from '../src/security.js';

const PANEL_TOKEN = 'panel-test-token';
let server;
let base;
let tmpDir;
let store;

async function request(method, pathname, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (options.panel === true) headers.Authorization = `Bearer ${PANEL_TOKEN}`;
  if (options.deviceToken) headers.Authorization = `Bearer ${options.deviceToken}`;
  const response = await fetch(`${base}${pathname}`, {
    method,
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body)
  });
  const text = await response.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  return { status: response.status, json, etag: response.headers.get('etag') };
}

function register(deviceId, code = '123456', name = 'Test phone') {
  return request('POST', '/api/devices', {
    panel: true,
    body: { deviceId, name, securityCode: code }
  });
}

before(async () => {
  tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'findmyphone-test-'));
  const dataFile = path.join(tmpDir, 'data', 'store.json');
  const key = loadEncryptionKey(path.dirname(dataFile), '');
  store = new JsonStore(dataFile);
  server = createServer({
    dataFile,
    store,
    panelDir: path.join(tmpDir, 'no-panel'),
    panelToken: PANEL_TOKEN,
    encryptionKey: key
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});

after(async () => {
  await new Promise((resolve) => server.close(resolve));
  fs.rmSync(tmpDir, { recursive: true, force: true });
});

test('health endpoint is public', async () => {
  const result = await request('GET', '/api/health');
  assert.equal(result.status, 200);
  assert.equal(result.json.ok, true);
});

test('panel endpoints require token when configured', async () => {
  const withoutToken = await request('GET', '/api/devices');
  assert.equal(withoutToken.status, 401);
  const withToken = await request('GET', '/api/devices', { panel: true });
  assert.equal(withToken.status, 200);
});

test('registration hides the hash but lets the panel copy the SMS code', async () => {
  const created = await register('dev-register', '654321');
  assert.equal(created.status, 201);
  assert.equal(created.json.device.securityCode, '654321');
  assert.ok(!JSON.stringify(created.json).includes('scrypt$'));
  assert.ok(!JSON.stringify(store.data.devices['dev-register']).includes('"654321"'));

  const duplicate = await register('dev-register', '654321');
  assert.equal(duplicate.status, 409);
  const badCode = await register('dev-bad-code', '12ab34');
  assert.equal(badCode.status, 400);
});

test('device cannot read another device command and wrong code is rejected', async () => {
  await register('dev-a', '111111');
  await register('dev-b', '222222');

  const issued = await request('POST', '/api/commands', {
    panel: true,
    body: { deviceId: 'dev-a', type: 'RING' }
  });
  assert.equal(issued.status, 201);

  const wrongCode = await request('GET', '/api/devices/dev-a/pending-command', { deviceToken: '000000' });
  assert.equal(wrongCode.status, 401);

  const otherDevice = await request('GET', '/api/devices/dev-b/pending-command', { deviceToken: '222222' });
  assert.equal(otherDevice.status, 200);
  assert.equal(otherDevice.json.command, null);

  const correct = await request('GET', '/api/devices/dev-a/pending-command', { deviceToken: '111111', headers: {} });
  assert.equal(correct.status, 200, JSON.stringify(correct.json));
  assert.equal(correct.json.command.commandId, issued.json.command.commandId);
});

test('ack is idempotent and stops repeat ringing', async () => {
  await register('dev-ack', '333333');
  const issued = await request('POST', '/api/commands', {
    panel: true,
    body: { deviceId: 'dev-ack', type: 'RING' }
  });
  const commandId = issued.json.command.commandId;
  const deviceToken = '333333';

  const firstAck = await request('POST', '/api/devices/dev-ack/ack', {
    deviceToken,
    body: { commandId }
  });
  assert.equal(firstAck.status, 200);
  assert.equal(firstAck.json.already, false);

  const secondAck = await request('POST', '/api/devices/dev-ack/ack', {
    deviceToken,
    body: { commandId }
  });
  assert.equal(secondAck.status, 200);
  assert.equal(secondAck.json.already, true);

  const afterAck = await request('GET', '/api/devices/dev-ack/pending-command', { deviceToken });
  assert.equal(afterAck.json.command, null);

  const history = await request('GET', '/api/commands?deviceId=dev-ack', { panel: true });
  assert.equal(history.json.commands[0].status, 'ACKNOWLEDGED');
  assert.ok(history.json.commands[0].ackAt);
});

test('heartbeat updates lastSeenAt and battery', async () => {
  await register('dev-heartbeat', '444444');
  const before = await request('GET', '/api/devices', { panel: true });
  const beforeDevice = before.json.devices.find((item) => item.deviceId === 'dev-heartbeat');
  assert.equal(beforeDevice.lastSeenAt, null);

  await request('GET', '/api/devices/dev-heartbeat/pending-command?battery=73', { deviceToken: '444444' });
  const after = await request('GET', '/api/devices', { panel: true });
  const afterDevice = after.json.devices.find((item) => item.deviceId === 'dev-heartbeat');
  assert.equal(afterDevice.batteryPercent, 73);
  assert.ok(afterDevice.lastSeenAt > 0);
});

test('expired commands are marked TIMED_OUT and never returned', async () => {
  await register('dev-expired', '555555');
  const issued = await request('POST', '/api/commands', {
    panel: true,
    body: { deviceId: 'dev-expired', type: 'RING' }
  });
  const command = store.data.commands.find((item) => item.commandId === issued.json.command.commandId);
  command.sentAt = Date.now() - 25 * 60 * 60 * 1000;
  store.save();

  const pending = await request('GET', '/api/devices/dev-expired/pending-command', { deviceToken: '555555' });
  assert.equal(pending.json.command, null);

  const history = await request('GET', '/api/commands?deviceId=dev-expired', { panel: true });
  assert.equal(history.json.commands[0].status, 'TIMED_OUT');
});

test('idempotency key prevents duplicate command creation', async () => {
  await register('dev-idem', '666666');
  const key = crypto.randomUUID();
  const first = await request('POST', '/api/commands', {
    panel: true,
    body: { deviceId: 'dev-idem', type: 'RING' },
    headers: { 'Idempotency-Key': key }
  });
  const second = await request('POST', '/api/commands', {
    panel: true,
    body: { deviceId: 'dev-idem', type: 'RING' },
    headers: { 'Idempotency-Key': key }
  });
  assert.equal(first.status, 201);
  assert.equal(second.status, 200);
  assert.equal(second.json.duplicate, true);
  assert.equal(second.json.command.commandId, first.json.command.commandId);
});

test('ETag lets the panel skip unchanged refreshes', async () => {
  const first = await request('GET', '/api/devices', { panel: true });
  assert.ok(first.etag);
  const second = await request('GET', '/api/devices', {
    panel: true,
    headers: { 'If-None-Match': first.etag }
  });
  assert.equal(second.status, 304);
});
