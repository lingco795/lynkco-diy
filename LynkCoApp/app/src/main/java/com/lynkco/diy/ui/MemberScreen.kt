package com.lynkco.diy.ui

import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.lynkco.diy.data.AutoSignPrefs
import com.lynkco.diy.data.AutoSignRunner
import com.lynkco.diy.data.AutoSignScheduler
import com.lynkco.diy.data.MemberData
import com.lynkco.diy.data.MemberRepository
import com.lynkco.diy.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val GreenInk = Color(0xFF06140E)

@Composable
private fun MemberCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CardBg).padding(16.dp),
        content = content,
    )
}

@Composable
private fun MemberBanner(text: String, isError: Boolean) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (isError) Color(0xFF3A1717) else Color(0xFF143326))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(text, color = if (isError) Color(0xFFFF9E9E) else Green, fontSize = 12.sp)
    }
}

@Composable
private fun HeroCard(d: MemberData) {
    MemberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (d.mobileMasked.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(d.mobileMasked, color = TextDim, fontSize = 11.sp)
            }
            Spacer(Modifier.weight(1f))
            if (d.levelName.isNotEmpty()) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Green.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("会员 ${d.levelName}", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Co 积分", color = TextDim, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${d.point}", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Light)
                    Spacer(Modifier.width(4.dp))
                    Text("分", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 6.dp)) {
                Text("能量体", color = TextDim, fontSize = 11.sp)
                Text("${d.growth}", color = Green, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            buildString {
                append("累计获得 ${d.incomePoint}")
                if (d.expirePoint > 0) {
                    append(" · 即将过期 ${d.expirePoint}")
                    if (d.expireDate.isNotEmpty()) append("（${d.expireDate.take(10)}）")
                }
            },
            color = TextDim, fontSize = 11.sp,
        )
    }
}

