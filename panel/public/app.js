const API_BASE = '/api';
const REFRESH_MS = 5000;
const ONLINE_THRESHOLD_MS = 15 * 60 * 1000;

const state = {
  devices: [],
  commands: [],
  devicesEtag: null,
  commandsEtag: null,
  inFlight: false
};

const byId = (id) => document.getElementById(id);

function escapeHtml(value) {
  return String(value ?? '').replace(/[&<>"']/g, (char) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  })[char]);
}

function authHeaders(extra = {}) {
  const headers = { ...extra };
  const token = localStorage.getItem('fmp-panel-token') || '';
  if (token) headers.Authorization = `Bearer ${token}`;
  return headers;
}

function formatTime(timestamp) {
  if (!timestamp) return '—';
  return new Date(timestamp).toLocaleString('zh-CN', {
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit'
  });
}

function deviceStatus(device) {
  if (!device.lastSeenAt) return { label: '短信就绪', kind: 'unknown' };
  const age = Date.now() - device.lastSeenAt;
  if (age <= ONLINE_THRESHOLD_MS) {
    return { label: `轮询在线 · ${Math.floor(age / 60000)} 分钟前`, kind: 'online' };
  }
  return { label: '轮询离线', kind: 'offline' };
}

function setConnection(kind) {
  const node = byId('connection');
  node.className = `connection connection--${kind}`;
  node.textContent = kind === 'online' ? '已连接' : kind === 'offline' ? '连接失败' : '连接中…';
}

let toastTimer = null;
function toast(message) {
  const node = byId('toast');
  node.textContent = message;
  node.classList.add('toast--visible');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => node.classList.remove('toast--visible'), 2200);
}

async function copyText(text, label) {
  if (!text) {
    toast('内容为空，无法复制');
    return;
  }
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const input = document.createElement('textarea');
    input.value = text;
    input.style.position = 'fixed';
    input.style.opacity = '0';
    document.body.appendChild(input);
    input.select();
    document.execCommand('copy');
    input.remove();
  }
  toast(`已复制${label}`);
}

function renderDevices() {
  const container = byId('devices');
  byId('deviceCount').textContent = `${state.devices.length} 台`;
  if (state.devices.length === 0) {
    container.innerHTML = '<div class="empty">还没有设备，先在手机 App 中查看设备 ID 与安全码，再到下方注册。</div>';
    return;
  }
  container.innerHTML = state.devices.map((device) => {
    const status = deviceStatus(device);
    const sms = device.securityCode ? `FINDMYPHONE#RING#${device.securityCode}` : '';
    const battery = device.batteryPercent == null ? '—' : `${device.batteryPercent}%`;
    const copyButton = sms
      ? `<button class="button button--ghost" data-action="copy-sms" data-text="${escapeHtml(sms)}">复制短信</button>`
      : '<span class="hint">安全码未在云端保存，请从手机 App 复制</span>';
    return `<article class="device">
      <div class="device-top">
        <span class="device-name">${escapeHtml(device.name)}</span>
        <span class="pill pill--${status.kind}">${escapeHtml(status.label)}</span>
      </div>
      <div class="mono">${escapeHtml(device.deviceId)}</div>
      <div class="meta">最后心跳：${escapeHtml(formatTime(device.lastSeenAt))} · 电量：${escapeHtml(battery)}</div>
      <div class="sms-box">
        <div class="sms-label">短信触发内容</div>
        <div class="mono">${escapeHtml(sms || '—')}</div>
      </div>
      <div class="device-actions">
        <button class="button button--primary" data-action="ring" data-device="${escapeHtml(device.deviceId)}">下发响铃指令</button>
        ${copyButton}
        <button class="button button--ghost" data-action="copy-id" data-text="${escapeHtml(device.deviceId)}">复制 ID</button>
      </div>
    </article>`;
  }).join('');
}

function renderCommands() {
  const container = byId('commands');
  if (state.commands.length === 0) {
    container.innerHTML = '<tr><td colspan="5" class="empty">暂无指令</td></tr>';
    return;
  }
  container.innerHTML = state.commands.map((command) => {
    const statusText = { SENT: '已发送', ACKNOWLEDGED: '已确认', TIMED_OUT: '已超时' }[command.status] || command.status;
    const statusClass = String(command.status).toLowerCase().replace('_', '-');
    const device = state.devices.find((item) => item.deviceId === command.deviceId);
    const deviceName = device ? device.name : command.deviceId;
    return `<tr>
      <td>${escapeHtml(formatTime(command.sentAt))}</td>
      <td>${escapeHtml(deviceName)}</td>
      <td><span class="pill pill--${escapeHtml(statusClass)}">${escapeHtml(statusText)}</span></td>
      <td>${command.source === 'PANEL' ? '云端轮询' : escapeHtml(command.source)}</td>
      <td>${escapeHtml(formatTime(command.ackAt))}</td>
    </tr>`;
  }).join('');
}

