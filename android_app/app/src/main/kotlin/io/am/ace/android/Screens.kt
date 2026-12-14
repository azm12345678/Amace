package io.am.ace.android

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ------------------------------------------------------------------ helpers

private fun decodeIconBitmap(b64: String): ImageBitmap? {
    if (b64.isEmpty()) return null
    return try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

private fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "—"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun fmtDate(ms: Long): String {
    if (ms <= 0) return "—"
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ms))
}

private fun fmtTime(ms: Long): String {
    if (ms <= 0) return "—"
    return SimpleDateFormat("M/d HH:mm:ss", Locale.getDefault()).format(Date(ms))
}

private fun fmtClock(ms: Long): String {
    if (ms <= 0) return ""
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
}

private fun shortAct(name: String): String {
    if (name.isEmpty()) return "—"
    return name.substringAfterLast('.')
}

private fun levelColor(lvl: Int): Color = when (lvl) {
    4 -> C.amber
    5, 6 -> C.red
    2 -> C.textDim
    1 -> C.textFaint
    else -> C.green
}

private fun ruleCopyText(rule: Rule, hit: RuleHit?): String {
    val sb = StringBuilder()
    sb.appendLine("规则：${rule.headline}")
    sb.appendLine("状态：${if (rule.enabled) "已启用" else "已停用"} / ${rule.modeLabel}")
    sb.appendLine("调用次数：${hit?.count ?: 0} 次")
    if (hit != null && hit.last > 0) sb.appendLine("最近命中：${fmtTime(hit.last)}")
    if (rule.activity.isNotEmpty()) sb.appendLine("关联页面：${rule.activity}")
    if (rule.viewId.isNotEmpty()) sb.appendLine("view id：${rule.viewId}")
    if (rule.className.isNotEmpty()) sb.appendLine("控件：${rule.className}")
    sb.appendLine("来源：${rule.source}")
    if (rule.xmlFiles.isNotEmpty()) {
        sb.appendLine("XML布局：")
        rule.xmlFiles.forEach { sb.appendLine("  $it") }
    }
    if (rule.dexEntries.isNotEmpty()) {
        sb.appendLine("dex调用：")
        rule.dexEntries.forEach { sb.appendLine("  ${it.dex}${if (it.cls.isEmpty()) "" else " → ${it.cls}"}") }
    }
    if (rule.apk.isNotEmpty()) sb.appendLine("APK：${rule.apk}")
    if (rule.manifest.isNotEmpty()) {
        sb.appendLine("AndroidManifest.xml：")
        sb.appendLine(rule.manifest)
    }
    if (rule.intent.isNotEmpty()) {
        sb.appendLine("调用内容：")
        sb.appendLine(rule.intent)
    }
    if (rule.viewInfo.isNotEmpty()) {
        sb.appendLine("View 查看：")
        rule.viewInfo.forEach { sb.appendLine("  ${it.first}: ${it.second}") }
    }
    if (rule.callStack.isNotEmpty()) {
        sb.appendLine("调用堆栈：")
        sb.appendLine(rule.callStack)
    }
    return sb.toString().trimEnd()
}

// ------------------------------------------------------------------ root

private data class ScreenKey(val page: Int, val overlay: String?)