@Composable
private fun SignCard(d: MemberData, signing: Boolean, autoRunning: Boolean, autoPhase: String, onSignIn: () -> Unit) {
    MemberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("每日签到 · 自动", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        append("连续签到 ${d.continueDays} 天")
                        if (d.signCardNumber > 0) append(" · 补签卡 ${d.signCardNumber} 张")
                        append(" · 每天自动完成")
                    },
                    color = TextDim, fontSize = 12.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        d.signedToday -> "今日${if (d.today.isNotEmpty()) "（${d.today}）" else ""}已自动签到"
                        autoRunning -> autoPhase.ifEmpty { "自动签到中…" }
                        else -> "今日${if (d.today.isNotEmpty()) "（${d.today}）" else ""}还未签到"
                    },
                    color = if (d.signedToday) Green else Warn, fontSize = 12.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            when {
                d.signedToday -> Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Green.copy(alpha = 0.16f))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text("已签到 ✓", color = Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                signing || autoRunning -> CircularProgressIndicator(Modifier.size(24.dp), color = Green, strokeWidth = 2.5.dp)
                else -> Button(
                    onClick = onSignIn,
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = GreenInk),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
                ) {
                    Text("立即签到", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ShareCard(d: MemberData, sharing: Boolean, autoRunning: Boolean, autoPhase: String, onShare: () -> Unit) {
    MemberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("分享热爱 · 自动", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("每天自动分享一篇探索文章，奖励能量体 +2 · Co 积分 +5", color = TextDim, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        d.shareDone -> "今日已完成 ✓"
                        autoRunning -> autoPhase.ifEmpty { "自动分享中…" }
                        else -> "今日未完成"
                    },
                    color = if (d.shareDone) Green else Warn, fontSize = 12.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            when {
                d.shareDone -> Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Green.copy(alpha = 0.16f))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text("已分享 ✓", color = Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                sharing || autoRunning -> CircularProgressIndicator(Modifier.size(24.dp), color = Green, strokeWidth = 2.5.dp)
                else -> Button(
                    onClick = onShare,
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = GreenInk),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
                ) {
                    Text("一键分享", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SignCalendarCard(d: MemberData) {
    MemberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("签到日历", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text(d.monthLabel, color = TextDim, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text("本月已签 ${d.monthSignedCount} 天", color = Green, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { w ->
                Text(w, color = TextDim, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(6.dp))
        val todayDay = d.today.takeLast(2).toIntOrNull() ?: -1
        // 周一为一周第一天：Calendar.DAY_OF_WEEK 周日=1…周六=7 → (dow + 5) % 7
        val firstDay = Calendar.getInstance().apply { set(d.year, d.month - 1, 1) }
        val offset = (firstDay.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val daysInMonth = firstDay.getActualMaximum(Calendar.DAY_OF_MONTH)
        val cells = ArrayList<Int?>()
        repeat(offset) { cells.add(null) }
        for (day in 1..daysInMonth) cells.add(day)
        while (cells.size % 7 != 0) cells.add(null)
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                week.forEach { day ->
                    Box(Modifier.weight(1f).height(40.dp), contentAlignment = Alignment.Center) {
                        if (day != null) {
                            val signed = d.calendar[day] == true
                            val isToday = day == todayDay
                            val isFuture = todayDay > 0 && day > todayDay
                            Box(
                                Modifier.size(32.dp).clip(CircleShape)
                                    .background(
                                        when {
                                            signed -> Green
                                            isToday -> Color.Transparent
                                            else -> CardBg2.copy(alpha = if (isFuture) 0.35f else 0.95f)
                                        }
                                    )
                                    .then(if (isToday && !signed) Modifier.border(1.dp, Green, CircleShape) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$day",
                                    color = when {
                                        signed -> GreenInk
                                        isToday -> Green
                                        isFuture -> Color(0xFF4A4F57)
                                        else -> TextDim
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = if (signed || isToday) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MilestonesCard(d: MemberData) {
    MemberCard {
        Text("签到里程碑", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        d.milestones.forEachIndexed { i, m ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF222222)))
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, color = Color(0xFFDDDDDD), fontSize = 12.sp)
                    Spacer(Modifier.height(2.dp))
                    // 实测 taskProcess 为「还差天数」（签到后 1→0 / 19→18 / 69→68 / 359→358）
                    Text(
                        if (m.process <= 0) "已达成 ✓" else "还差 ${m.process} 天",
                        color = if (m.process <= 0) Green else TextDim, fontSize = 10.sp,
                    )
                }
                if (m.reward.isNotEmpty()) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(CardBg2)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(m.reward, color = Green, fontSize = 11.sp)
                    }
                }
            }
        }
        if (d.signCardNumber > 0) {
            Spacer(Modifier.height(4.dp))
            Text("当前有 ${d.signCardNumber} 张补签卡（补签请前往官方 App 使用）", color = TextDim, fontSize = 11.sp)
        }
    }
}

@Composable
private fun AssetsCard(d: MemberData) {
    MemberCard {
        Text("积分与资产", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        val rows = listOf(
            "Co 积分余额" to "${d.point} 分",
            "即将过期积分" to if (d.expirePoint > 0)
                "${d.expirePoint} 分" + (if (d.expireDate.isNotEmpty()) " · ${d.expireDate.take(10)}" else "") else "无",
            "累计获得" to "${d.incomePoint} 分",
            "能量体" to "${d.growth}" + (if (d.levelName.isNotEmpty()) " · ${d.levelName}" else ""),
            "优惠券" to "${d.couponCount} 张",
            "勋章" to "${d.medalCount} 枚",
        )
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(k, color = TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(v, color = Color.White, fontSize = 12.sp)
            }
        }
    }
}

/** 自动签到总开关 + 每天开始时间 + 当前状态 */
@Composable
private fun AutoControlCard(
    enabled: Boolean,
    hour: Int,
    minute: Int,
    status: String,
    statusColor: Color,
    onToggle: (Boolean) -> Unit,
    onPickTime: () -> Unit,
) {
    MemberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("自动签到 · 总开关", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "每天 ${AutoSignPrefs.timeLabel(hour, minute)} 自动签到 + 分享热爱；成功或失败都会发状态栏通知，失败每 30 分钟重试并通知",
                    color = TextDim, fontSize = 12.sp, lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = GreenInk,
                    checkedTrackColor = Green,
                    uncheckedThumbColor = TextDim,
                    uncheckedTrackColor = CardBg2,
                    uncheckedBorderColor = Color(0xFF3A3D42),
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF242424)))
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onPickTime).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("每天开始时间", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(AutoSignPrefs.timeLabel(hour, minute), color = Green, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("修改 ›", color = TextDim, fontSize = 11.sp)
        }
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(if (enabled) statusColor.copy(alpha = 0.10f) else CardBg2)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(status, color = statusColor, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

private val WheelItemHeight = 46.dp

/** 单列滚轮：上下滑动、松手自动吸附到中间行；选中项高亮放大，其余渐隐 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WheelColumn(
    count: Int,
    initial: Int,
    modifier: Modifier = Modifier,
    onSelected: (Int) -> Unit,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = initial.coerceIn(0, count - 1))
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val itemPx = with(androidx.compose.ui.platform.LocalDensity.current) { WheelItemHeight.toPx() }
    // 中间行对应的数值：首个可见项 + 已滚过行数四舍五入
    val selectedIndex by remember {
        derivedStateOf {
            val idx = state.firstVisibleItemIndex
            val rows = state.firstVisibleItemScrollOffset / itemPx
            (idx + Math.round(rows)).coerceIn(0, count - 1)
        }
    }
    LaunchedEffect(state, count) {
        snapshotFlow { selectedIndex }.distinctUntilChanged().collect(onSelected)
    }
    LazyColumn(
        state = state,
        flingBehavior = fling,
        modifier = modifier.height(WheelItemHeight * 5),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(vertical = WheelItemHeight * 2),
    ) {
        items(count) { index ->
            val selected = index == selectedIndex
            Box(Modifier.height(WheelItemHeight).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = String.format(Locale.US, "%02d", index),
                    color = if (selected) Green else TextDim.copy(alpha = 0.55f),
                    fontSize = if (selected) 26.sp else 17.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

/** 每天开始时间：24 小时制双列滚轮（时 00–23 / 分 00–59），上下滑动自动吸附 */
@Composable
private fun AutoTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    var hour by remember { mutableStateOf(initialHour.coerceIn(0, 23)) }
    var minute by remember { mutableStateOf(initialMinute.coerceIn(0, 59)) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(CardBg).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("每天开始时间", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("上下滑动选择 · 24 小时制", color = TextDim, fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.width(220.dp)) {
                Text("时", color = TextDim, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Text("分", color = TextDim, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.height(WheelItemHeight * 5).width(220.dp)) {
                Row(Modifier.fillMaxSize()) {
                    WheelColumn(24, initialHour, Modifier.weight(1f)) { hour = it }
                    WheelColumn(60, initialMinute, Modifier.weight(1f)) { minute = it }
                }
                // 中间选中行上下两条分隔线
                Box(
                    Modifier.align(Alignment.TopCenter).offset(y = WheelItemHeight * 2)
                        .fillMaxWidth().height(1.dp).background(Color(0xFF2C2C2C)),
                )
                Box(
                    Modifier.align(Alignment.BottomCenter).offset(y = -(WheelItemHeight * 2))
                        .fillMaxWidth().height(1.dp).background(Color(0xFF2C2C2C)),
                )
            }
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Green.copy(alpha = 0.12f))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(
                    "每天 ${AutoSignPrefs.timeLabel(hour, minute)} 执行",
                    color = Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消", color = TextDim) }
                TextButton(onClick = { onConfirm(hour, minute) }) {
                    Text("确定", color = Green, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MemberContent(
    d: MemberData,
    signing: Boolean,
    sharing: Boolean,
    autoRunning: Boolean,
    autoPhase: String,
    error: String?,
    notice: String?,
    onSignIn: () -> Unit,
    onShare: () -> Unit,
) {
    notice?.let { MemberBanner(it, isError = false) }
    if (error != null) MemberBanner("异常：$error", isError = true)
    HeroCard(d)
    SignCard(d, signing, autoRunning, autoPhase, onSignIn)
    ShareCard(d, sharing, autoRunning, autoPhase, onShare)
    SignCalendarCard(d)
    if (d.milestones.isNotEmpty()) MilestonesCard(d)
    AssetsCard(d)
    Text(
        "数据来自领克 UAA · 更新 ${SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(d.fetchedAt))} · 积分与能量体以官方为准",
        color = TextDim, fontSize = 10.sp,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberScreen(
    onOpenLogin: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { MemberRepository(context) }
    val loggedIn = remember { repo.hasLogin() }

    var data by remember { mutableStateOf<MemberData?>(null) }
    var loading by remember { mutableStateOf(loggedIn) }
    var refreshing by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }

    var autoRunning by remember { mutableStateOf(false) }
    var autoPhase by remember { mutableStateOf("") }
    var autoTried by remember { mutableStateOf(false) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    // 自动签到总开关 / 每天开始时间 / 今日执行状态
    var autoEnabled by remember { mutableStateOf(AutoSignPrefs.isEnabled(context)) }
    var autoHour by remember { mutableIntStateOf(AutoSignPrefs.hour(context)) }
    var autoMinute by remember { mutableIntStateOf(AutoSignPrefs.minute(context)) }
    var autoSuccessDate by remember { mutableStateOf(AutoSignPrefs.successDate(context)) }
    var autoFailCount by remember { mutableIntStateOf(AutoSignPrefs.failCount(context)) }
    var showTimePicker by remember { mutableStateOf(false) }

    fun refreshAutoState() {
        autoEnabled = AutoSignPrefs.isEnabled(context)
        autoHour = AutoSignPrefs.hour(context)
        autoMinute = AutoSignPrefs.minute(context)
        autoSuccessDate = AutoSignPrefs.successDate(context)
        autoFailCount = AutoSignPrefs.failCount(context)
    }

    /** 立即跑一轮自动签到/分享（内部按云端状态跳过已完成项，成功/失败都会发状态栏通知） */
    fun runAutoNow() {
        if (autoRunning) return
        autoRunning = true
        autoPhase = "正在自动签到与分享…"
        scope.launch {
            val rr = runCatching {
                AutoSignRunner.runIfNeeded(context) { phase ->
                    mainHandler.post { autoPhase = phase }
                }
            }
            autoRunning = false
            autoPhase = ""
            rr.onSuccess { res ->
                refreshAutoState()
                AutoSignScheduler.sync(context)
                if (res == null) {
                    // 今日已成功，或后台刚尝试过（冷却中）：若已成功则刷新页面数据
                    if (AutoSignPrefs.successDate(context) == AutoSignPrefs.today()) reloadKey++
                    return@onSuccess
                }
                if (res.done) {
                    notice = res.summary
                    error = null
                    if (res.after != null) data = res.after
                    if (res.signedNow || res.sharedNow) reloadKey++
                } else {
                    error = res.summary
                }
            }.onFailure {
                Log.w("LynkMember", "auto task failed: ${it.message}")
                error = it.message ?: "自动签到/分享失败"
            }
            refreshAutoState()
        }
    }

    LaunchedEffect(reloadKey) {
        if (!loggedIn) {
            loading = false
            return@LaunchedEffect
        }
        if (data != null) refreshing = true else loading = true
        val r = runCatching { repo.load() }
        loading = false
        refreshing = false
        r.onSuccess { loaded ->
            data = loaded
            error = null
            refreshAutoState()
            // 首次进入页面：总开关开启且今日未完成 → 自动完成（失败会通知并每 30 分钟重试）
            val notDone = !loaded.signedToday || !loaded.shareDone
            if (!autoTried && AutoSignPrefs.isEnabled(context) && notDone &&
                AutoSignPrefs.successDate(context) != AutoSignPrefs.today()
            ) {
                autoTried = true
                runAutoNow()
            }
        }.onFailure {
            Log.w("LynkMember", "load failed: ${it.message}")
            error = it.message ?: "读取失败"
        }
    }

    fun doSignIn() {
        if (signing) return
        signing = true
        error = null
        notice = null
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { repo.signIn() } }
            signing = false
            r.onSuccess { res ->
                Log.i("LynkMember", "signIn ok: ${res.toString().take(400)}")
                val d = res.optJSONObject("data")
                val parts = ArrayList<String>()
                d?.optString("rewardEnergyNumber").orEmpty().toIntOrNull()?.takeIf { it > 0 }?.let { parts.add("能量体 +$it") }
                d?.optString("rewardPointNumber").orEmpty().toIntOrNull()?.takeIf { it > 0 }?.let { parts.add("Co 积分 +$it") }
                val msg = "签到成功" + if (parts.isEmpty()) "" else "，${parts.joinToString("、")}"
                notice = "$msg；已刷新签到状态与积分"
                onMessage(msg)
                reloadKey++
            }.onFailure {
                Log.w("LynkMember", "signIn failed: ${it.message}")
                error = it.message ?: "签到失败"
                onMessage("签到失败：${it.message}")
            }
        }
    }

    fun doShare() {
        if (sharing || signing) return
        sharing = true
        error = null
        notice = null
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { repo.shareArticle() } }
            r.onSuccess { res ->
                Log.i("LynkShare", "share ok=${res.ok} id=${res.articleId} title=${res.title} msg=${res.message}")
                if (!res.ok) {
                    sharing = false
                    error = "分享失败：${res.message}"
                    onMessage("分享失败：${res.message}")
                    return@onSuccess
                }
                notice = "已分享" + (if (res.title.isNotEmpty()) "《${res.title.take(16)}》" else "文章") + "，等待能量体到账…"
                val before = data
                // 能量体/积分到账有几秒异步延迟（参考项目实测 3~5 秒）
                kotlinx.coroutines.delay(4500)
                val rr = runCatching { withContext(Dispatchers.IO) { repo.load() } }
                sharing = false
                rr.onSuccess { nd ->
                    val dg = nd.growth - (before?.growth ?: nd.growth)
                    val dp = nd.point - (before?.point ?: nd.point)
                    data = nd
                    error = null
                    val parts = ArrayList<String>()
                    if (dg > 0) parts.add("能量体 +$dg")
                    if (dp > 0) parts.add("Co 积分 +$dp")
                    val tail = if (parts.isEmpty()) "（今日可能已分享过，未重复加分）" else "，${parts.joinToString("、")}"
                    notice = "分享热爱完成$tail"
                    onMessage("分享成功$tail")
                }.onFailure {
                    Log.w("LynkShare", "reload after share failed: ${it.message}")
                    notice = "已分享，稍后下拉刷新查看能量体"
                }
            }.onFailure {
                sharing = false
                Log.w("LynkShare", "share failed: ${it.message}")
                error = it.message ?: "分享失败"
                onMessage("分享失败：${it.message}")
            }
        }
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { if (loggedIn && !signing && !sharing) reloadKey++ },
        modifier = Modifier.fillMaxSize().background(Background),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(Background).statusBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("签到与分享", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text("领克 App 账号 · 每日自动签到 · 自动分享热爱 · Co 积分与能量体", color = TextDim, fontSize = 11.sp)
                }
                if (loggedIn && data != null) {
                    TextButton(onClick = { if (!signing) reloadKey++ }, enabled = !refreshing && !signing) {
                        Text(
                            if (refreshing) "刷新中…" else "刷新",
                            color = if (refreshing) TextDim else Green, fontSize = 12.sp,
                        )
                    }
                }
            }

            val d = data
            val todayKey = AutoSignPrefs.today()
            val timeLabel = AutoSignPrefs.timeLabel(autoHour, autoMinute)
            val cloudDone = d?.let { it.signedToday && it.shareDone } == true
            val nowMs = System.currentTimeMillis()
            val targetMs = AutoSignPrefs.todayTargetMillis(autoHour, autoMinute)
            val autoStatus: String
            val autoStatusColor: Color
            when {
                !autoEnabled -> {
                    autoStatus = "已关闭：不会自动执行，也不会发通知；可继续用下方按钮手动签到/分享"
                    autoStatusColor = TextDim
                }
                autoRunning -> {
                    autoStatus = autoPhase.ifEmpty { "正在自动签到与分享…" }
                    autoStatusColor = Green
                }
                !loggedIn -> {
                    autoStatus = "已开启 · 登录后每天 $timeLabel 自动执行，成功或失败都会通知"
                    autoStatusColor = Green
                }
                cloudDone && autoSuccessDate == todayKey -> {
                    autoStatus = "今日已完成 ✓ 成功通知已发送到状态栏"
                    autoStatusColor = Green
                }
                cloudDone -> {
                    autoStatus = "今日签到与分享已完成 ✓ 到点后会自动通知结果"
                    autoStatusColor = Green
                }
                nowMs >= targetMs && autoFailCount > 0 -> {
                    autoStatus = "今日已失败 $autoFailCount 次 · 每 30 分钟自动重试并再次通知，直到成功或关闭开关"
                    autoStatusColor = Warn
                }
                nowMs >= targetMs -> {
                    autoStatus = "今日待执行 · 成功后通知；失败则每 30 分钟重试并再次通知"
                    autoStatusColor = Warn
                }
                else -> {
                    autoStatus = "下次执行：今天 $timeLabel · 无论成功失败都会发状态栏通知"
                    autoStatusColor = Green
                }
            }
            AutoControlCard(
                enabled = autoEnabled,
                hour = autoHour,
                minute = autoMinute,
                status = autoStatus,
                statusColor = autoStatusColor,
                onToggle = { checked ->
                    autoEnabled = checked
                    AutoSignPrefs.setEnabled(context, checked)
                    if (checked) AutoSignPrefs.resetFailure(context)
                    AutoSignScheduler.sync(context)
                    refreshAutoState()
                    onMessage(
                        if (checked) "自动签到已开启：每天 $timeLabel 执行，成功/失败都会通知"
                        else "自动签到已关闭"
                    )
                    // 开启时若今天设定时间已过且还没完成 → 立即补跑一轮
                    if (checked && loggedIn && !cloudDone && nowMs >= targetMs) {
                        autoTried = true
                        runAutoNow()
                    }
                },
                onPickTime = { showTimePicker = true },
            )

            when {
                !loggedIn -> MemberCard {
                    Text("尚未登录", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "签到与 Co 积分读取的是领克 App 账号（UAA），需要先登录一次；登录后凭据只保存在本机并自动续期。",
                        color = TextDim, fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onOpenLogin,
                        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = GreenInk),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("去登录", fontWeight = FontWeight.SemiBold) }
                }

                loading && d == null -> Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(28.dp), color = Green, strokeWidth = 3.dp)
                        Spacer(Modifier.height(12.dp))
                        Text("正在读取签到与积分…", color = TextDim, fontSize = 12.sp)
                    }
                }

                d == null -> {
                    MemberCard {
                        Text("读取失败", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(error ?: "未知错误", color = Color(0xFFFF9E9E), fontSize = 12.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { reloadKey++ },
                                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = GreenInk),
                                modifier = Modifier.weight(1f),
                            ) { Text("重试", fontWeight = FontWeight.SemiBold) }
                            Button(
                                onClick = onOpenLogin,
                                colors = ButtonDefaults.buttonColors(containerColor = CardBg2, contentColor = Color.White),
                                modifier = Modifier.weight(1f),
                            ) { Text("重新登录") }
                        }
                    }
                }

                else -> MemberContent(d, signing, sharing, autoRunning, autoPhase, error, notice, ::doSignIn, ::doShare)
            }
        }
    }

    if (showTimePicker) {
        AutoTimePickerDialog(
            initialHour = autoHour,
            initialMinute = autoMinute,
            onDismiss = { showTimePicker = false },
            onConfirm = { h, m ->
                showTimePicker = false
                autoHour = h
                autoMinute = m
                AutoSignPrefs.setTime(context, h, m)
                AutoSignPrefs.resetFailure(context)
                AutoSignScheduler.sync(context)
                refreshAutoState()
                val label = AutoSignPrefs.timeLabel(h, m)
                onMessage("已设置每天 $label 自动签到与分享")
                val doneNow = data?.let { it.signedToday && it.shareDone } == true
                if (autoEnabled && loggedIn && !doneNow &&
                    System.currentTimeMillis() >= AutoSignPrefs.todayTargetMillis(h, m)
                ) {
                    autoTried = true
                    runAutoNow()
                }
            },
        )
    }
}
