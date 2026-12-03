# Backend

零依赖的 Node.js（>=20）HTTP 服务，同时托管控制面板静态页面。数据保存在本地 JSON 文件，适合个人自用；可按同样的接口契约移植到 API Gateway + Lambda + DynamoDB。

## 启动

```bash
cd backend
npm start                 # 默认 http://localhost:8787
PORT=8787 PANEL_TOKEN=your-secret npm start
```

环境变量：

| 变量 | 说明 |
|---|---|
| `PORT` | 监听端口，默认 8787 |
| `DATA_FILE` | 数据文件路径，默认 `backend/data/store.json` |
| `PANEL_TOKEN` | 控制面板写/读接口的 Bearer 令牌；不设置则面板公开，仅限可信网络使用 |
| `DATA_ENCRYPTION_KEY` | 用于加密云端保存的安全码；不设置时自动生成随机密钥到 `backend/data/.key`（权限 0600，切勿提交或丢失） |

## 接口（均在 `/api` 下）

| 方法与路径 | 身份 | 说明 |
|---|---|---|
| `GET /health` | 公开 | 健康检查 |
| `GET /devices` | 面板令牌 | 设备列表；包含安全码以便复制短信 |
| `POST /devices` | 面板令牌 | 注册 `{deviceId, name, securityCode}` |
| `GET /devices/{id}/pending-command?battery=0..100` | 设备安全码 | 查询最早的待处理指令，同时更新心跳/电量 |
| `POST /devices/{id}/ack` | 设备安全码 | `{commandId}` 确认，重复调用幂等 |
| `POST /commands` | 面板令牌 | `{deviceId, type:"RING"}`，支持 `Idempotency-Key` |
| `GET /commands?deviceId=&limit=` | 面板令牌 | 指令历史 |

- 设备身份通过 `Authorization: Bearer {securityCode}` 校验，服务端只保存 scrypt 哈希，无法被任意设备读取或确认他人指令。
- 指令 24 小时后自动标记 `TIMED_OUT`，不会再触发响铃。
- 列表接口返回 `ETag`，控制面板用 `If-None-Match` 跳过无变化的刷新。
- 请求体上限 16 KB；日志不记录令牌、安全码或请求内容。

## 测试

```bash
npm test    # node:test，覆盖鉴权、设备隔离、幂等确认、过期、心跳与 ETag
```
