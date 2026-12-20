package com.lynkco.diy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.data.ControlCommand
import com.lynkco.diy.ui.theme.*

/** 控车二次确认框；勾选「下次不再提醒」后由上层持久化并直接下发 */
@Composable
fun ConfirmCommandDialog(
    command: ControlCommand,
    onDismiss: () -> Unit,
    onConfirm: (dontAskAgain: Boolean) -> Unit,
) {
    var dontAsk by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        titleContentColor = Color.White,
        textContentColor = TextDim,
        title = { Text("确认${command.label}？", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "将向你的车辆发送该指令，执行结果以车况回传为准。",
                    fontSize = 13.sp, lineHeight = 19.sp, color = Color(0xFFCFCFCF),
                )
                if (command.confirmHint.isNotEmpty()) {
                    Text(command.confirmHint, fontSize = 12.sp, lineHeight = 18.sp, color = TextDim)
                }
                if (!command.captured) {
                    Text(
                        "该指令未在真机抓包中实测，参数按主驾对称推断。",
                        fontSize = 11.sp, lineHeight = 16.sp, color = Color(0xFFFFB86B),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { dontAsk = !dontAsk }
                        .padding(vertical = 2.dp),
                ) {
                    Checkbox(
                        checked = dontAsk,
                        onCheckedChange = { dontAsk = it },
                        modifier = Modifier.size(36.dp),
                        colors = CheckboxDefaults.colors(
                            checkedColor = Green, uncheckedColor = TextDim, checkmarkColor = Color.Black,
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("下次不再提醒", fontSize = 12.sp, color = TextDim)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(dontAsk) }) {
                Text("确认执行", color = Green, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextDim) }
        },
    )
}

/** 单个车控按钮（更多车控面板与详情页共用） */
@Composable
fun ControlChip(
    command: ControlCommand,
    pending: ControlCommand?,
    modifier: Modifier = Modifier,
    onClick: (ControlCommand) -> Unit,
) {
    val isPending = pending != null && pending.label == command.label
    val busy = pending != null
    Column(
        modifier = modifier
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isPending) Color(0xFF1B3328) else CardBg2)
            .clickable(enabled = !busy) { onClick(command) }
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isPending) {
            CircularProgressIndicator(Modifier.size(14.dp), color = Green, strokeWidth = 2.dp)
            Spacer(Modifier.height(4.dp))
            Text("执行中…", fontSize = 10.sp, color = Green, maxLines = 1)
        } else {
            Text(
                command.label,
                fontSize = 12.sp,
                color = if (busy) TextDim else Color.White,
                maxLines = 1,
            )
            if (!command.captured) Text("推断", fontSize = 9.sp, color = Color(0xFFFFB86B))
        }
    }
}

/** 执行阶段横幅 */
@Composable
fun PhaseBanner(phaseText: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF14251D))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), color = Green, strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(phaseText, color = Green, fontSize = 12.sp)
    }
}

/** 控车结果横幅：成功后展示云端 description 与校验结论，失败展示原因（失败时界面已回滚） */
@Composable
fun ResultBanner(success: Boolean, message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (success) Color(0xFF14251D) else Color(0xFF321A1A))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (success) "✓ " else "✗ ") + message,
            color = if (success) Green else Color(0xFFFF8A80),
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }
}