@Composable
fun AmaceApp(vm: AmaceVm) {
    var page by remember { mutableStateOf(0) }
    var overlay by remember { mutableStateOf<String?>(null) }
    var aboutFromSettings by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.bootstrap() }
    LaunchedEffect(page, overlay) {
        if (overlay == null && page == 2) vm.refreshHits()
        if (overlay == "settings") vm.loadAccessibility()
    }
    BackHandler(enabled = overlay != null || page != 0) {
        when {
            overlay == "logs" -> overlay = "settings"
            overlay == "about" -> overlay = if (aboutFromSettings) "settings" else null
            overlay != null -> overlay = null
            else -> page = 0
        }
    }

    AmaceTheme {
        AmaceBackdrop {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                val screenKey = ScreenKey(page, overlay)
                AnimatedContent(
                    targetState = screenKey,
                    transitionSpec = {
                        val from = initialState
                        val to = targetState
                        val dir = when {
                            to.overlay != null && from.overlay == null -> 1
                            to.overlay == null && from.overlay != null -> -1
                            to.overlay != null && from.overlay != null -> 1
                            else -> if (to.page >= from.page) 1 else -1
                        }
                        val enter = (if (dir >= 0) {
                            slideInHorizontally(tween(280)) { it / 5 }
                        } else {
                            slideInHorizontally(tween(280)) { -it / 5 }
                        }) + fadeIn(tween(220))
                        val exit = (if (dir >= 0) {
                            slideOutHorizontally(tween(220)) { -it / 6 }
                        } else {
                            slideOutHorizontally(tween(220)) { it / 6 }
                        }) + fadeOut(tween(170))
                        enter togetherWith exit
                    },
                    label = "screen",
                ) { k ->
                    when (k.overlay) {
                        "settings" -> SettingsScreen(
                            vm,
                            onBack = { overlay = null },
                            onLogs = { overlay = "logs" },
                            onAbout = { aboutFromSettings = true; overlay = "about" },
                        )
                        "logs" -> LogsScreen(vm, onBack = { overlay = "settings" })
                        "about" -> AboutScreen(vm, onBack = { overlay = if (aboutFromSettings) "settings" else null })
                        else -> when (k.page) {
                            0 -> HomeScreen(
                                vm,
                                onSettings = { overlay = "settings" },
                                onAbout = { aboutFromSettings = false; overlay = "about" },
                            )
                            1 -> AppsScreen(vm)
                            else -> RulesScreen(vm)
                        }
                    }
                }
                AnimatedVisibility(
                    visible = overlay == null,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically(tween(240)) { it } + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
                ) {
                    BottomNav(
                        current = page,
                        hideLabels = vm.config.navHideLabels,
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(bottom = 14.dp),
                        onSelect = { page = it },
                    )
                }
                ToastHost(
                    vm,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (overlay == null) 92.dp else 28.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ home

@Composable
private fun Metric(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = bold(24f))
        Text(label, style = regular(9.5f).copy(color = C.textFaint))
    }
}

@Composable
private fun BrandHeader(vm: AmaceVm, onSettings: () -> Unit, onAbout: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIconView(vm.appIcon, "A", 40.dp, 12.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("Amace", style = bold(27f))
            Text("FROSTED GLASS · API ${vm.snapshot.apiTarget}", style = mono(8.5f, C.textFaint))
        }
        RoundIconButton(Icons.Filled.Refresh, { vm.refresh() }, busy = vm.refreshing)
        Spacer(Modifier.width(7.dp))
        RoundIconButton(Icons.Filled.Settings, onSettings)
        Spacer(Modifier.width(7.dp))
        RoundIconButton(Icons.Filled.Info, onAbout)
    }
}

