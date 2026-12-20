package com.lynkco.diy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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

/** 车控窗口：抓包得到的全部 12 类指令，按类别分组展示（点按后走二次确认） */
@Composable
fun ControlScreen(
    state: VehicleState?,
    offline: Boolean,
    pending: ControlCommand?,
    phaseText: String?,
    result: ControlRepository.Outcome?,
    onCommand: (ControlCommand) -> Unit,
) {
    val s = state
    val locked = s?.locked ?: true
    val doorsClosed = s?.allClosed ?: true
    val windowsClosed = s?.windowsClosed ?: true
    val trunkOpen = (s?.trunkOpen ?: 0) != 0
    val busy = pending != null

    Column(
        modifier = Modifier.fillMaxSize().background(Background).statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 16.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text("更多车控", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                if (offline) "离线样本 · 指令仍会尝试下发" else "点击后需二次确认 · 执行结果以车况回传为准",
                color = TextDim, fontSize = 11.sp,
            )
        }

        if (phaseText != null) PhaseBanner(phaseText)
        else if (result != null) ResultBanner(result.success, result.message)

        // 当前状态速览
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill("车锁", if (locked) "已落锁" else "未落锁", !locked, Modifier.weight(1f))
            StatusPill("车门", if (doorsClosed) "全关" else "未关", !doorsClosed, Modifier.weight(1f))
            StatusPill("车窗", if (windowsClosed) "全关" else "未关", !windowsClosed, Modifier.weight(1f))
            StatusPill("后备箱", if (trunkOpen) "开启" else "关闭", trunkOpen, Modifier.weight(1f))
        }

        ControlGroupCard("车门", listOf(ControlCommand.Unlock(), ControlCommand.Lock()), pending, onCommand)
        ControlGroupCard(
            "车窗",
            listOf(ControlCommand.WindowVentilate(), ControlCommand.WindowOpen(), ControlCommand.WindowClose()),
            pending, onCommand,
        )
        ControlGroupCard(
            "空调",
            listOf(ControlCommand.ClimateOn(15.5), ControlCommand.ClimateOn(28.5), ControlCommand.ClimateOff),
            pending, onCommand,
        )
        ControlGroupCard(
            "座椅（3 档）",
            listOf(
                ControlCommand.SeatHeat(true, 3), ControlCommand.SeatVent(true, 3),
                ControlCommand.SeatHeat(false, 3), ControlCommand.SeatVent(false, 3),
            ),
            pending, onCommand,
        )
        ControlGroupCard(
            "寻车与换气",
            listOf(ControlCommand.FindCar(), ControlCommand.FlashLight(), ControlCommand.CabinVent),
            pending, onCommand,
        )

        Text(
            "说明：空调与座椅约 15 分钟自动关闭，座舱通风约 1 分钟自动关闭；连续远程启动超过 2 次车端会拒绝执行，界面会在约 8 秒后回滚并提示。引擎启动/熄火按要求未接入；座椅关闭未抓到，暂不提供。标注「推断」的为按主驾参数对称推断，未在真机抓包中实测。",
            fontSize = 11.sp, lineHeight = 17.sp, color = TextDim,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun StatusPill(label: String, value: String, alert: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(14.dp)).background(CardBg).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = TextDim, fontSize = 10.sp)
        Spacer(Modifier.height(3.dp))
        Text(value, color = if (alert) Warn else Green, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ControlGroupCard(
    title: String,
    commands: List<ControlCommand>,
    pending: ControlCommand?,
    onCommand: (ControlCommand) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        commands.chunked(3).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { cmd ->
                    ControlChip(
                        command = cmd,
                        pending = pending,
                        modifier = Modifier.weight(1f).height(58.dp),
                        onClick = onCommand,
                    )
                }
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
