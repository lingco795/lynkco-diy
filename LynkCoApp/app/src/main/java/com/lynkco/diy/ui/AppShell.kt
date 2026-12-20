package com.lynkco.diy.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.data.ControlRepository
import com.lynkco.diy.ui.theme.*
import kotlinx.coroutines.launch

/** 底部导航的 5 个主窗口；左右滑动或点底部图标切换 */
enum class MainTab(val label: String) {
    HOME("首页"),
    STATUS("车况"),
    CONTROL("车控"),
    CABIN("座舱"),
    MEMBER("签到"),
}

const val TAB_HOME = 0
const val TAB_STATUS = 1
const val TAB_CONTROL = 2
const val TAB_CABIN = 3
const val TAB_MEMBER = 4

/** 主壳：底部导航 + HorizontalPager（所有窗口左右直接滑动切换）+ 再按一次返回退出 */
@Composable
fun MainShell(
    vm: MainViewModel,
    ui: MainUiState,
    initialTab: Int = TAB_HOME,
    onOpenLogin: () -> Unit,
    onMessage: (String) -> Unit,
    backEnabled: Boolean = true,
) {
    val tabs = MainTab.entries
    val pager = rememberPagerState(
        initialPage = initialTab.coerceIn(0, tabs.lastIndex),
        pageCount = { tabs.size },
    )
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = context as? Activity
    var lastBackAt by remember { mutableLongStateOf(0L) }

    val phaseText = when (val p = ui.phase) {
        is ControlRepository.Phase.Sending -> "正在下发「${p.command.label}」指令…"
        is ControlRepository.Phase.Waiting -> "「${p.command.label}」已发送，等待车辆响应…"
        is ControlRepository.Phase.Verifying -> "「${p.description}」，正在确认车况…"
        null -> null
    }

    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect {
            android.util.Log.i("LynkNav", "page -> $it")
        }
    }

    // 返回键：其他窗口先回首页；首页再按一次退出（2 秒内按两次）
    BackHandler(enabled = backEnabled) {
        if (pager.currentPage != TAB_HOME) {
            scope.launch { pager.animateScrollToPage(TAB_HOME) }
        } else {
            val now = System.currentTimeMillis()
            if (now - lastBackAt <= 2000L) {
                activity?.finish()
            } else {
                lastBackAt = now
                Toast.makeText(context, "再按一次退出", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Background)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            beyondViewportPageCount = tabs.lastIndex,
            key = { tabs[it].name },
        ) { page ->
            when (tabs[page]) {
                MainTab.HOME -> HomeScreen(
                    state = ui.state,
                    offline = ui.offline,
                    fromCache = ui.fromCache,
                    error = ui.error,
                    refreshing = ui.refreshing,
                    waking = ui.waking,
                    active = pager.currentPage == TAB_HOME,
                    pending = ui.pending,
                    phaseText = phaseText,
                    result = ui.result,
                    onRefresh = vm::refresh,
                    onOpenLogin = onOpenLogin,
                    onOpenControl = { scope.launch { pager.animateScrollToPage(TAB_CONTROL) } },
                    onCommand = vm::request,
                )
                MainTab.STATUS -> VehicleScreen(
                    state = ui.state,
                    offline = ui.offline,
                    fromCache = ui.fromCache,
                    error = ui.error,
                    refreshing = ui.refreshing,
                    waking = ui.waking,
                    onRefresh = vm::refresh,
                )
                MainTab.CONTROL -> ControlScreen(
                    state = ui.state,
                    offline = ui.offline,
                    pending = ui.pending,
                    phaseText = phaseText,
                    result = ui.result,
                    onCommand = vm::request,
                )
                MainTab.CABIN -> CabinScreen(
                    state = ui.state,
                    offline = ui.offline,
                    pending = ui.pending,
                    phaseText = phaseText,
                    result = ui.result,
                    onCommand = vm::request,
                )
                MainTab.MEMBER -> MemberScreen(
                    onOpenLogin = onOpenLogin,
                    onMessage = onMessage,
                )
            }
        }
        BottomNavBar(
            current = pager.currentPage,
            onSelect = { index ->
                scope.launch { pager.animateScrollToPage(index) }
            },
        )
    }
}