async function describeError(response) {
  try {
    const data = await response.json();
    return data.message || data.error || `HTTP ${response.status}`;
  } catch {
    return `HTTP ${response.status}`;
  }
}

async function loadList(path, etagKey, responseKey, render) {
  const extra = state[etagKey] ? { 'If-None-Match': state[etagKey] } : {};
  const response = await fetch(`${API_BASE}${path}`, { headers: authHeaders(extra) });
  if (response.status === 304) return;
  if (!response.ok) throw new Error(await describeError(response));
  const data = await response.json();
  state[etagKey] = response.headers.get('ETag') || null;
  state[responseKey] = Array.isArray(data[responseKey]) ? data[responseKey] : [];
  render();
}

async function refresh() {
  if (document.visibilityState !== 'visible' || state.inFlight) return;
  state.inFlight = true;
  try {
    await Promise.all([
      loadList('/devices', 'devicesEtag', 'devices', renderDevices),
      loadList('/commands?limit=100', 'commandsEtag', 'commands', renderCommands)
    ]);
    setConnection('online');
    byId('errorBanner').hidden = true;
  } catch (error) {
    setConnection('offline');
    const banner = byId('errorBanner');
    banner.textContent = `刷新失败：${error.message}`;
    banner.hidden = false;
  } finally {
    state.inFlight = false;
  }
}

function randomCode() {
  const value = crypto.getRandomValues(new Uint32Array(1))[0] % 1000000;
  return String(value).padStart(6, '0');
}

byId('generateId').addEventListener('click', () => {
  byId('newDeviceId').value = crypto.randomUUID();
});

byId('generateCode').addEventListener('click', () => {
  byId('newCode').value = randomCode();
});

byId('saveToken').addEventListener('click', () => {
  localStorage.setItem('fmp-panel-token', byId('panelToken').value.trim());
  byId('panelToken').value = '';
  state.devicesEtag = null;
  state.commandsEtag = null;
  refresh();
  toast('令牌已保存在本机浏览器');
});

byId('registerForm').addEventListener('submit', async (event) => {
  event.preventDefault();
  const deviceId = byId('newDeviceId').value.trim();
  const name = byId('newName').value.trim();
  const securityCode = byId('newCode').value.trim();
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(deviceId)) {
    toast('设备 ID 只能包含字母、数字、下划线和连字符');
    return;
  }
  if (!/^\d{6}$/.test(securityCode)) {
    toast('安全码必须是 6 位数字');
    return;
  }
  try {
    const response = await fetch(`${API_BASE}/devices`, {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify({ deviceId, name, securityCode })
    });
    if (!response.ok) throw new Error(await describeError(response));
    byId('registerForm').reset();
    toast('设备已注册');
    await refresh();
  } catch (error) {
    toast(`注册失败：${error.message}`);
  }
});

byId('devices').addEventListener('click', async (event) => {
  const button = event.target.closest('button[data-action]');
  if (!button) return;
  const action = button.dataset.action;
  if (action === 'copy-sms') {
    await copyText(button.dataset.text, '短信内容');
    return;
  }
  if (action === 'copy-id') {
    await copyText(button.dataset.text, '设备 ID');
    return;
  }
  if (action === 'ring') {
    button.disabled = true;
    try {
      const response = await fetch(`${API_BASE}/commands`, {
        method: 'POST',
        headers: authHeaders({
          'Content-Type': 'application/json',
          'Idempotency-Key': crypto.randomUUID()
        }),
        body: JSON.stringify({ deviceId: button.dataset.device, type: 'RING' })
      });
      if (!response.ok) throw new Error(await describeError(response));
      toast('响铃指令已下发，等待手机轮询确认');
      await refresh();
    } catch (error) {
      toast(`下发失败：${error.message}`);
    } finally {
      button.disabled = false;
    }
  }
});

byId('panelToken').value = localStorage.getItem('fmp-panel-token') || '';
refresh();
setInterval(refresh, REFRESH_MS);
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') refresh();
});
