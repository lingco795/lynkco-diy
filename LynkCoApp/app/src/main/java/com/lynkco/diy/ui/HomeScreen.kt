package com.lynkco.diy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.data.ControlCommand
import com.lynkco.diy.data.ControlRepository
import com.lynkco.diy.data.TokenStore
import com.lynkco.diy.domain.VehicleState
import com.lynkco.diy.ui.theme.*

/** 首页：只保留车模 + 核心数据 + 4 个快捷控车，其余功能都收进底部导航的独立窗口 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: VehicleState?,
    offline: Boolean,
    fromCache: Boolean,
    error: String?,
    refreshing: Boolean,
    waking: Boolean = false,
    active: Boolean = true,
    pending: ControlCommand?,
    phaseText: String?,
    result: ControlRepository.Outcome?,
    onRefresh: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenControl: () -> Unit,
    onCommand: (ControlCommand) -> Unit,
) {
    val s = state
    val context = LocalContext.current
    val loggedIn = remember { !TokenStore(context).gricRefreshToken().isNullOrEmpty() }
    val busy = pending != null
    val locked = s?.locked ?: true
    val preClimate = s?.preClimate == true
    val stale = s?.isStale == true
    val authExpired = error?.contains("401") == true
    val sourceLabel = when {
        offline && fromCache -> "缓存数据"
        offline -> "离线样本"
        stale -> "休眠滞后"
        else -> "云端"
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { if (!busy) onRefresh() },
        modifier = Modifier.fillMaxSize().background(Background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Background)
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 18.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部：车型 + 更新时间 + 刷新 / 登录
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("我的领克", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (waking) "正在唤醒车辆 · 等待最新车况…"
                        else "更新 ${s?.updatedShort ?: "--"} · ${s?.ageText ?: "--"} · $sourceLabel",
                        color = when {
                            waking -> Green
                            stale && !offline -> Warn
                            else -> TextDim
                        }, fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                TextButton(onClick = onRefresh, enabled = !busy && !refreshing) {
                    Text(
                        if (waking) "唤醒中…" else if (refreshing) "刷新中…" else "刷新",
                        color = if (busy || refreshing) TextDim else Green, fontSize = 12.sp,
                    )
                }
                TextButton(onClick = onOpenLogin) {
                    Text(
                        if (loggedIn || authExpired) "重新登录" else "登录",
                        color = if (authExpired) Warn else if (loggedIn) Green else TextDim,
                        fontSize = 12.sp,
                    )
                }
            }

            if (error != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (fromCache) "云端刷新失败：$error（显示上次缓存）" else "云端读取失败：$error（已用离线样本）",
                        color = Color(0xFFFF8A80), fontSize = 11.sp, modifier = Modifier.weight(1f),
                    )
                    if (authExpired) {
                        TextButton(onClick = onOpenLogin) { Text("去登录 ›", color = Green, fontSize = 11.sp) }
                    }
                }
            }
            if (phaseText != null) PhaseBanner(phaseText)
            else if (result != null) ResultBanner(result.success, result.message)

            // 核心数据：续航大数字 + 油量
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text("${s?.rangeKm ?: 0}", color = Color.White, fontSize = 60.sp, fontWeight = FontWeight.Light)
                Spacer(Modifier.width(6.dp))
                Text("km", color = TextDim, fontSize = 16.sp, modifier = Modifier.padding(bottom = 12.dp))
                Text(
                    "续航",
                    color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp, bottom = 16.dp),
                )
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(7.dp).clip(RoundedCornerShape(50))
                                .background(if (locked) Green else Warn),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (locked) "已落锁" else "未落锁",
                            color = if (locked) Green else Warn, fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("油量 ${s?.fuelPct ?: 0}% · ${s?.fuelLiters ?: 0.0} L", color = TextDim, fontSize = 11.sp)
                }
            }

            // 360° 实拍车模卡：拖动旋转（静置自动转台），不可改装
            CarModelCard(
                state = s,
                active = active,
                onOpenControl = onOpenControl,
            )

            // 4 宫格快捷控车
            val quick = listOf(
                Triple("解锁", "🔓", ControlCommand.Unlock()),
                Triple("上锁", "🔒", ControlCommand.Lock()),
                Triple(
                    if (preClimate) "关空调" else "空调", "❄",
                    if (preClimate) ControlCommand.ClimateOff else ControlCommand.ClimateOn(ControlCommand.QUICK_TEMP),
                ),
                Triple("寻车", "📍", ControlCommand.FindCar()),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                quick.forEach { (label, icon, cmd) ->
                    QuickButton(
                        label = label,
                        icon = icon,
                        modifier = Modifier.weight(1f),
                        isPending = busy && pending?.label == cmd.label,
                        busy = busy,
                        active = label == "关空调" || (cmd is ControlCommand.Unlock && !locked),
                        onClick = { onCommand(cmd) },
                    )
                }
            }

            // 车辆位置（高德瓦片暗色地图卡）
            MapCard(
                latitude = s?.latitude ?: 0.0,
                longitude = s?.longitude ?: 0.0,
                marsCoordinates = s?.marsCoordinates == true,
                ageText = s?.ageText ?: "--",
                stale = stale,
            )

            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("LYNK · 03 玩家版 v0.13.2", color = TextDim, fontSize = 10.sp)
                Spacer(Modifier.weight(1f))
                Text("左右滑动切换窗口 ›", color = TextDim, fontSize = 10.sp)
            }
        }
    }

}

@Composable
private fun QuickButton(
    label: String,
    icon: String,
    modifier: Modifier = Modifier,
    isPending: Boolean = false,
    busy: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (isPending) Color(0xFF1B3328) else CardBg)
            .clickable(enabled = !busy) { onClick() }
            .padding(vertical = 16.dp)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isPending) {
            CircularProgressIndicator(Modifier.size(22.dp), color = Green, strokeWidth = 2.dp)
        } else {
            Text(icon, fontSize = 22.sp, color = when {
                busy -> TextDim
                active -> Blue
                else -> Green
            })
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (isPending) "执行中…" else label,
            fontSize = 12.sp,
            color = if (busy && !isPending) TextDim else Color.White,
        )
    }
}