@Composable
private fun HeroCard(vm: AmaceVm) {
    val snap = vm.snapshot
    val fw = snap.framework
    val booting = !vm.ready && !fw.connected
    val connected = fw.connected && fw.live
    val scopeEmpty = fw.scope.isEmpty()
    val noRoot = vm.ready && !snap.rootGranted
    val rootRevoked = vm.ready && snap.rootRevoked
    val error = snap.error.isNotEmpty() || fw.error.isNotEmpty()
    val active = connected && !scopeEmpty && !noRoot && !rootRevoked && !error
    val status = when {
        booting -> "读取中"
        rootRevoked -> "异常"
        !connected || scopeEmpty -> "未激活"
        noRoot || error -> "异常"
        else -> "已激活"
    }
    val statusColor = when {
        booting -> C.textDim
        status == "已激活" -> C.green
        status == "未激活" -> C.amber
        else -> C.red
    }
    val issues = ArrayList<String>()
    if (noRoot && vm.ready) {
        issues.add(
            if (snap.rootRevoked) "Root 权限已被撤销或被拒绝：强停应用、规则写回、重启 SystemUI 不可用，请点下方「重新授权 ROOT」并在 root 管理器中允许"
            else "Root 未授权：强停应用、规则写回、重启 SystemUI 不可用，可点下方「授权 ROOT」开启"
        )
    }
    if (!fw.connected) {
        issues.add(fw.error.ifEmpty { "未连接到 Xposed 框架：请在 Vector / LSPosed 中启用 Amace 模块，并勾选至少一个应用" })
    } else if (!fw.live) {
        issues.add("框架信息来自本地缓存，实时读取失败；请刷新")
    } else if (scopeEmpty) {
        issues.add("作用域为空：请在框架中勾选需要精简 UI 的应用")
    } else if (fw.error.isNotEmpty()) {
        issues.add(fw.error)
    }
    val hint = if (booting) "正在读取框架状态…" else issues.joinToString("；")

    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(12.dp, shape, clip = false, ambientColor = C.green.copy(alpha = .10f), spotColor = Color(0x1F000000))
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFE1F8EC), Color(0xE6FFFFFF), Color(0xCCFFFFFF)),
                    start = Offset.Zero, end = Offset(1400f, 1100f),
                )
            )
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0x22FFFFFF)), start = Offset.Zero, end = Offset.Infinite),
                shape,
            )
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(statusColor.copy(alpha = .12f))
                    .border(1.dp, statusColor.copy(alpha = .26f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (booting) Icons.Filled.Refresh else if (active) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    null, tint = statusColor, modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(status, style = bold(30f).copy(color = statusColor))
                    Spacer(Modifier.width(8.dp))
                    if (active) Pill("运行中", C.green) else if (!booting) Pill("需处理", statusColor)
                }
                Text(
                    if (connected) "${fw.name} ${fw.version} · API ${fw.api}" else if (fw.live) "未连接框架" else "框架缓存 · 未连接",
                    style = regular(10.5f).copy(color = C.textDim),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x99FFFFFF))
                .border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(18.dp))
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Metric("${fw.scope.size}", "作用域", Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(30.dp).background(C.line))
            Metric("${snap.injectedCount()}", "已注入", Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(30.dp).background(C.line))
            Metric("${fw.api}", "API", Modifier.weight(1f))
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AmaceButton(
                "立即生效", modifier = Modifier.weight(1f), icon = Icons.Filled.PlayArrow,
                busy = vm.busy, onClick = { vm.runAction("restart_scope") },
            )
            AmaceButton(
                "重启 SystemUI", modifier = Modifier.weight(1f), icon = Icons.Filled.Refresh,
                filled = false, onClick = { vm.runAction("restart_systemui") },
            )
        }
        if (noRoot) {
            Spacer(Modifier.height(10.dp))
            AmaceButton(
                if (rootRevoked) "重新授权 ROOT" else "授权 ROOT",
                modifier = Modifier.fillMaxWidth(), icon = Icons.Filled.Lock,
                filled = false, busy = vm.busy, onClick = { vm.runAction("root_check") },
            )
        }
        if (hint.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                hint,
                style = regular(9.5f).copy(
                    color = if (error || noRoot || !fw.connected) C.red.copy(alpha = .9f) else C.textFaint
                ),
            )
        }
    }
}

