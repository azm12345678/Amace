package io.am.ace.android

import org.json.JSONArray
import org.json.JSONObject

data class Framework(
    val connected: Boolean = false,
    val live: Boolean = true,
    val name: String = "—",
    val version: String = "—",
    val api: Int = 102,
    val scope: List<String> = emptyList(),
    val error: String = "",
)

data class SysInfo(
    val android: String = "—",
    val sdk: Int = 0,
    val model: String = "—",
    val brand: String = "—",
    val manufacturer: String = "—",
    val fingerprint: String = "—",
    val kernel: String = "—",
    val selinux: String = "—",
    val abi: String = "—",
    val securityPatch: String = "—",
    val cpu: String = "—",
    val cores: Int = 0,
)

data class Snapshot(
    val version: String = "—",
    val packageName: String = "io.am.ace.android",
    val apiTarget: Int = 102,
    val root: Boolean = false,
    val rootGranted: Boolean = false,
    val rootRevoked: Boolean = false,
    val framework: Framework = Framework(),
    val system: SysInfo = SysInfo(),
    val injections: Map<String, Long> = emptyMap(),
    val error: String = "",
) {
    fun injectedCount(now: Long = System.currentTimeMillis()): Int =
        framework.scope.count { raw ->
            val pkg = raw.split("/").firstOrNull() ?: raw
            val t = injections[pkg] ?: return@count false
            now - t in 0..(10 * 60 * 1000L)
        }
}

data class AppDetail(
    val packageName: String = "",
    val installed: Boolean = false,
    val system: Boolean = false,
    val label: String = "",
    val version: String = "—",
    val versionCode: Long = 0,
    val size: Long = 0,
    val uid: Int = -1,
    val installedAt: Long = 0,
    val injected: Boolean = false,
    val lastSeen: Long = 0,
    val targetSdk: Int = 0,
    val minSdk: Int = 0,
    val hardened: Boolean = false,
    val packer: String = "",
    val icon: String = "",
    val error: String = "",
)

data class DexEntry(val dex: String, val cls: String)

data class Rule(
    val id: String = "",
    val pkg: String = "",
    val activity: String = "",
    val viewId: String = "",
    val className: String = "",
    val text: String = "",
    val desc: String = "",
    val mode: String = "hide",
    val enabled: Boolean = true,
    val callStack: String = "",
    val viewInfo: List<Pair<String, String>> = emptyList(),
    val layoutXml: String = "",
    val dexInfo: String = "",
    val dexMap: List<DexEntry> = emptyList(),
    val apk: String = "",
    val manifest: String = "",
    val intent: String = "",
) {
    val headline: String
        get() = when {
            viewId.isNotEmpty() -> viewId.substringAfterLast('/')
            text.isNotEmpty() -> text
            desc.isNotEmpty() -> desc
            className.isNotEmpty() -> className.substringAfterLast('.')
            else -> "规则"
        }

    val modeLabel: String get() = if (mode == "remove") "移除" else "隐藏"

    val shortActivity: String get() = activity.substringAfterLast('.').ifEmpty { "—" }

    val xmlFiles: List<String>
        get() = layoutXml.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
            .map { if (it.endsWith(".xml")) it else "$it.xml" }

    val dexEntries: List<DexEntry>
        get() = if (dexMap.isNotEmpty()) dexMap
        else dexInfo.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
            .map { DexEntry(it, "") }

    val source: String get() = if (className.isEmpty() && viewInfo.isEmpty() && text.isEmpty()) "COMPOSE/A11Y" else "VIEW"
}

data class RuleHit(val count: Int = 0, val last: Long = 0, val act: String = "", val view: String = "", val vid: String = "")

data class LogEntry(
    val ts: Long = 0,
    val lvl: Int = 3,
    val tag: String = "",
    val pkg: String = "",
    val act: String = "",
    val op: String = "",
    val msg: String = "",
    val raw: String = "",
)

