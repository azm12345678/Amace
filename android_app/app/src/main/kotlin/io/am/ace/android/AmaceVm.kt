package io.am.ace.android

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Single state holder for the Compose UI. All Java bridge calls (root, framework
 * binder, PackageManager) run on Dispatchers.IO; UI state lives on Main.
 */
class AmaceVm(context: Context) {

    private val app: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var refreshingRules by mutableStateOf(false)
        private set
    var snapshot by mutableStateOf(Snapshot())
        private set
    var apps by mutableStateOf<List<AppDetail>>(emptyList())
        private set
    var rules by mutableStateOf<Map<String, List<Rule>>>(emptyMap())
        private set
    var hits by mutableStateOf<Map<String, Map<String, RuleHit>>>(emptyMap())
        private set
    var config by mutableStateOf(AppConfig())
        private set
    var logs by mutableStateOf<List<LogEntry>>(emptyList())
        private set
    var a11y by mutableStateOf(false)
        private set
    var appIcon by mutableStateOf<ImageBitmap?>(null)
        private set
    var toast by mutableStateOf<String?>(null)
        private set
    var toastError by mutableStateOf(false)
        private set
    private var toastSeq by mutableStateOf(0)

    val refreshingAny: Boolean get() = refreshing || refreshingRules

    fun toastSeqValue(): Int = toastSeq

    fun tip(message: String, error: Boolean = false) {
        toast = message
        toastError = error
        toastSeq++
    }

    fun consumeToast() {
        toast = null
    }

    fun bootstrap() {
        scope.launch {
            try {
                val cached = withContext(Dispatchers.IO) { Bridge.cachedSnapshot(app) }
                if (cached.isNotEmpty()) {
                    val snap = parseSnapshot(cached)
                    if (snap.framework.connected || snap.version != "—") {
                        snapshot = snap
                        ready = true
                    }
                }
            } catch (_: Throwable) {
            }
            refresh(silent = true)
        }
    }

    fun refresh(silent: Boolean = false) {
        if (refreshing) return
        refreshing = true
        scope.launch {
            try {
                val snapJson = withContext(Dispatchers.IO) { Bridge.snapshot(app) }
                val snap = parseSnapshot(snapJson)
                snapshot = snap
                ready = true
                val scopeCsv = snap.framework.scope.joinToString(",")
                val data = withContext(Dispatchers.IO) {
                    Triple(
                        Bridge.apps(app, scopeCsv),
                        Bridge.rules(app),
                        Bridge.config(app),
                    )
                }
                apps = parseApps(data.first)
                rules = parseRules(data.second)
                config = parseConfig(data.third)
                if (logs.isEmpty()) loadLogsInternal()
                val acc = withContext(Dispatchers.IO) { Bridge.accessibility(app) }
                a11y = parseA11y(acc)
                val icon = withContext(Dispatchers.IO) {
                    if (appIcon == null) Bridge.appIcon(app) else ""
                }
                if (icon.isNotEmpty()) decodeIcon(icon)?.let { appIcon = it }
                if (snap.error.isNotEmpty()) {
                    tip(snap.error, true)
                } else if (!silent && config.master) {
                    tip("已刷新")
                }
            } catch (t: Throwable) {
                tip("刷新失败：${t.message ?: t.javaClass.simpleName}", true)
            } finally {
                refreshing = false
            }
        }
    }

    fun refreshRules(showToast: Boolean = true) {
        if (refreshingRules) return
        refreshingRules = true
        scope.launch {
            try {
                val rulesJson = withContext(Dispatchers.IO) { Bridge.rules(app) }
                rules = parseRules(rulesJson)
                val hitsJson = withContext(Dispatchers.IO) { Bridge.ruleHits(app) }
                hits = parseHits(hitsJson)
                if (showToast) tip("已刷新 · ${rules.values.sumOf { it.size }} 条规则")
            } catch (t: Throwable) {
                tip("刷新失败：${t.message ?: t.javaClass.simpleName}", true)
            } finally {
                refreshingRules = false
            }
        }
    }

    fun refreshHits() {
        scope.launch {
            try {
                val hitsJson = withContext(Dispatchers.IO) { Bridge.ruleHits(app) }
                hits = parseHits(hitsJson)
            } catch (_: Throwable) {
            }
        }
    }

    fun loadLogs() {
        scope.launch {
            try {
                loadLogsInternal()
                tip("日志已刷新")
            } catch (t: Throwable) {
                tip("读取日志失败：${t.message}", true)
            }
        }
    }