@Composable
private fun DeviceCard(vm: AmaceVm) {
    val snap = vm.snapshot
    val sys = snap.system
    val fw = snap.framework
    GlassCard(corner = 24.dp, padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("设备与框架", style = bold(16f))
            Spacer(Modifier.weight(1f))
            Pill(
                "SELinux ${sys.selinux}",
                when (sys.selinux) {
                    "Enforcing" -> C.green
                    "Permissive" -> C.amber
                    else -> C.red
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        DeviceRow("系统版本", "Android ${sys.android} · SDK ${sys.sdk}")
        DeviceRow("系统内核", sys.kernel)
        DeviceRow("手机型号", "${sys.model} · ${sys.brand}")
        DeviceRow("处理器", sys.cpu)
        DeviceRow("手机指纹", if (sys.fingerprint.length > 46) sys.fingerprint.take(45) + "…" else sys.fingerprint)
        DeviceRow("安全补丁", sys.securityPatch)
        DeviceRow("架构", sys.abi)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
        Spacer(Modifier.height(8.dp))
        DeviceRow("软件版本", "Amace ${snap.version} · Compose 构建")
        DeviceRow("框架 API", "${snap.apiTarget}")
        DeviceRow("使用框架", if (fw.connected) "${fw.name} ${fw.version} · API ${fw.api}" else "未连接")
        DeviceRow("UI 构成", "Kotlin · Jetpack Compose · 磨砂玻璃")
    }
}

@Composable
private fun DeviceRow(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = regular(9.5f).copy(color = C.textFaint), modifier = Modifier.width(76.dp))
        Text(
            value.ifEmpty { "—" }, style = mono(9.2f, C.textDim),
            modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeScreen(vm: AmaceVm, onSettings: () -> Unit, onAbout: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { BrandHeader(vm, onSettings, onAbout) }
        item { HeroCard(vm) }
        item { DeviceCard(vm) }
    }
}

// ------------------------------------------------------------------ apps

@Composable
private fun KeyValue(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = regular(9.5f).copy(color = C.textFaint), modifier = Modifier.width(52.dp))
        Text(
            value.ifEmpty { "—" }, style = regular(9.5f).copy(color = C.textDim),
            modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppCard(vm: AmaceVm, app: AppDetail) {
    val icon = remember(app.icon) { decodeIconBitmap(app.icon) }
    val ruleCount = vm.rules[app.packageName]?.size ?: 0
    GlassCard(corner = 22.dp, padding = 16.dp, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIconView(icon, app.label, 46.dp, 14.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, style = bold(15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(app.packageName, style = mono(9f, C.textFaint), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when {
                app.injected -> Pill("已注入", C.green)
                app.installed -> Pill("待启动", C.amber)
                else -> Pill("未安装", C.red)
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                KeyValue("版本", app.version)
                KeyValue("加固状态", app.packer.ifEmpty { "未加固" })
                KeyValue("目标SDK", "${app.targetSdk}")
                KeyValue("安装时间", fmtDate(app.installedAt))
            }
            Column(Modifier.weight(1f)) {
                KeyValue("软件大小", fmtSize(app.size))
                KeyValue("UID", "${app.uid}")
                KeyValue("最低SDK", "${app.minSdk}")
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("$ruleCount 条规则", if (ruleCount > 0) C.green else C.textFaint)
            Spacer(Modifier.weight(1f))
            AmaceButton(
                "打开应用", height = 42.dp, icon = Icons.Filled.PlayArrow,
                busy = vm.busy, onClick = { vm.openApp(app.packageName) },
            )
        }
    }
}

@Composable
private fun EmptyCard(title: String, subtitle: String) {
    GlassCard(corner = 22.dp, padding = 22.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = medium(13f))
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = regular(9.5f).copy(color = C.textFaint))
        }
    }
}

@Composable
private fun AppsScreen(vm: AmaceVm) {
    val showSystem = vm.config.showSystemApps
    val visible = remember(vm.apps, showSystem) { vm.apps.filter { showSystem || !it.system } }
    val injected = visible.count { it.injected }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                "应用", "仅显示框架作用域中的应用",
                trailing = { RoundIconButton(Icons.Filled.Refresh, { vm.refresh() }, busy = vm.refreshing) },
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("${visible.size}", "显示应用", C.blue, Modifier.weight(1f))
                StatTile("$injected", "已注入", C.green, Modifier.weight(1f))
                StatTile("${visible.size - injected}", "待启动", C.amber, Modifier.weight(1f))
            }
        }
        items(visible, key = { it.packageName }) { app -> AppCard(vm, app) }
        if (visible.isEmpty()) {
            item { EmptyCard("作用域内还没有应用", "请在 Vector / LSPosed 中勾选需要精简 UI 的应用") }
        }
    }
}

// ------------------------------------------------------------------ rules + details (merged)

@Composable
private fun KV(ctx: Context, vm: AmaceVm, key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = regular(9f).copy(color = C.textFaint), modifier = Modifier.width(58.dp))
        Text(
            value.ifEmpty { "—" }, style = regular(9.5f).copy(color = C.textDim),
            modifier = Modifier.weight(1f), maxLines = 5, overflow = TextOverflow.Ellipsis,
        )
        if (value.isNotEmpty() && value != "—") {
            CopyChip { if (copyToClipboard(ctx, value)) vm.tip("已复制：${value.take(26)}") }
        }
    }
}

@Composable
private fun MiniSection(ctx: Context, vm: AmaceVm, title: String, copyText: String) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = medium(9.5f).copy(color = C.green))
        if (copyText.isNotEmpty()) {
            CopyChip { if (copyToClipboard(ctx, copyText)) vm.tip("已复制：${copyText.take(26)}") }
        }
    }
}

