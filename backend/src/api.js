import crypto from 'node:crypto';
import { hashSecret, verifySecret, constantTimeEqual, encryptSecret, decryptSecret } from './security.js';

const DEVICE_ID_RE = /^[A-Za-z0-9_-]{1,128}$/;
const CODE_RE = /^\d{6}$/;
const COMMAND_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_BODY_BYTES = 16 * 1024;

class HttpError extends Error {
  constructor(status, code, message) {
    super(message || code);
    this.status = status;
    this.code = code;
  }
}

async function readJson(req) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) throw new HttpError(413, 'payload_too_large');
    chunks.push(chunk);
  }
  if (size === 0) return {};
  try {
    const parsed = JSON.parse(Buffer.concat(chunks).toString('utf8'));
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('not an object');
    return parsed;
  } catch {
    throw new HttpError(400, 'invalid_json');
  }
}

function bearer(req) {
  const header = req.headers.authorization || '';
  return header.startsWith('Bearer ') ? header.slice(7).trim() : '';
}

/**
 * @param {import('./store.js').JsonStore} store
 * @param {{panelToken?: string, encryptionKey: Buffer}} options
 */
export function createApi(store, options = {}) {
  const panelToken = options.panelToken || '';
  const key = options.encryptionKey;
  if (!Buffer.isBuffer(key) || key.length !== 32) {
    throw new Error('createApi requires a 32-byte encryptionKey');
  }

  function send(res, status, payload, req) {
    const body = JSON.stringify(payload);
    const etag = `"${crypto.createHash('sha256').update(body).digest('hex').slice(0, 16)}"`;
    if (req && req.headers['if-none-match'] === etag) {
      res.writeHead(304, { ETag: etag, 'Cache-Control': 'no-store' });
      res.end();
      return;
    }
    res.writeHead(status, {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
      ETag: etag
    });
    res.end(body);
  }

  function requirePanel(req) {
    if (panelToken && !constantTimeEqual(bearer(req), panelToken)) {
      throw new HttpError(401, 'unauthorized', 'panel token missing or invalid');
    }
  }

  function requireDevice(req, deviceId) {
    const device = store.data.devices[deviceId];
    if (!device) throw new HttpError(404, 'device_not_found');
    if (!verifySecret(bearer(req), device.codeHash)) {
      throw new HttpError(401, 'unauthorized', 'device security code missing or invalid');
    }
    return device;
  }

  function publicDevice(device) {
    return {
      deviceId: device.deviceId,
      name: device.name,
      registeredAt: device.registeredAt,
      lastSeenAt: device.lastSeenAt ?? null,
      batteryPercent: device.batteryPercent ?? null,
      securityCode: decryptSecret(device.codeEncrypted, key),
      codeStored: Boolean(device.codeEncrypted)
    };
  }

  function publicCommand(command) {
    return {
      commandId: command.commandId,
      deviceId: command.deviceId,
      type: command.type,
      sentAt: command.sentAt,
      ackAt: command.ackAt ?? null,
      status: command.status,
      source: command.source
    };
  }

  function sweepExpired(now) {
    let changed = false;
    for (const command of store.data.commands) {
      if (command.status === 'SENT' && now - command.sentAt > COMMAND_TTL_MS) {
        command.status = 'TIMED_OUT';
        command.timedOutAt = now;
        changed = true;
      }
    }
    return changed;
  }

  return async function handleApi(req, res) {
    try {
      const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
      const pathname = url.pathname;
      if (!pathname.startsWith('/api/')) throw new HttpError(404, 'not_found');

      if (req.method === 'GET' && pathname === '/api/health') {
        return send(res, 200, { ok: true, now: Date.now() }, req);
      }

      if (req.method === 'GET' && pathname === '/api/devices') {
        requirePanel(req);
        const devices = Object.values(store.data.devices)
          .sort((a, b) => a.registeredAt - b.registeredAt)
          .map(publicDevice);
        return send(res, 200, { devices }, req);
      }

      if (req.method === 'POST' && pathname === '/api/devices') {
        requirePanel(req);
        const body = await readJson(req);
        const deviceId = String(body.deviceId || '').trim();
        const name = String(body.name || '').trim();
        const code = String(body.securityCode || '').trim();
        if (!DEVICE_ID_RE.test(deviceId)) throw new HttpError(400, 'invalid_device_id');
        if (!name || name.length > 80) throw new HttpError(400, 'invalid_name');
        if (!CODE_RE.test(code)) throw new HttpError(400, 'invalid_security_code');
        if (store.data.devices[deviceId]) throw new HttpError(409, 'device_exists');

        const device = {
          deviceId,
          name,
          codeHash: hashSecret(code),
          codeEncrypted: encryptSecret(code, key),
          registeredAt: Date.now(),
          lastSeenAt: null,
          batteryPercent: null
        };
        store.data.devices[deviceId] = device;
        store.save();
        return send(res, 201, { device: publicDevice(device) }, req);
      }

      const pendingMatch = pathname.match(/^\/api\/devices\/([^/]+)\/pending-command$/);
      if (req.method === 'GET' && pendingMatch) {
        const deviceId = decodeURIComponent(pendingMatch[1]);
        const device = requireDevice(req, deviceId);
        const now = Date.now();
        const battery = Number(url.searchParams.get('battery'));
        if (Number.isFinite(battery) && battery >= 0 && battery <= 100) {
          device.batteryPercent = Math.round(battery);
        }
        device.lastSeenAt = now;
        sweepExpired(now);
        const command = store.data.commands.find(
          (item) => item.deviceId === deviceId && item.status === 'SENT' && item.sentAt >= now - COMMAND_TTL_MS
        );
        // Heartbeat always updates lastSeenAt, so persist on every valid poll.
        store.save();
        return send(res, 200, { command: command ? publicCommand(command) : null }, req);
      }

      const ackMatch = pathname.match(/^\/api\/devices\/([^/]+)\/ack$/);
      if (req.method === 'POST' && ackMatch) {
        const deviceId = decodeURIComponent(ackMatch[1]);
        requireDevice(req, deviceId);
        const body = await readJson(req);
        const commandId = String(body.commandId || '');
        const command = store.data.commands.find(
          (item) => item.commandId === commandId && item.deviceId === deviceId
        );
        if (!command) throw new HttpError(404, 'command_not_found');
        const already = command.status === 'ACKNOWLEDGED';
        if (!already) {
          command.status = 'ACKNOWLEDGED';
          command.ackAt = Date.now();
          store.save();
        }
        return send(res, 200, { ok: true, already }, req);
      }

      if (req.method === 'POST' && pathname === '/api/commands') {
        requirePanel(req);
        const body = await readJson(req);
        const deviceId = String(body.deviceId || '').trim();
        if (body.type !== 'RING') throw new HttpError(400, 'unsupported_command_type');
        if (!store.data.devices[deviceId]) throw new HttpError(404, 'device_not_found');

        const idempotencyKey = String(req.headers['idempotency-key'] || '').slice(0, 200);
        if (idempotencyKey) {
          const existing = store.data.commands.find((item) => item.idempotencyKey === idempotencyKey);
          if (existing) return send(res, 200, { command: publicCommand(existing), duplicate: true }, req);
        }

        const command = {
          commandId: crypto.randomUUID(),
          deviceId,
          type: 'RING',
          sentAt: Date.now(),
          status: 'SENT',
          ackAt: null,
          source: 'PANEL',
          idempotencyKey: idempotencyKey || null
        };
        store.data.commands.push(command);
        store.save();
        return send(res, 201, { command: publicCommand(command) }, req);
      }

      if (req.method === 'GET' && pathname === '/api/commands') {
        requirePanel(req);
        if (sweepExpired(Date.now())) store.save();
        const deviceId = url.searchParams.get('deviceId');
        const requestedLimit = Number(url.searchParams.get('limit') || 100);
        const limit = Number.isFinite(requestedLimit) ? Math.min(Math.max(requestedLimit, 1), 500) : 100;
        const commands = store.data.commands
          .filter((item) => !deviceId || item.deviceId === deviceId)
          .sort((a, b) => b.sentAt - a.sentAt)
          .slice(0, limit)
          .map(publicCommand);
        return send(res, 200, { commands }, req);
      }

      throw new HttpError(404, 'not_found');
    } catch (error) {
      const known = error instanceof HttpError;
      const status = known ? error.status : 500;
      const code = known ? error.code : 'internal_error';
      send(res, status, { error: code, message: status === 500 ? 'internal error' : error.message }, null);
    }
  };
}

export { HttpError };