    private suspend fun loadLogsInternal() {
        val text = withContext(Dispatchers.IO) { Bridge.logs(app) }
        logs = parseLogs(text)
    }

    fun clearLogs() {
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { Bridge.action(app, "clear_logs", "") }
                val msg = runCatching { JSONObject(res).optString("message", "") }.getOrDefault("")
                loadLogsInternal()
                tip(msg.ifEmpty { "日志已清空" })
            } catch (t: Throwable) {
                tip("清空失败：${t.message}", true)
            }
        }
    }

    private fun decodeIcon(b64: String): ImageBitmap? {
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }

    fun runAction(op: String, arg: String = "") {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { Bridge.action(app, op, arg) }
                val o = runCatching { JSONObject(res) }.getOrDefault(JSONObject())
                val ok = o.optBoolean("ok", false)
                val msg = o.optString("message", "").ifEmpty { if (ok) "操作完成" else "操作失败" }
                tip(msg, !ok)
                if (ok) refresh(silent = true)
            } catch (t: Throwable) {
                tip("操作失败：${t.message ?: t.javaClass.simpleName}", true)
            } finally {
                busy = false
            }
        }
    }

    fun openApp(pkg: String) = runAction("open_app", pkg)

    fun toggleRule(rule: Rule, enabled: Boolean) {
        // Optimistic update: flip instantly, then persist through root.
        val updated = rules.mapValues { (pkg, list) ->
            if (pkg != rule.pkg) list else list.map { if (it.id == rule.id) it.copy(enabled = enabled) else it }
        }
        rules = updated
        scope.launch {
            try {
                val arg = JSONObject().apply {
                    put("pkg", rule.pkg)
                    put("id", rule.id)
                    put("op", "toggle")
                    put("enabled", enabled)
                }.toString()
                val res = withContext(Dispatchers.IO) { Bridge.action(app, "rule_update", arg) }
                val o = runCatching { JSONObject(res) }.getOrDefault(JSONObject())
                val ok = o.optBoolean("ok", false)
                if (!ok) {
                    tip(o.optString("message", "规则更新失败"), true)
                    refreshRules(showToast = false)
                } else {
                    tip(if (enabled) "已启用规则" else "已停用规则")
                    val hitsJson = withContext(Dispatchers.IO) { Bridge.ruleHits(app) }
                    hits = parseHits(hitsJson)
                }
            } catch (t: Throwable) {
                tip("规则更新失败：${t.message}", true)
                refreshRules(showToast = false)
            }
        }
    }

    fun deleteRule(rule: Rule) {
        val updated = rules.mapValues { (pkg, list) ->
            if (pkg != rule.pkg) list else list.filter { it.id != rule.id }
        }
        rules = updated
        scope.launch {
            try {
                val arg = JSONObject().apply {
                    put("pkg", rule.pkg)
                    put("id", rule.id)
                    put("op", "delete")
                }.toString()
                val res = withContext(Dispatchers.IO) { Bridge.action(app, "rule_update", arg) }
                val o = runCatching { JSONObject(res) }.getOrDefault(JSONObject())
                val ok = o.optBoolean("ok", false)
                if (!ok) {
                    tip(o.optString("message", "删除失败"), true)
                    refreshRules(showToast = false)
                } else {
                    tip("规则已删除")
                }
            } catch (t: Throwable) {
                tip("删除失败：${t.message}", true)
                refreshRules(showToast = false)
            }
        }
    }

    fun updateConfig(mutate: (AppConfig) -> AppConfig) {
        val next = mutate(config)
        config = next
        scope.launch {
            val ok = withContext(Dispatchers.IO) { Bridge.saveConfig(app, next.toJson()) }
            tip(if (ok) "设置已保存" else "设置保存失败", !ok)
        }
    }

    fun setShowBall(show: Boolean) {
        config = config.copy(showBall = show)
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) {
                    val saved = Bridge.saveConfig(app, config.toJson())
                    Bridge.syncBallSetting(app, show)
                    BallNotifier.setHidden(app, !show)
                    saved
                }
                tip(if (ok) { if (show) "悬浮球已显示" else "已隐藏悬浮球（通知栏可恢复）" } else "设置保存失败", !ok)
            } catch (t: Throwable) {
                tip("设置失败：${t.message}", true)
            }
        }
    }

    fun loadAccessibility() {
        scope.launch {
            try {
                val acc = withContext(Dispatchers.IO) { Bridge.accessibility(app) }
                a11y = parseA11y(acc)
            } catch (_: Throwable) {
            }
        }
    }
}