@Composable
private fun RuleCard(vm: AmaceVm, rule: Rule, hit: RuleHit?) {
    val ctx = LocalContext.current
    var expanded by remember(rule.id) { mutableStateOf(false) }
    val lastAt = hit?.last ?: 0L
    val lastAct = if (hit == null || hit.act.isEmpty()) rule.activity else hit.act

    GlassCard(
        corner = 20.dp,
        padding = 14.dp,
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(220)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(if (rule.enabled) C.green else C.textFaint, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(
                rule.headline, style = medium(13f),
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            Pill(if (rule.enabled) "已启用" else "已停用", if (rule.enabled) C.green else C.textFaint)
            Spacer(Modifier.width(4.dp))
            Pill(rule.modeLabel, C.amber)
        }
        Spacer(Modifier.height(8.dp))
        KV(ctx, vm, "调用次数", if (hit == null) "0（暂无命中）" else "${hit.count} 次")
        KV(ctx, vm, "最近命中", if (lastAt == 0L) "—" else fmtTime(lastAt))
        KV(ctx, vm, "最近页面", shortAct(lastAct))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassToggle(rule.enabled, onChange = { vm.toggleRule(rule, it) })
            Spacer(Modifier.width(8.dp))
            Text(if (rule.enabled) "启用" else "停用", style = regular(9f).copy(color = C.textDim))
            Spacer(Modifier.weight(1f))
            CopyChip { if (copyToClipboard(ctx, ruleCopyText(rule, hit))) vm.tip("已复制整条规则") }
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { vm.deleteRule(rule) }
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) { Text("删除", style = regular(8f).copy(color = C.red)) }
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x0D000000))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (expanded) "收起" else "展开详情", style = medium(9f).copy(color = C.green))
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        null, tint = C.green, modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
            Spacer(Modifier.height(6.dp))
            KV(ctx, vm, "关联页面", rule.activity)
            KV(ctx, vm, "控件", rule.className)
            if (rule.viewId.isNotEmpty()) KV(ctx, vm, "view id", rule.viewId)
            KV(ctx, vm, "来源", rule.source)

            if (rule.manifest.isNotEmpty()) {
                MiniSection(ctx, vm, "AndroidManifest.xml", rule.manifest)
                val shapeM = RoundedCornerShape(10.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shapeM)
                        .background(Color(0x0D000000))
                        .border(1.dp, Color(0x0F000000), shapeM)
                        .padding(9.dp)
                ) {
                    rule.manifest.split('\n').forEach { line ->
                        Text(line, style = mono(7.6f, C.textDim), modifier = Modifier.padding(vertical = 0.5.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (rule.intent.isNotEmpty()) {
                MiniSection(ctx, vm, "调用内容", rule.intent)
                val shapeI = RoundedCornerShape(10.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shapeI)
                        .background(Color(0x0D000000))
                        .border(1.dp, Color(0x0F000000), shapeI)
                        .padding(9.dp)
                ) {
                    rule.intent.split('\n').forEach { line ->
                        Text(line, style = mono(8f, C.textDim), modifier = Modifier.padding(vertical = 0.5.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            val xmlCopy = (listOf(rule.viewId).filter { it.isNotEmpty() } + rule.xmlFiles).joinToString("\n")
            MiniSection(ctx, vm, "布局id", xmlCopy)
            if (rule.viewId.isNotEmpty()) KV(ctx, vm, "id", rule.viewId)
            if (rule.xmlFiles.isEmpty()) {
                Text("—", style = regular(9f).copy(color = C.textFaint))
            } else {
                rule.xmlFiles.forEach { file ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 1.5.dp), verticalAlignment = Alignment.Top) {
                        Text("XML布局", style = regular(8.5f).copy(color = C.textFaint), modifier = Modifier.width(58.dp))
                        Text(file, style = mono(9f, C.textDim), modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        CopyChip { if (copyToClipboard(ctx, file)) vm.tip("已复制：$file") }
                    }
                }
            }

            val dexCopy = rule.dexEntries.joinToString("\n") { if (it.cls.isEmpty()) it.dex else "${it.dex} → ${it.cls}" }
            MiniSection(ctx, vm, "dex调用", dexCopy)
            if (rule.dexEntries.isEmpty()) {
                Text("—", style = regular(9f).copy(color = C.textFaint))
            } else {
                rule.dexEntries.forEach { e ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 1.5.dp), verticalAlignment = Alignment.Top) {
                        Text("dex引用", style = regular(8.5f).copy(color = C.textFaint), modifier = Modifier.width(58.dp))
                        Text(e.dex, style = mono(9f, C.textDim), modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        CopyChip { if (copyToClipboard(ctx, e.dex)) vm.tip("已复制：${e.dex}") }
                    }
                    if (e.cls.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 58.dp, top = 1.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text("→ ", style = mono(8.5f, C.textFaint))
                            Text(e.cls, style = mono(8.2f, C.textFaint), modifier = Modifier.weight(1f), maxLines = 4, overflow = TextOverflow.Ellipsis)
                            CopyChip { if (copyToClipboard(ctx, e.cls)) vm.tip("已复制：${e.cls.take(26)}") }
                        }
                    }
                }
            }
            if (rule.apk.isNotEmpty()) KV(ctx, vm, "APK", rule.apk)

            if (rule.viewInfo.isNotEmpty()) {
                val viCopy = rule.viewInfo.joinToString("\n") { "${it.first}: ${it.second}" }
                MiniSection(ctx, vm, "View 查看", viCopy)
                rule.viewInfo.forEach { (k, v) -> KV(ctx, vm, k, v) }
            }

            if (rule.callStack.isNotEmpty()) {
                MiniSection(ctx, vm, "调用堆栈", rule.callStack)
                val shape = RoundedCornerShape(10.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(Color(0x0D000000))
                        .border(1.dp, Color(0x0F000000), shape)
                        .padding(9.dp)
                ) {
                    val lines = rule.callStack.split('\n').filter { it.isNotBlank() }
                    lines.forEachIndexed { i, line ->
                        Text("${i + 1}. $line", style = mono(7.8f, C.textDim), modifier = Modifier.padding(vertical = 1.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RulesScreen(vm: AmaceVm) {
    val groups = vm.rules
    val packages = remember(groups) { groups.keys.filter { (groups[it] ?: emptyList()).isNotEmpty() }.sorted() }
    val total = groups.values.sumOf { it.size }
    val hitsTotal = vm.hits.values.sumOf { m -> m.values.sumOf { it.count } }
    val called = vm.hits.values.sumOf { m -> m.values.count { it.count > 0 } }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                "规则与详情", "规则管理 · 调用统计 · 布局详情 · 点按复制",
                trailing = { RoundIconButton(Icons.Filled.Refresh, { vm.refreshRules() }, busy = vm.refreshingRules) },
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("$total", "全部规则", C.blue, Modifier.weight(1f))
                StatTile("$hitsTotal", "累计命中", C.green, Modifier.weight(1f))
                StatTile("$called", "有调用的规则", C.amber, Modifier.weight(1f))
            }
        }
        if (packages.isEmpty()) {
            item { EmptyCard("还没有规则", "在目标 App 里点悬浮球，点按页面控件即可隐藏 / 移除布局") }
        }
        packages.forEach { pkg ->
            val app = vm.apps.firstOrNull { it.packageName == pkg }
            val list = groups[pkg] ?: emptyList()
            item(key = "h_$pkg") {
                val icon = remember(app?.icon) { decodeIconBitmap(app?.icon ?: "") }
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIconView(icon, app?.label ?: pkg, 26.dp, 8.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${app?.label ?: pkg} · $pkg", style = medium(10f).copy(color = C.textDim),
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("${list.size} 条", style = regular(8.5f).copy(color = C.textFaint))
                }
            }
            items(list, key = { "${pkg}_${it.id}" }) { rule ->
                RuleCard(vm, rule, vm.hits[pkg]?.get(rule.id))
            }
        }
    }
}

// ------------------------------------------------------------------ settings

@Composable
private fun ToggleTile(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    GlassCard(corner = 18.dp, padding = 13.dp, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = medium(13f))
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = regular(9.5f).copy(color = C.textFaint), maxLines = 3)
            }
            Spacer(Modifier.width(10.dp))
            GlassToggle(checked, onChange)
        }
    }
}

@Composable
private fun LinkTile(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    GlassCard(corner = 18.dp, padding = 13.dp, modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(C.iconBg),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = C.textDim, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = medium(13f))
                Text(subtitle, style = regular(9.5f).copy(color = C.textFaint))
            }
            Icon(Icons.Filled.KeyboardArrowRight, null, tint = C.textFaint, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ModuleCard(vm: AmaceVm) {
    val master = vm.config.master
    GlassCard(corner = 22.dp, padding = 15.dp, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(C.green.copy(alpha = .12f))
                    .border(1.dp, C.green.copy(alpha = .22f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.CheckCircle, null, tint = C.green, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Amace 模块", style = bold(15f))
                Text("总开关 · 关闭后不隐藏/移除任何布局", style = regular(9.5f).copy(color = C.textFaint))
            }
            GlassToggle(master, { v -> vm.updateConfig { it.copy(master = v) } })
        }
    }
}

@Composable
private fun RiskCard() {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(C.amber.copy(alpha = .09f))
            .border(1.dp, C.amber.copy(alpha = .26f), shape)
            .padding(13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Filled.Warning, null, tint = C.amber, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(9.dp))
        Text(
            "风险提示：以下功能依赖第三方框架内部 API 或系统能力，App 升级后大概率失效，可能引发目标应用闪退、卡死，请谨慎开启！",
            style = regular(9.5f).copy(color = C.amber.copy(alpha = .95f)),
        )
    }
}

@Composable
private fun A11yCard(vm: AmaceVm) {
    GlassCard(corner = 18.dp, padding = 14.dp, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(C.iconBg),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Search, null, tint = C.textDim, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text("无障碍服务", style = medium(13f))
                Text(
                    if (vm.a11y) "已开启：可捕获 Compose / WebView / Flutter 等自绘页面节点"
                    else "未开启：Compose / WebView / Flutter 等自绘页面无法捕获",
                    style = regular(9.5f).copy(color = if (vm.a11y) C.green else C.textFaint),
                )
            }
            Spacer(Modifier.width(8.dp))
            AmaceButton(
                if (vm.a11y) "已开启" else "去开启", height = 38.dp,
                filled = !vm.a11y,
                onClick = { vm.runAction("open_a11y_settings") },
            )
        }
    }
}

@Composable
private fun SettingsScreen(vm: AmaceVm, onBack: () -> Unit, onLogs: () -> Unit, onAbout: () -> Unit) {
    val cfg = vm.config
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader("设置", "功能开关 · 免重启 · 诊断", onBack = onBack) }
        item { Spacer(Modifier.height(2.dp)); ModuleCard(vm) }
        item { SectionTitle("功能模块", "即时写入") }
        item {
            ToggleTile("前台记录", "记录注入进程与 Activity", cfg.activityLog) { v ->
                vm.updateConfig { it.copy(activityLog = v) }
            }
        }
        item { SectionTitle("应用显示") }
        item {
            ToggleTile("显示系统应用", "默认排除 Settings 等系统应用", cfg.showSystemApps) { v ->
                vm.updateConfig { it.copy(showSystemApps = v) }
            }
        }
        item {
            ToggleTile("隐藏底栏文字", "默认开启；隐藏后只显示图标，图标会稍微放大", cfg.navHideLabels) { v ->
                vm.updateConfig { it.copy(navHideLabels = v) }
            }
        }
        item {
            ToggleTile("显示悬浮球", "关闭后目标应用内不再显示悬浮球；隐藏后可在通知栏恢复", cfg.showBall) { v ->
                vm.setShowBall(v)
            }
        }
        item { SectionTitle("实验渲染框架解析", "默认关闭") }
        item { RiskCard() }
        item {
            ToggleTile(
                "解析 Compose 语义节点",
                "捕获 AndroidComposeView 内部语义控件；仅语义标记元素可捕获，整块隐藏",
                cfg.enableComposeParser,
            ) { v -> vm.updateConfig { it.copy(enableComposeParser = v) } }
        }
        item {
            ToggleTile(
                "解析 WebView DOM 节点",
                "注入 JS 抓取网页元素；受网页安全策略限制，部分页面无效",
                cfg.enableWebParser,
            ) { v -> vm.updateConfig { it.copy(enableWebParser = v) } }
        }
        item {
            ToggleTile(
                "解析 Flutter 语义节点",
                "需要开启系统无障碍权限；无法单独隐藏 Flutter 内部控件，降级整块隐藏",
                cfg.enableFlutterParser,
            ) { v -> vm.updateConfig { it.copy(enableFlutterParser = v) } }
        }
        item {
            ToggleTile(
                "识别 Surface 画布容器",
                "识别自研渲染画布，仅支持整块隐藏，不能细分内部内容",
                cfg.enableSurfaceParser,
            ) { v -> vm.updateConfig { it.copy(enableSurfaceParser = v) } }
        }
        item { SectionTitle("捕获能力", "读取布局结构") }
        item { A11yCard(vm) }
        item { SectionTitle("免重启操作") }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                AmaceButton(
                    "立即生效", modifier = Modifier.weight(1f), icon = Icons.Filled.PlayArrow,
                    busy = vm.busy, onClick = { vm.runAction("restart_scope") },
                )
                AmaceButton(
                    "重启 SystemUI", modifier = Modifier.weight(1f), icon = Icons.Filled.Refresh,
                    filled = false, onClick = { vm.runAction("restart_systemui") },
                )
            }
        }
        item { SectionTitle("诊断") }
        item {
            LinkTile(Icons.Filled.List, "运行日志", "${vm.logs.size} 行", onLogs)
        }
        item {
            LinkTile(Icons.Filled.Info, "关于 Amace", "v${vm.snapshot.version} · API ${vm.snapshot.apiTarget}", onAbout)
        }
        item {
            Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
                Text("Amace · Jetpack Compose · Kotlin UI", style = mono(8f, C.textFaint))
            }
        }
    }
}

