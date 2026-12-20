package com.lynkco.diy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.data.ControlCommand
import com.lynkco.diy.data.ControlRepository
import com.lynkco.diy.domain.VehicleState
import com.lynkco.diy.ui.theme.*

/** 座舱窗口：车内温度 / 空气质量 / 空调 / 座椅加热通风 / 方向盘加热 / 除霜 / 换气 */
@Composable
fun CabinScreen(
    state: VehicleState?,
    offline: Boolean,
    pending: ControlCommand?,
    phaseText: String?,
    result: ControlRepository.Outcome?,
    onCommand: (ControlCommand) -> Unit,
) {
    val s = state
    val busy = pending != null

    Column(
        modifier = Modifier.fillMaxSize().background(Background).statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 16.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text("座舱与空调", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                if (offline) "离线样本 · 指令仍会尝试下发" else "远程预冷/预热 · 座椅加热通风 · 座舱换气",
                color = TextDim, fontSize = 11.sp,
            )
        }

        if (phaseText != null) PhaseBanner(phaseText)
        else if (result != null) ResultBanner(result.success, result.message)

        if (s == null) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("暂无车况数据，请先在首页刷新", color = TextDim, fontSize = 12.sp)
            }
            return@Column
        }

        // ───── 座舱概览 ─────
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("车内温度", color = TextDim, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "%.1f".format(s.interiorTemp),
                            color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Light,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("°C", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    // 空调状态灯
                    Box(
                        modifier = Modifier.size(48.dp).clip(CircleShape)
                            .background(if (s.preClimate) Blue.copy(alpha = 0.16f) else CardBg2),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("❄", fontSize = 20.sp, color = if (s.preClimate) Blue else Color(0xFF4A4F57))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (s.preClimate) "空调开启" else "空调关闭",
                        color = if (s.preClimate) Blue else TextDim, fontSize = 11.sp,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatePill("空气", "PM2.5 ${s.pm25}", s.pm25 > 75, Modifier.weight(1f))
                StatePill("换气", if (s.blower) "换气中" else "未换气", s.blower, Modifier.weight(1f))
                StatePill("除霜", if (s.defrost) "开启" else "关闭", s.defrost, Modifier.weight(1f))
                StatePill("方向盘加热", if (s.steerWheelHeat > 0) "${s.steerWheelHeat} 档" else "关闭", s.steerWheelHeat > 0, Modifier.weight(1f))
            }
        }

        // ───── 快捷模式 ─────
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("空调与换气", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeButton(
                    title = "极速降温", sub = "15.5°C", icon = "❄",
                    command = ControlCommand.ClimateOn(15.5),
                    active = s.preClimate, pending = pending, modifier = Modifier.weight(1f), onCommand = onCommand,
                )
                ModeButton(
                    title = "极速升温", sub = "28.5°C", icon = "🔥",
                    command = ControlCommand.ClimateOn(28.5),
                    active = s.preClimate, pending = pending, modifier = Modifier.weight(1f), onCommand = onCommand,
                )
                ModeButton(
                    title = "关闭空调", sub = if (s.preClimate) "当前开启" else "已关闭", icon = "⏻",
                    command = ControlCommand.ClimateOff,
                    active = !s.preClimate, pending = pending, modifier = Modifier.weight(1f), onCommand = onCommand,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeButton(
                    title = "一键透气", sub = "四窗微开 8%", icon = "💨",
                    command = ControlCommand.WindowVentilate(),
                    active = s.windows.any { it > 0 }, pending = pending, modifier = Modifier.weight(1f), onCommand = onCommand,
                )
                ModeButton(
                    title = "座舱通风", sub = "换气约 1 分钟", icon = "🌀",
                    command = ControlCommand.CabinVent,
                    active = s.blower, pending = pending, modifier = Modifier.weight(1f), onCommand = onCommand,
                )
                Spacer(Modifier.weight(1f))
            }
        }

        // ───── 座椅 ─────
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("座椅加热 / 通风", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            SeatRow("主驾", s.drvHeatLv, s.drvVent)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF232527)))
            SeatRow("副驾", s.passHeatLv, s.passVent)
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ControlChip(ControlCommand.SeatHeat(true, 3), pending, Modifier.weight(1f)) { onCommand(it) }
                ControlChip(ControlCommand.SeatVent(true, 3), pending, Modifier.weight(1f)) { onCommand(it) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ControlChip(ControlCommand.SeatHeat(false, 3), pending, Modifier.weight(1f)) { onCommand(it) }
                ControlChip(ControlCommand.SeatVent(false, 3), pending, Modifier.weight(1f)) { onCommand(it) }
            }
        }

        Text(
            "说明：空调与座椅约 15 分钟后自动关闭；座舱通风约 1 分钟自动关闭；连续远程启动超过 2 次车端会拒绝执行并回滚提示。副驾座椅指令为按主驾参数对称推断。",
            fontSize = 11.sp, lineHeight = 17.sp, color = TextDim,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun StatePill(label: String, value: String, active: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).background(CardBg2).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = TextDim, fontSize = 9.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            color = if (active) Blue else Color(0xFFD0D3D8),
            fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        )
    }
}

@Composable
private fun ModeButton(
    title: String,
    sub: String,
    icon: String,
    command: ControlCommand,
    active: Boolean,
    pending: ControlCommand?,
    modifier: Modifier = Modifier,
    onCommand: (ControlCommand) -> Unit,
) {
    val isPending = pending != null && pending.label == command.label
    val busy = pending != null
    Column(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    isPending -> Color(0xFF1B3328)
                    active -> Color(0xFF16262B)
                    else -> CardBg2
                }
            )
            .clickable(enabled = !busy) { onCommand(command) },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isPending) {
            CircularProgressIndicator(Modifier.size(20.dp), color = Green, strokeWidth = 2.dp)
            Spacer(Modifier.height(8.dp))
            Text("执行中…", fontSize = 11.sp, color = Green)
        } else {
            Text(icon, fontSize = 20.sp, color = if (busy) TextDim else if (active) Blue else Color(0xFFD0D3D8))
            Spacer(Modifier.height(6.dp))
            Text(title, fontSize = 12.sp, color = if (busy) TextDim else Color.White, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(sub, fontSize = 9.sp, color = TextDim)
        }
    }
}

@Composable
private fun SeatRow(name: String, heat: Int, vent: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(44.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("加热", color = TextDim, fontSize = 11.sp, modifier = Modifier.width(30.dp))
                LevelDots(heat, Color(0xFFFF8A65))
                Spacer(Modifier.width(8.dp))
                Text(if (heat > 0) "$heat 档" else "关", color = if (heat > 0) Color(0xFFFF8A65) else TextDim, fontSize = 11.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("通风", color = TextDim, fontSize = 11.sp, modifier = Modifier.width(30.dp))
                LevelDots(vent, Blue)
                Spacer(Modifier.width(8.dp))
                Text(if (vent > 0) "$vent 档" else "关", color = if (vent > 0) Blue else TextDim, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun LevelDots(level: Int, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 1..3) {
            Box(
                Modifier.size(7.dp).clip(CircleShape)
                    .background(if (level >= i) color else Color(0xFF2A2D31)),
            )
        }
    }
}