@Composable
private fun BottomNavBar(current: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF0E0F11))) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF1E2024)))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(62.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainTab.entries.forEachIndexed { index, tab ->
                val active = index == current
                val tint = if (active) Green else Color(0xFF7C8087)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(index) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        NavIcon(tab, tint)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tab.label,
                        color = tint,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** 底部导航线性图标（Canvas 自绘，22dp 画布归一化到 22×22） */
@Composable
private fun NavIcon(tab: MainTab, tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.minDimension / 22f
        val stroke = Stroke(width = 1.7f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = 1.7f * u, cap = StrokeCap.Round)

        when (tab) {
            MainTab.HOME -> {
                val roof = Path().apply {
                    moveTo(3.2f * u, 10.6f * u)
                    lineTo(11f * u, 3.6f * u)
                    lineTo(18.8f * u, 10.6f * u)
                }
                drawPath(roof, tint, style = stroke)
                val house = Path().apply {
                    moveTo(5.4f * u, 9.6f * u)
                    lineTo(5.4f * u, 17.2f * u)
                    quadraticTo(5.4f * u, 18.6f * u, 6.8f * u, 18.6f * u)
                    lineTo(15.2f * u, 18.6f * u)
                    quadraticTo(16.6f * u, 18.6f * u, 16.6f * u, 17.2f * u)
                    lineTo(16.6f * u, 9.6f * u)
                }
                drawPath(house, tint, style = stroke)
                val door = Path().apply {
                    moveTo(9.2f * u, 18.6f * u)
                    lineTo(9.2f * u, 14.2f * u)
                    quadraticTo(9.2f * u, 13.2f * u, 10.2f * u, 13.2f * u)
                    lineTo(11.8f * u, 13.2f * u)
                    quadraticTo(12.8f * u, 13.2f * u, 12.8f * u, 14.2f * u)
                    lineTo(12.8f * u, 18.6f * u)
                }
                drawPath(door, tint, style = stroke)
            }
            MainTab.STATUS -> {
                // 仪表盘：半圆刻度 + 指针
                drawArc(
                    color = tint,
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(3.2f * u, 4.4f * u),
                    size = Size(15.6f * u, 15.6f * u),
                    style = stroke,
                )
                line(11f, 12.2f, 15.2f, 8.6f)
                drawCircle(tint, radius = 1.6f * u, center = Offset(11f * u, 12.2f * u))
            }
            MainTab.CONTROL -> {
                // 三条滑杆
                val ys = listOf(6.4f, 11f, 15.6f)
                val knobs = listOf(14.2f, 8.2f, 12.6f)
                ys.forEachIndexed { i, y ->
                    line(3.4f, y, 18.6f, y)
                    drawCircle(Color(0xFF0E0F11), radius = 2.5f * u, center = Offset(knobs[i] * u, y * u))
                    drawCircle(tint, radius = 2.2f * u, center = Offset(knobs[i] * u, y * u), style = Stroke(1.7f * u))
                }
            }
            MainTab.CABIN -> {
                // 雪花：三条过中心的线 + 端部小分叉
                val c = Offset(11f * u, 11f * u)
                val len = 7.6f * u
                listOf(90.0, 30.0, 150.0).forEach { deg ->
                    val rad = Math.toRadians(deg)
                    val dx = kotlin.math.cos(rad).toFloat() * len
                    val dy = kotlin.math.sin(rad).toFloat() * len
                    drawLine(tint, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), strokeWidth = 1.7f * u, cap = StrokeCap.Round)
                }
                drawCircle(tint, radius = 1.5f * u, center = c)
            }
            MainTab.MEMBER -> {
                // 日历 + 对勾
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(3.6f * u, 5.4f * u),
                    size = Size(14.8f * u, 13.2f * u),
                    cornerRadius = CornerRadius(2.6f * u, 2.6f * u),
                    style = stroke,
                )
                line(7.4f, 3.4f, 7.4f, 7.2f)
                line(14.6f, 3.4f, 14.6f, 7.2f)
                val check = Path().apply {
                    moveTo(7.6f * u, 12.4f * u)
                    lineTo(10.2f * u, 14.8f * u)
                    lineTo(14.6f * u, 10.2f * u)
                }
                drawPath(check, tint, style = stroke)
            }
        }
    }
}