// ------------------------------------------------------------------ logs

@Composable
private fun LogsScreen(vm: AmaceVm, onBack: () -> Unit) {
    val entries = remember(vm.logs) { vm.logs.takeLast(400).reversed() }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            ScreenHeader(
                "运行日志", "${vm.logs.size} 行 · 结构化 · 异步写入", onBack = onBack,
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        RoundIconButton(Icons.Filled.Refresh, { vm.loadLogs() })
                        RoundIconButton(Icons.Filled.Delete, { vm.clearLogs() }, tint = C.red)
                    }
                },
            )
        }
        if (entries.isEmpty()) {
            item { EmptyCard("暂无日志", "操作后这里会出现结构化运行日志") }
        }
        itemsIndexed(entries) { index, e ->
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(fmtClock(e.ts), style = mono(7.5f, C.textFaint), modifier = Modifier.width(50.dp))
                    Box(Modifier.padding(top = 5.dp).size(5.dp).background(levelColor(e.lvl), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        if (e.tag.isNotEmpty() || e.op.isNotEmpty()) {
                            Text(
                                listOf(e.tag, e.op).filter { it.isNotEmpty() }.joinToString(" · "),
                                style = medium(8f).copy(color = levelColor(e.lvl)),
                            )
                        }
                        Text(
                            if (e.msg.isNotEmpty()) e.msg else e.raw,
                            style = mono(8f, C.textDim),
                        )
                        if (e.pkg.isNotEmpty() || e.act.isNotEmpty()) {
                            Text(
                                listOf(e.pkg, e.act).filter { it.isNotEmpty() }.joinToString(" · "),
                                style = mono(7.2f, C.textFaint), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x0A000000)))
            }
        }
    }
}

