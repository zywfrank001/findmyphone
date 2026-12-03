import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { JsonStore } from './store.js';
import { createApi } from './api.js';
import { loadEncryptionKey } from './security.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const projectRoot = path.resolve(here, '..', '..');

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon'
};

export function createServer(options = {}) {
  const dataFile = options.dataFile || process.env.DATA_FILE || path.join(projectRoot, 'backend', 'data', 'store.json');
  const panelDir = path.resolve(options.panelDir || path.join(projectRoot, 'panel', 'public'));
  const panelToken = options.panelToken ?? (process.env.PANEL_TOKEN || '');
  const encryptionKey = options.encryptionKey || loadEncryptionKey(path.dirname(dataFile), process.env.DATA_ENCRYPTION_KEY || '');
  const store = options.store || new JsonStore(dataFile);
  const handleApi = createApi(store, { panelToken, encryptionKey });

  return http.createServer((req, res) => {
    const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    if (url.pathname.startsWith('/api/')) {
      handleApi(req, res);
      return;
    }
    serveStatic(req, res, url.pathname, panelDir);
  });
}

function serveStatic(req, res, pathname, panelDir) {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.writeHead(405, { Allow: 'GET, HEAD' });
    res.end();
    return;
  }
  let relative;
  try {
    relative = decodeURIComponent(pathname);
  } catch {
    res.writeHead(400);
    res.end();
    return;
  }
  if (relative === '/') relative = '/index.html';
  const filePath = path.resolve(panelDir, `.${relative}`);
  if (!filePath.startsWith(panelDir + path.sep)) {
    res.writeHead(404);
    res.end('Not found');
    return;
  }
  fs.readFile(filePath, (error, data) => {
    if (error) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not found');
      return;
    }
    const type = MIME_TYPES[path.extname(filePath).toLowerCase()] || 'application/octet-stream';
    res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-store' });
    res.end(req.method === 'HEAD' ? '' : data);
  });
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const port = Number(process.env.PORT || 8787);
  createServer().listen(port, () => {
    // No secrets or request bodies are ever logged.
    console.log(`findmyphone backend listening on http://localhost:${port}`);
  });
}
