# Android App

Kotlin + Gradle，无第三方运行时依赖（仅 Kotlin 标准库）；最小 SDK 23，编译/目标 SDK 36。

## 构建

```bash
cd android
./gradlew test assembleDebug --offline   # 依赖已缓存时
./gradlew test assembleDebug             # 首次需联网
```

产物：`android/app/build/outputs/apk/debug/app-debug.apk`。

Debug 包额外允许明文 HTTP，方便真机连接同一局域网内的 `http://<电脑IP>:8787/api`；Release 包不开放，公网请配置 HTTPS。

## 首次配对

1. 安装后打开 App，自动生成本机 `deviceId` 和 6 位 `securityCode`，保存在应用私有存储中。
2. 授予「短信接收」权限；Android 13+ 还需要授予「通知」权限。
3. 如需云端兜底，在 App 中填写云端 API 基址（例如 `https://your-domain/api`）和轮询间隔（5–60 分钟，默认 10）。
4. 在控制面板用相同的 `deviceId` 和 `securityCode` 注册设备。
5. 在国产 ROM 上把 App 加入自启动/短信通知白名单，并为精确闹钟开启「允许设置精确闹钟」。

## 两条触发路径

- **短信（主）**：系统广播 `SMS_RECEIVED` → `SmsReceiver` 校验 `FINDMYPHONE#RING#{securityCode}` → `Ringer`。短信不拦截、不删除、不回执。
- **闹钟（兜底）**：`AlarmManager.setExactAndAllowWhileIdle`（无权限时降级 `setAndAllowWhileIdle`）→ `PollReceiver` 一次 HTTPS GET → 命中 `RING` 则复用 `Ringer` → POST 确认并更新心跳。闹钟在每次唤醒时先重新注册，进程被杀也不会丢失下一次轮询；开机/应用更新后由 `BootReceiver` 重建。

## 响铃执行器

`Ringer` 在同一入口里处理闹钟音量、震动、高优先级通知和 15 秒 Partial Wake Lock；响铃 10 秒后自动停止。短信和云端路径共用它，并通过 `BroadcastReceiver.goAsync()` 保证执行窗口不被系统提前回收。

响铃前会临时把 `STREAM_ALARM` 拉到最大，10 秒结束后恢复原音量；如果进程在响铃中被杀，下次 App 启动（包括开机、应用更新）会自动恢复。Android 没有“给单个 App 单独音量授权”的接口，因此这是最接近“强制响铃”的做法；勿扰模式若设置为连闹钟也静音，则仍会无声，需要在系统勿扰设置里允许闹钟。

## 去重与安全

- `TriggerGuard` 将最近一次触发的事件键持久化，短信 30 秒、云端指令 24 小时内不重复响铃。
- `securityCode` 使用 Android Keystore 的 AES-GCM 加密后存入 SharedPreferences；不写日志、不进代码仓库。
- 云端设备接口使用 `Authorization: Bearer {securityCode}` 校验身份，服务端只存 scrypt 哈希。

## 已知限制

- 某些 ROM 会拦截第三方短信广播或闹钟；需要在系统设置中手动放行。
- 未授予精确闹钟权限时轮询时间可能被系统平移。
- 短信触发不写云端指令历史（刻意设计：完全不依赖云服务）。