data class AppConfig(
    val master: Boolean = true,
    val unlockSecure: Boolean = true,
    val toastPrefix: Boolean = true,
    val clipboardToast: Boolean = false,
    val activityLog: Boolean = true,
    val toastPrefixText: String = "Amace · ",
    val logLimit: Int = 400,
    val logEnabled: Boolean = true,
    val logLevel: Int = 3,
    val logLimitKb: Int = 256,
    val showSystemApps: Boolean = false,
    val navHideLabels: Boolean = true,
    val showBall: Boolean = true,
    val enableComposeParser: Boolean = false,
    val enableWebParser: Boolean = false,
    val enableFlutterParser: Boolean = false,
    val enableSurfaceParser: Boolean = false,
    val darkMode: Boolean = false,
    val updatedAt: Long = 0L,
) {
    fun toJson(): String = JSONObject().apply {
        put("schema", 1)
        put("master", master)
        put("unlock_secure", unlockSecure)
        put("toast_prefix", toastPrefix)
        put("clipboard_toast", clipboardToast)
        put("activity_log", activityLog)
        put("toast_prefix_text", toastPrefixText)
        put("log_limit", logLimit)
        put("log_enabled", logEnabled)
        put("log_level", logLevel)
        put("log_limit_kb", logLimitKb)
        put("show_system_apps", showSystemApps)
        put("nav_hide_labels", navHideLabels)
        put("show_ball", showBall)
        put("enable_compose_parser", enableComposeParser)
        put("enable_web_parser", enableWebParser)
        put("enable_flutter_parser", enableFlutterParser)
        put("enable_surface_parser", enableSurfaceParser)
        put("dark_mode", darkMode)
        put("updated_at", System.currentTimeMillis() / 1000L)
    }.toString()
}

// ---------------------------------------------------------------- parsing

private fun JSONObject.str(key: String, def: String = "—"): String {
    if (!has(key) || isNull(key)) return def
    return optString(key, def)
}

private fun JSONObject.boolean(key: String, def: Boolean = false): Boolean = optBoolean(key, def)

fun parseSnapshot(raw: String): Snapshot {
    try {
        val o = JSONObject(raw)
        val fwObj = o.optJSONObject("framework") ?: JSONObject()
        val scope = ArrayList<String>()
        fwObj.optJSONArray("scope")?.let { arr -> for (i in 0 until arr.length()) scope.add(arr.optString(i)) }
        val fw = Framework(
            connected = fwObj.boolean("connected"),
            live = fwObj.optBoolean("live", true),
            name = fwObj.str("name"),
            version = fwObj.str("version"),
            api = fwObj.optInt("api", 102),
            scope = scope,
            error = fwObj.optString("error", ""),
        )
        val sy = o.optJSONObject("system") ?: JSONObject()
        val sys = SysInfo(
            android = sy.str("android"), sdk = sy.optInt("sdk", 0), model = sy.str("model"),
            brand = sy.str("brand"), manufacturer = sy.str("manufacturer"),
            fingerprint = sy.str("fingerprint"), kernel = sy.str("kernel"),
            selinux = sy.str("selinux"), abi = sy.str("abi"),
            securityPatch = sy.str("securityPatch"), cpu = sy.str("cpu"),
            cores = sy.optInt("cores", 0),
        )
        val inj = HashMap<String, Long>()
        o.optJSONObject("injections")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optJSONObject(k) ?: continue
                inj[k] = v.optLong("time", 0L)
            }
        }
        return Snapshot(
            version = o.str("version"), packageName = o.str("package", "io.am.ace.android"),
            apiTarget = o.optInt("apiTarget", 102),
            root = o.boolean("root"), rootGranted = o.boolean("rootGranted"),
            rootRevoked = o.boolean("rootRevoked"),
            framework = fw, system = sys, injections = inj,
            error = o.optString("error", ""),
        )
    } catch (t: Throwable) {
        return Snapshot(error = t.message ?: "")
    }
}

fun parseApps(raw: String): List<AppDetail> {
    val out = ArrayList<AppDetail>()
    try {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                AppDetail(
                    packageName = o.optString("package", ""),
                    installed = o.boolean("installed"),
                    system = o.boolean("system"),
                    label = o.optString("label", o.optString("package", "")),
                    version = o.optString("version", "—"),
                    versionCode = o.optLong("versionCode", 0),
                    size = o.optLong("size", 0),
                    uid = o.optInt("uid", -1),
                    installedAt = o.optLong("installedAt", 0),
                    injected = o.boolean("injected"),
                    lastSeen = o.optLong("lastSeen", 0),
                    targetSdk = o.optInt("targetSdk", 0),
                    minSdk = o.optInt("minSdk", 0),
                    hardened = o.boolean("hardened"),
                    packer = o.optString("packer", ""),
                    icon = o.optString("icon", ""),
                    error = o.optString("error", ""),
                )
            )
        }
    } catch (_: Throwable) {
    }
    return out
}

