package com.nexus.os

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

private val strategies = listOf("MOMENTUM", "WALLET_CONFIRM", "PULLBACK_RECOVERY", "CASH")

private fun JSONObject.rows(key: String): List<JSONObject> =
    optJSONArray(key)?.let { rows -> List(rows.length()) { rows.getJSONObject(it) } }.orEmpty()

private fun JSONObject.value(key: String): Double? =
    optDouble(key, Double.NaN).takeIf { it.isFinite() }

private fun JSONObject.usd(key: String): String =
    value(key)?.let { String.format(Locale.US, "$%,.2f", it / 100) } ?: "—"

private fun marketLabel(value: String, arabic: Boolean): String {
    val pair = when (value) {
        "STARTING" -> "جلب هوية المجمع" to "Verifying pool identity"
        "STREAMING" -> "بث الصفقات" to "Trade stream"
        "CONNECTING" -> "جارٍ الاتصال" to "Connecting"
        "STOPPING" -> "جارٍ الإيقاف" to "Stopping"
        "STOPPED" -> "متوقف" to "Stopped"
        "RECOVERED" -> "تمت استعادة الجلسة" to "Session recovered"
        "SESSION_EXPIRED" -> "انتهت مهلة الجلسة" to "Session expired"
        "DATA_UNAVAILABLE" -> "بيانات السوق غير متاحة" to "Market data unavailable"
        "GUARDIAN_PAUSED" -> "أوقف Guardian الجلسة" to "Guardian paused the session"
        "STORAGE_UNAVAILABLE", "AUTOTRADE_STORAGE" -> "التخزين غير متاح" to "Storage unavailable"
        "AUTOTRADE_DISABLED" -> "محرك Termux غير مفعّل" to "Termux engine disabled"
        "SHRINE_DEPENDENCY" -> "اعتماد Shrine المحلي مفقود" to "Shrine dependency unavailable"
        "AUTOTRADE_BUSY" -> "المحرك مشغول أو الذاكرة منخفضة" to "Engine busy or memory is low"
        "AUTOTRADE_INVALID" -> "الطلب غير متاح في حالة الجلسة الحالية" to "Action unavailable for this session"
        "AUDIT_INTERVAL" -> "انتظر دقيقة بين فحوص المجمع" to "Wait a minute between pool audits"
        "RECOVERED_SELECTION" -> "استعد الرمز والاستراتيجية للمركز المفتوح" to "Restore the open position's mint and strategy"
        "FUNDING_CONFLICT" -> "تم استخدام مرجع التمويل بمبلغ مختلف" to "This funding reference already has a different amount"
        "REPLAY_UNAVAILABLE" -> "إعادة التشغيل غير متاحة لهذه البيانات" to "Replay unavailable for this recording"
        "MOMENTUM" -> "الزخم" to "Momentum"
        "WALLET_CONFIRM" -> "تأكيد المحافظ" to "Wallet confirmation"
        "PULLBACK_RECOVERY" -> "التعافي بعد التراجع" to "Pullback recovery"
        "CASH" -> "النقد" to "Cash control"
        "DISTRIBUTION" -> "توزيع" to "Distribution"
        "ACCUMULATION" -> "تجميع" to "Accumulation"
        "PULLBACK" -> "تراجع" to "Pullback"
        "RANGE" -> "نطاق عرضي" to "Range"
        "UNKNOWN" -> "غير محدد" to "Unknown"
        "EVIDENCE_UNAVAILABLE" -> "الأدلة غير متاحة" to "Evidence unavailable"
        "WARMUP" -> "جمع بيانات البداية" to "Collecting initial evidence"
        "ENTRIES_PAUSED" -> "الدخول معلّق" to "Entries paused"
        "RISK_LIMIT" -> "حد المخاطر" to "Risk limit"
        "THESIS_UNCONFIRMED" -> "لم تتأكد فرضية الدخول" to "Entry thesis unconfirmed"
        "THESIS_CONFIRMED" -> "تأكدت فرضية الدخول" to "Entry thesis confirmed"
        "THESIS_MONITORING" -> "مراقبة الفرضية" to "Monitoring thesis"
        "RESERVE_DECLINE" -> "تراجع الاحتياطي" to "Reserve decline"
        "DEMAND_WEAKENED" -> "ضعف الطلب" to "Demand weakened"
        "MARKET_RISK" -> "مخاطر السوق" to "Market risk"
        "OWNER_CLOSE" -> "طلب الإغلاق" to "Owner close request"
        "LOSS_LIMIT" -> "حد الخسارة" to "Loss limit"
        "SIGNAL_EXPIRED" -> "انتهت صلاحية الإشارة" to "Signal expired"
        "ENTRY_CAPACITY", "EXIT_CAPACITY" -> "سعة مرصودة غير كافية" to "Insufficient observed capacity"
        "LEDGER_LIMIT" -> "حد المحفظة" to "Ledger limit"
        "BUY", "ENTER" -> "دخول" to "Entry"
        "SELL", "EXIT" -> "خروج" to "Exit"
        "WAIT" -> "انتظار" to "Wait"
        "HOLD" -> "احتفاظ" to "Hold"
        "REJECT" -> "رفض" to "Rejected"
        else -> return value
    }
    return if (arabic) pair.first else pair.second
}