// ------------------------------------------------------------------ about

@Composable
private fun AboutRow(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = regular(9.5f).copy(color = C.textFaint), modifier = Modifier.width(76.dp))
        Text(value, style = mono(9.2f, C.textDim), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AboutScreen(vm: AmaceVm, onBack: () -> Unit) {
    val snap = vm.snapshot
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("关于", "Amace Android · 布局精简", onBack = onBack) }
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(78.dp)
                        .shadow(14.dp, RoundedCornerShape(26.dp), clip = false, ambientColor = C.green.copy(alpha = .45f), spotColor = C.green.copy(alpha = .45f))
                        .clip(RoundedCornerShape(26.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF2FD37A), Color(0xFF07B558)), start = Offset.Zero, end = Offset.Infinite)),
                    contentAlignment = Alignment.Center,
                ) { Text("A", style = bold(42f).copy(color = Color.White)) }
                Spacer(Modifier.height(12.dp))
                Text("Amace Android", style = bold(26f))
                Text("v${snap.version} · API ${snap.apiTarget}", style = mono(9f, C.textFaint))
            }
        }
        item {
            GlassCard(corner = 22.dp, padding = 14.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AmaceButton(
                            "GitHub", modifier = Modifier.weight(1f), height = 42.dp,
                            onClick = { vm.runAction("open_url", "https://github.com/azm12345678/Amace") },
                        )
                        AmaceButton(
                            "Telegram", modifier = Modifier.weight(1f), height = 42.dp, filled = false,
                            onClick = { vm.runAction("open_group", "tg") },
                        )
                    }
                    AmaceButton(
                        "QQ 群 282892957", modifier = Modifier.fillMaxWidth(), height = 42.dp, filled = false,
                        onClick = { vm.runAction("open_group", "qq") },
                    )
                }
            }
        }
        item {
            GlassCard(corner = 22.dp, padding = 16.dp, modifier = Modifier.fillMaxWidth()) {
                AboutRow("包名", snap.packageName)
                AboutRow("版本", snap.version)
                AboutRow("Xposed API", "${snap.apiTarget}")
                AboutRow("框架", if (snap.framework.connected) "${snap.framework.name} ${snap.framework.version}" else "未连接")
                AboutRow("作用域", "${snap.framework.scope.size} 个应用")
                AboutRow("UI", "Kotlin · Jetpack Compose · 磨砂玻璃")
            }
        }
        item {
            GlassCard(corner = 22.dp, padding = 16.dp, modifier = Modifier.fillMaxWidth()) {
                AboutRow("TG 群", "https://t.me/+mPwqvJWYOStlNGNl")
                AboutRow("QQ 群", "282892957")
            }
        }
        item {
            Text(
                "Amace 只应在自有设备上使用。布局精简会改变第三方应用行为，请自行评估风险。遇到问题或想交流使用技巧，欢迎加入 TG 群或 QQ 群反馈。",
                style = regular(9f).copy(color = C.textFaint),
            )
        }
    }
}