fun parseRules(raw: String): Map<String, List<Rule>> {
    val out = LinkedHashMap<String, List<Rule>>()
    try {
        val root = JSONObject(raw)
        val keys = root.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            val arr = root.optJSONArray(pkg) ?: continue
            val list = ArrayList<Rule>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val viewInfo = ArrayList<Pair<String, String>>()
                val viRaw = o.optString("view_info", "")
                if (viRaw.startsWith("{")) {
                    try {
                        val vi = JSONObject(viRaw)
                        val k2 = vi.keys()
                        while (k2.hasNext()) {
                            val key = k2.next()
                            viewInfo.add(key to vi.optString(key, ""))
                        }
                    } catch (_: Throwable) {
                    }
                }
                val dexMap = ArrayList<DexEntry>()
                val dmRaw = o.optString("dex_map", "")
                if (dmRaw.startsWith("[")) {
                    try {
                        val dm = JSONArray(dmRaw)
                        for (j in 0 until dm.length()) {
                            val e = dm.optJSONObject(j) ?: continue
                            dexMap.add(DexEntry(e.optString("dex", ""), e.optString("cls", "")))
                        }
                    } catch (_: Throwable) {
                    }
                }
                list.add(
                    Rule(
                        id = o.optString("id", ""),
                        pkg = o.optString("pkg", pkg),
                        activity = o.optString("activity", ""),
                        viewId = o.optString("view_id", ""),
                        className = o.optString("class_name", ""),
                        text = o.optString("text", ""),
                        desc = o.optString("desc", ""),
                        mode = o.optString("mode", "hide"),
                        enabled = o.optBoolean("enabled", true),
                        callStack = o.optString("call_stack", ""),
                        viewInfo = viewInfo,
                        layoutXml = o.optString("layout_xml", ""),
                        dexInfo = o.optString("dex_info", ""),
                        dexMap = dexMap,
                        apk = o.optString("apk", ""),
                        manifest = o.optString("manifest", ""),
                        intent = o.optString("intent", ""),
                    )
                )
            }
            out[pkg] = list
        }
    } catch (_: Throwable) {
    }
    return out
}

fun parseHits(raw: String): Map<String, Map<String, RuleHit>> {
    val out = HashMap<String, Map<String, RuleHit>>()
    try {
        val root = JSONObject(raw)
        val pkgs = root.keys()
        while (pkgs.hasNext()) {
            val pkg = pkgs.next()
            val map = HashMap<String, RuleHit>()
            val obj = root.optJSONObject(pkg) ?: continue
            val ids = obj.keys()
            while (ids.hasNext()) {
                val id = ids.next()
                val o = obj.optJSONObject(id) ?: continue
                map[id] = RuleHit(
                    count = o.optInt("count", 0),
                    last = o.optLong("last", 0),
                    act = o.optString("act", ""),
                    view = o.optString("view", ""),
                    vid = o.optString("vid", ""),
                )
            }
            out[pkg] = map
        }
    } catch (_: Throwable) {
    }
    return out
}

fun parseConfig(raw: String): AppConfig {
    try {
        val o = JSONObject(raw)
        return AppConfig(
            master = o.optBoolean("master", true),
            unlockSecure = o.optBoolean("unlock_secure", true),
            toastPrefix = o.optBoolean("toast_prefix", true),
            clipboardToast = o.optBoolean("clipboard_toast", false),
            activityLog = o.optBoolean("activity_log", true),
            toastPrefixText = o.optString("toast_prefix_text", "Amace · "),
            logLimit = o.optInt("log_limit", 400),
            logEnabled = o.optBoolean("log_enabled", true),
            logLevel = o.optInt("log_level", 3),
            logLimitKb = o.optInt("log_limit_kb", 256),
            showSystemApps = o.optBoolean("show_system_apps", false),
            navHideLabels = o.optBoolean("nav_hide_labels", true),
            showBall = o.optBoolean("show_ball", true),
            enableComposeParser = o.optBoolean("enable_compose_parser", false),
            enableWebParser = o.optBoolean("enable_web_parser", false),
            enableFlutterParser = o.optBoolean("enable_flutter_parser", false),
            enableSurfaceParser = o.optBoolean("enable_surface_parser", false),
            darkMode = o.optBoolean("dark_mode", false),
            updatedAt = o.optLong("updated_at", 0L),
        )
    } catch (_: Throwable) {
        return AppConfig()
    }
}

fun parseLogs(text: String): List<LogEntry> {
    val out = ArrayList<LogEntry>()
    for (line in text.split('\n')) {
        val t = line.trim()
        if (t.isEmpty()) continue
        if (t.startsWith("{")) {
            try {
                val o = JSONObject(t)
                out.add(
                    LogEntry(
                        ts = o.optLong("ts", 0), lvl = o.optInt("lvl", 3),
                        tag = o.optString("tag", ""), pkg = o.optString("pkg", ""),
                        act = o.optString("act", ""), op = o.optString("op", ""),
                        msg = o.optString("msg", ""), raw = t,
                    )
                )
                continue
            } catch (_: Throwable) {
            }
        }
        out.add(LogEntry(raw = t, msg = t))
    }
    return out
}

fun parseA11y(raw: String): Boolean {
    return try {
        val o = JSONObject(raw)
        o.optBoolean("enabled", false) || o.optBoolean("connected", false)
    } catch (_: Throwable) {
        false
    }
}