@Composable internal fun AutoTradeWorkspace(
    state: NexusChatState,
    arabic: Boolean,
    initialMint: String,
    openMarket: () -> Unit,
    openResearch: (String) -> Boolean
) {
    var legacy by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!legacy, { legacy = false }, { Text(if (arabic) "التداول الورقي" else "Paper engine") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp))
        FilterChip(legacy, { legacy = true }, { Text(if (arabic) "مراقب GMGN" else "GMGN monitor") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp))
    }
    if (legacy) AutoTradePanel(state, arabic, initialMint, openMarket)
    else LiveAutoTradePanel(state, arabic, initialMint, openMarket, openResearch)
}

@Composable private fun LiveAutoTradePanel(
    state: NexusChatState,
    arabic: Boolean,
    initialMint: String,
    openMarket: () -> Unit,
    openResearch: (String) -> Boolean
) {
    fun tr(a: String, b: String) = if (arabic) a else b
    fun label(value: String) = marketLabel(value, arabic)
    val scope = rememberCoroutineScope()
    val requestLock = remember { Mutex() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var first by remember(initialMint) { mutableStateOf(initialMint) }
    var second by remember { mutableStateOf("") }
    var strategy by remember { mutableStateOf(strategies.first()) }
    var frame by remember { mutableIntStateOf(5) }
    var chartMint by remember { mutableStateOf("") }
    var response by remember(state.token) { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lease by remember { mutableStateOf(false) }
    var confirmStart by remember { mutableStateOf(false) }
    var funds by remember { mutableStateOf("") }
    var fundingId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    val active = response?.optBoolean("active") == true
    val labActive = response?.optJSONObject("lab")?.optBoolean("active") == true
    val enabled = state.connected && foreground && !busy
    val chosen = listOf(first.trim(), second.trim()).filter(String::isNotEmpty)

    suspend fun send(action: String, data: JSONObject): JSONObject = requestLock.withLock {
        marketBridgeRequest(state.token, "market/$action", data)
    }

    fun request(action: String, data: JSONObject = JSONObject()) {
        if (busy || !state.connected) return
        busy = true
        error = ""
        scope.launch {
            try {
                response = send(action, data)
                if (action == "start") lease = foreground
                if (action == "fund") {
                    funds = ""
                    fundingId = UUID.randomUUID().toString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is GmgnFailure) label(e.code) else gmgnMessage(e, arabic)
            } finally {
                busy = false
            }
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) foreground = true
            if (event == Lifecycle.Event.ON_STOP) {
                foreground = false
                if (lease && state.connected) scope.launch {
                    try {
                        send("stop", JSONObject())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The server lease expires if the best-effort stop cannot be sent.
                    }
                }
                lease = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.connected, state.token, foreground, lease, frame, chartMint, labActive) {
        if (!state.connected || !foreground) return@LaunchedEffect
        do {
            try {
                val body = JSONObject().put("frame", frame)
                if (lease) body.put("lease", true)
                if (validSolanaMint(chartMint)) body.put("mint", chartMint)
                val result = send("status", body)
                response = result
                if (lease && !result.optBoolean("active")) lease = false
                delay(if (lease) 1000 else 2000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is GmgnFailure) label(e.code) else gmgnMessage(e, arabic)
                lease = false
                break
            }
        } while (isActive && (lease || labActive || response?.optBoolean("active") == true))
    }

    ModuleHeading("auto", "Nexus AutoTrade", tr("محاكاة ورقية · بيانات Shrine", "Paper simulation · Shrine data"),
        Icons.Outlined.SmartToy)
    if (!state.connected) NexusConnection(false, arabic)
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    val wallet = response?.optJSONObject("wallet")
    val positions = response?.rows("positions").orEmpty()
    val session = response?.optJSONObject("last_session")
    val stream = response?.optString("stream_state")
    NexusGlassCard {
        Text(tr("المحفظة الورقية", "Paper wallet"), style = MaterialTheme.typography.titleMedium)
        Text(wallet?.usd("equity_cents") ?: "—", style = MaterialTheme.typography.headlineLarge)
        Text(tr("السيولة المتاحة ", "Free cash ") + (wallet?.usd("cash_cents") ?: "—"))
        Text(tr("التمويل ", "Funding ") + (wallet?.usd("contributed_cents") ?: "—") +
            tr(" · ربح/خسارة محققة ", " · Realized P&L ") + (wallet?.usd("realized_cents") ?: "—"))
        Text(tr("ربح/خسارة صافية ", "Net P&L ") + (wallet?.usd("pnl_cents") ?: "—") +
            tr(" · أقصى تراجع ", " · Max drawdown ") +
            (wallet?.value("drawdown")?.let { marketNumber(100 * it) + "%" } ?: "—"))
        if (stream != null) Text(label(stream), style = MaterialTheme.typography.labelLarge)
        if (!active && session?.optString("state") == "RECOVERED") Text(label("RECOVERED"))
    }

    NexusGlassCard {
        Text(tr("الرموز والاستراتيجية", "Mints and strategy"), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(first, { first = it.trim().take(44) }, singleLine = true,
            enabled = !active && !busy, label = { Text(tr("عنوان Solana", "Solana mint")) },
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(second, { second = it.trim().take(44) }, singleLine = true,
            enabled = !active && !busy, label = { Text(tr("عنوان ثانٍ اختياري", "Optional second mint")) },
            modifier = Modifier.fillMaxWidth())
        TextButton(onClick = openMarket, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(tr("اختيار من GMGN", "Choose from GMGN"))
        }
        if (!active && positions.isNotEmpty() && session != null) {
            OutlinedButton(onClick = {
                val values = session.optJSONArray("mints") ?: JSONArray()
                first = values.optString(0)
                second = values.optString(1)
                strategy = session.optString("strategy", strategies.first())
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("استعادة الاختيار", "Restore selection")) }
        }
        strategies.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { name ->
                    FilterChip(strategy == name, { strategy = name }, { Text(label(name)) },
                        enabled = !active && !busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
                }
            }
        }
        if (active) {
            val paused = response?.optBoolean("entries_paused") == true
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexusAction(tr("إيقاف", "Stop"), Icons.Outlined.Stop, {
                    lease = false
                    request("stop")
                }, Modifier.weight(1f), enabled)
                OutlinedButton(onClick = { request(if (paused) "resume" else "pause", JSONObject().put("approved", true)) },
                    enabled = enabled && lease, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(if (paused) tr("استئناف الدخول", "Resume entries") else tr("تعليق الدخول", "Pause entries"))
                }
            }
        } else {
            NexusAction(tr("بدء جلسة ورقية", "Start paper session"), Icons.Outlined.PlayArrow,
                { confirmStart = true }, Modifier.fillMaxWidth(),
                enabled && !labActive && validSolanaMint(first.trim()) && chosen.distinct() == chosen &&
                    chosen.all(::validSolanaMint))
        }
        Text(tr("جلسة أمامية حتى 15 دقيقة. افتراض الرسوم 1٪ والانزلاق 0.5٪ لكل جانب.",
            "Foreground session up to 15 minutes. Assumed fee 1% and slippage 0.5% per side."),
            style = MaterialTheme.typography.labelSmall)
    }

    if (confirmStart) AlertDialog(
        onDismissRequest = { confirmStart = false },
        title = { Text(tr("بدء المحاكاة الورقية؟", "Start paper simulation?")) },
        text = { Text(tr("سيقرأ المحرك بيانات السوق للرموز المختارة ويجري محاكاة بأموال افتراضية.",
            "The engine will read market data for the selected mints and simulate trades with virtual funds.")) },
        confirmButton = { TextButton(onClick = {
            confirmStart = false
            request("start", JSONObject().put("approved", true).put("strategy", strategy).put("mints", JSONArray(chosen)))
        }, enabled = enabled) { Text(tr("بدء", "Start")) } },
        dismissButton = { TextButton(onClick = { confirmStart = false }) { Text(tr("إلغاء", "Cancel")) } }
    )

    NexusGlassCard {
        Text(tr("تمويل افتراضي", "Virtual funding"), style = MaterialTheme.typography.titleMedium)
        val amount = funds.toBigDecimalOrNull()?.let {
            runCatching { it.movePointRight(2).longValueExact() }.getOrNull()
        }
        OutlinedTextField(funds, { funds = it.take(12); fundingId = UUID.randomUUID().toString() },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
            label = { Text(tr("المبلغ بالدولار", "Amount in USD")) }, modifier = Modifier.fillMaxWidth())
        NexusAction(tr("إضافة تمويل", "Add funds"), Icons.Outlined.Add, {
            request("fund", JSONObject().put("id", fundingId).put("cents", amount).put("approved", true))
        }, Modifier.fillMaxWidth(), enabled && !active && positions.isEmpty() && amount != null && amount in 1L..100000L, false)
        if (positions.isNotEmpty()) Text(tr("التمويل متاح بعد تسوية المراكز.", "Funding is available once open positions are settled."),
            style = MaterialTheme.typography.labelSmall)
    }

    if (positions.isNotEmpty()) NexusGlassCard {
        Text(tr("المراكز المفتوحة", "Open positions"), style = MaterialTheme.typography.titleMedium)
        positions.forEach { item ->
            val mint = item.getString("mint")
            TechnicalText(mint)
            Text(tr("الكلفة ", "Cost ") + item.usd("cost") + tr(" · سعر الرصد ", " · Mark ") +
                (item.value("mark_usd")?.let { "$" + marketNumber(it) } ?: "—"))
            val closeRequested = item.optBoolean("close_requested")
            OutlinedButton(onClick = { request("close", JSONObject().put("mint", mint).put("approved", true)) },
                enabled = enabled && active && lease && !closeRequested, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (closeRequested) tr("بانتظار رصد صالح", "Waiting for a valid observation") else tr("طلب إغلاق ورقي", "Request paper close"))
            }
        }
    }

    val monitors = response?.rows("monitors").orEmpty()
    if (monitors.isNotEmpty()) NexusGlassCard {
        Text(tr("مراقبة السوق", "Market monitor"), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(1, 5, 15, 30).forEach { seconds ->
                FilterChip(frame == seconds, { frame = seconds }, { Text("${seconds}s") },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp))
            }
        }
        monitors.forEach { row ->
            val mint = row.getString("mint")
            TextButton(onClick = { chartMint = mint }, modifier = Modifier.heightIn(min = 48.dp)) {
                TechnicalText(mint)
            }
            val features = row.getJSONObject("evidence")
            val rpc = row.optJSONObject("rpc")
            val gmgn = row.optJSONObject("gmgn")
            fun metric(objectValue: JSONObject?, key: String) = marketNumber(objectValue?.value(key))
            Text(label(features.optString("regime", "UNKNOWN")) + tr(" · محافظ ", " · Wallets ") +
                features.optInt("wallets") + tr(" · صافي مشترين ", " · Net buyers ") + features.optInt("net_buyers"))
            Text("CVD " + metric(features, "cvd") + " SOL · OBV " + metric(features, "obv") +
                " · VWAP " + metric(features, "vwap") + " SOL")
            Text(tr("احتياطي RPC ", "RPC reserve ") + metric(rpc, "sol_reserve") + " SOL" +
                tr(" · سيولة GMGN ", " · GMGN liquidity ") + metric(gmgn, "liquidity") + " USD")
            if (rpc?.optBoolean("risk") == true) Text(label("RESERVE_DECLINE"), color = MaterialTheme.colorScheme.error)
            val audit = row.optJSONObject("audit")
            val auditing = audit?.optBoolean("running") == true
            OutlinedButton(onClick = { request("audit", JSONObject().put("mint", mint).put("approved", true)) },
                enabled = enabled && lease && row.optBoolean("connected") && !auditing,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (auditing) tr("جارٍ فحص السيولة", "Checking liquidity") else tr("فحص السيولة", "Check liquidity"))
            }
            if (audit != null && !auditing && audit.has("scanned")) {
                Text(tr("عينة RPC نهائية ", "Finalized RPC sample ") + audit.optInt("scanned") +
                    tr(" · إضافات ", " · Adds ") + audit.optInt("deposits") +
                    tr(" · سحوبات ", " · Removes ") + audit.optInt("withdrawals") +
                    tr(" · غير متاح ", " · Unavailable ") + audit.optInt("unavailable"),
                    style = MaterialTheme.typography.labelSmall)
            } else if (audit?.optBoolean("unavailable") == true) {
                Text(tr("عينة السيولة غير متاحة", "Liquidity sample unavailable"))
            }
            row.optJSONObject("chart")?.let { chart ->
                val live = chart.optJSONObject("forming")?.let {
                    SampleCandle(it.getLong("time"), it.getDouble("open"), it.getDouble("high"),
                        it.getDouble("low"), it.getDouble("close"), it.getLong("time"))
                }
                MarketChart(chart, arabic, estimate = live, shrine = true)
            }
        }
    }

    val decisions = response?.rows("decisions").orEmpty()
    val fills = response?.rows("fills").orEmpty()
    if (decisions.isNotEmpty() || fills.isNotEmpty()) NexusGlassCard {
        Text(tr("سجل القرارات والتنفيذ", "Decisions and fills"), style = MaterialTheme.typography.titleMedium)
        decisions.take(6).forEach {
            Text(it.optString("mint").take(7) + " · " + label(it.optString("action")) + " · " + label(it.optString("reason")))
        }
        fills.take(6).forEach {
            Text(it.optString("mint").take(7) + " · " + label(it.optString("side")) +
                " · " + it.usd("cash_delta") + tr(" · صافي ", " · Net ") + it.usd("pnl"))
        }
    }

    val lab = response?.optJSONObject("lab")
    NexusGlassCard {
        Text(tr("مختبر الاستراتيجيات", "Strategy lab"), style = MaterialTheme.typography.titleMedium)
        val source = lab?.optString("session").orEmpty()
        NexusAction(if (labActive) tr("جارٍ الاختبار", "Running replay") else tr("إعادة تشغيل آخر تسجيل", "Replay latest recording"),
            Icons.Outlined.Science, { request("lab", JSONObject().put("approved", true).put("session", source)) },
            Modifier.fillMaxWidth(), enabled && !active && !labActive && source.length in listOf(36, 64), false)
        if (source.isEmpty() || source == "null") Text(tr("سجّل دقيقتين على الأقل للمقارنة الزمنية.",
            "Record at least two minutes for a chronological comparison."), style = MaterialTheme.typography.labelSmall)
        lab?.optString("error")?.takeUnless { it.isBlank() || it == "null" }?.let { Text(label(it)) }
        lab?.optJSONObject("result")?.let { result ->
            Text(tr("اختبار خارج العينة · مقياس عائد SOL الافتراضي", "Held-out test · simulated SOL returns"),
                style = MaterialTheme.typography.labelLarge)
            val heldOut = result.getJSONObject("held_out")
            val metrics = heldOut.getJSONObject("metrics")
            val alternatives = heldOut.getJSONObject("counterfactuals")
            strategies.forEach { name ->
                val metric = metrics.getJSONObject(name)
                val returns = metric.value("net_return_sum")?.times(100)
                Text(label(name) + " · " + metric.optInt("closed") + tr(" مغلقة", " closed") +
                    " · " + marketNumber(returns) + "%")
                alternatives.optJSONObject(name)?.takeIf { name != "CASH" }?.let {
                    Text(tr("صفقات بديلة فقط ", "Alternate-only trades ") + it.optInt("alternate_only_closed") +
                        tr(" · مقارنات مزدوجة ", " · Paired comparisons ") + it.optInt("paired_closed"),
                        style = MaterialTheme.typography.labelSmall)
                }
            }
            heldOut.optJSONObject("rejected_entry_diagnostic")?.let { diagnostic ->
                val sampled = diagnostic.optInt("sampled")
                val evaluated = diagnostic.optJSONObject("outcomes")?.optInt("EVALUATED") ?: 0
                Text(tr("فرص دخول مرفوضة قابلة للتقييم ", "Evaluable rejected entries ") + "$evaluated/$sampled",
                    style = MaterialTheme.typography.labelSmall)
            }
            val brief = lab.optString("codex_brief")
            OutlinedButton(onClick = {
                if (!openResearch(brief)) error = tr("مسودة Codex غير متاحة الآن.", "Codex draft is currently unavailable.")
            }, enabled = brief.isNotBlank() && !active, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(tr("إعداد مسودة بحث لـ Codex", "Draft Codex research"))
            }
        }
    }
}
