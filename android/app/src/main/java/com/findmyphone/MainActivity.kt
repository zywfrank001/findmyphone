package com.findmyphone

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var config: DeviceConfig
    private lateinit var deviceIdView: TextView
    private lateinit var codeView: TextView
    private lateinit var apiInput: EditText
    private lateinit var intervalInput: EditText
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.app_name)

        config = ConfigStore.load(this)
        if (!ConfigStore.hasDevice(this) || config.securityCode.length != 6) {
            config = config.copy(
                deviceId = if (config.deviceId.isBlank()) ConfigStore.newDeviceId() else config.deviceId,
                securityCode = ConfigStore.newSecurityCode()
            )
            ConfigStore.save(this, config)
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(24), dp(24), dp(40)) }
        val scroll = ScrollView(this)
        scroll.addView(root, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(scroll)

        root.add(label("找手机 · 本机配置"), top = 0)
        root.add(note("配置仅保存在此设备。安全码用系统keystore加密，不要分享给他人。"))

        deviceIdView = TextView(this).apply { textSize = 15f }
        root.add(deviceIdView)
        root.add(button("复制设备 ID") { copy(config.deviceId, "设备 ID") })

        codeView = TextView(this).apply { textSize = 20f }
        root.add(codeView)
        root.add(button("复制安全码") { copy(config.securityCode, "安全码") })
        root.add(button("重新生成安全码") {
            config = config.copy(securityCode = ConfigStore.newSecurityCode())
            ConfigStore.save(this, config)
            refreshViews()
            statusView.text = "安全码已更新；请同时在控制面板重新注册该设备。"
        })

        root.add(label("云端兜底（可选但推荐）"), top = 28)
        apiInput = EditText(this).apply {
            hint = "API 基址，例如 https://your-domain.example/api"
            setText(config.apiBaseUrl)
            isSingleLine = true
        }
        root.add(apiInput)
        intervalInput = EditText(this).apply {
            hint = "轮询间隔（分钟，5-60）"
            setText(config.pollIntervalMinutes.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        root.add(intervalInput)
        root.add(button("保存并启用轮询") { saveAndSchedule() })

        root.add(label("权限与测试"), top = 28)
        root.add(button("授予短信接收权限") { requestRuntimePermissions() })
        root.add(button("授予通知权限") { requestRuntimePermissions() })
        root.add(button("精确闹钟设置") { openExactAlarmSettings() })
        root.add(button("测试响铃 10 秒") { Ringer.ring(this, "TEST") })

        statusView = TextView(this).apply { textSize = 14f }
        root.add(statusView, top = 24)

        refreshViews()
        AlarmScheduler.schedule(this, config)
        requestRuntimePermissions()
    }

    private fun refreshViews() {
        deviceIdView.text = "设备 ID：${config.deviceId}"
        codeView.text = "安全码：${config.securityCode}"
        statusView.text = if (config.apiBaseUrl == ConfigStore.DEFAULT_API_BASE) {
            "短信链路已就绪。请填写自己的云端 API 基址以启用轮询兜底。"
        } else {
            "短信链路已就绪。轮询间隔：${config.pollIntervalMinutes} 分钟。"
        }
    }

    private fun saveAndSchedule() {
        val base = apiInput.text.toString().trim().trimEnd('/')
        if (!base.startsWith("https://") && !base.startsWith("http://")) {
            statusView.text = "API 基址必须以 http:// 或 https:// 开头。"
            return
        }
        val minutes = intervalInput.text.toString().toIntOrNull()?.coerceIn(5, 60)
            ?: ConfigStore.DEFAULT_POLL_MINUTES
        config = config.copy(apiBaseUrl = base, pollIntervalMinutes = minutes)
        ConfigStore.save(this, config)
        AlarmScheduler.schedule(this, config)
        refreshViews()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(AlarmManager::class.java)
            if (manager != null && !manager.canScheduleExactAlarms()) {
                statusView.text = "已保存。系统未授予精确闹钟权限，将使用近似唤醒；可点「精确闹钟设置」开启。"
            }
        }
    }

    private fun requestRuntimePermissions() {
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECEIVE_SMS
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isEmpty()) {
            statusView.text = "短信与通知权限均已授予。"
        } else {
            requestPermissions(needed.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            statusView.text = "当前系统版本无需精确闹钟授权。"
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            statusView.text = "无法打开精确闹钟设置，请在系统设置中手动允许。"
        }
    }

    private fun copy(text: String, label: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "已复制$label", Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        val denied = grantResults.any { it != PackageManager.PERMISSION_GRANTED }
        statusView.text = if (denied) {
            "部分权限被拒绝：短信触发需要 RECEIVE_SMS；通知提醒需要 POST_NOTIFICATIONS。"
        } else {
            "短信与通知权限均已授予。"
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTypeface(null, android.graphics.Typeface.BOLD)
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(0xFF555555.toInt())
    }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply { this.text = text; setOnClickListener { onClick() } }

    private fun LinearLayout.add(view: View, top: Int = 12) {
        val params = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        params.topMargin = dp(top)
        addView(view, params)
    }

    companion object {
        private const val REQUEST_PERMISSIONS = 42
    }
}
