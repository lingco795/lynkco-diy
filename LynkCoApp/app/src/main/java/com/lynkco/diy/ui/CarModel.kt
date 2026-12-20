package com.lynkco.diy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.domain.VehicleState
import kotlin.math.roundToInt

// 浅色展厅台面上的墨色文字与状态色（深色主题里唯一一块亮面，作展示台）
private val StageInk = Color(0xFF12181A)
private val StageGold = Color(0xFFB0741C)
private val StageGoldSoft = Color(0xFFF3C267)
private val StageOk = Color(0xFF12764F)
private val StageAlert = Color(0xFFB24A14)

/**
 * 首页车模卡：2023 款 领克 03+ Racing 四驱版 · 360° 真车实拍旋转展厅。
 * 素材为 30 帧实拍切图（12°/帧，assets/car360，全部原始实拍、牌照 LYNK & CO 字标），默认停在 84° 视角、不自动旋转；
 * 左右拖动旋转、松手按甩出速度惯性衰减，停在哪张实拍帧就停在哪；不使用插值帧，画面始终清晰；
 * 只看不改——不做改装入口。
 * 卡片里只有车模 + 顶部落锁 / 车控入口 + 右下角拖动提示 / 角度读数（不显示车型文字和车窗/车门/后备箱状态）。
 */
@Composable
fun CarModelCard(
    state: VehicleState?,
    active: Boolean,
    onOpenControl: () -> Unit,
) {
    val locked = state?.locked ?: true
    var frame by remember { mutableIntStateOf(Car360.frameForAngle(Car360.DEFAULT_ANGLE)) }
    var interacted by remember { mutableStateOf(false) }
    val angle = (((frame % Car360.COUNT) + Car360.COUNT) % Car360.COUNT) * Car360.ANGLE_PER_FRAME

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(248.dp)
            .clip(RoundedCornerShape(20.dp)),
    ) {
        // 360° 实拍舞台：背景 + 阴影 + 车模 + 拖动手势
        Car360View(
            active = active,
            modifier = Modifier.fillMaxSize(),
            initialAngle = Car360.DEFAULT_ANGLE,
            onFrame = { frame = it },
            onInteract = { interacted = true },
        )

        // 顶部：落锁胶囊 + 车控入口（不显示车型文字）
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.72f))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (locked) StageOk else StageAlert))
                Spacer(Modifier.width(5.dp))
                Text(
                    if (locked) "已落锁" else "未落锁",
                    color = StageInk,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(StageInk.copy(alpha = 0.9f))
                    .clickable { onOpenControl() }
                    .padding(start = 11.dp, end = 9.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("车控", color = Color(0xFFF7F2E8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(2.dp))
                Text(
                    "›",
                    color = StageGoldSoft,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset(y = (-1).dp),
                )
            }
        }

        // 底部右下角：未拖动时提示，拖动过后显示角度读数（不显示车窗 / 车门 / 后备箱状态）
        Row(
            Modifier.align(Alignment.BottomEnd).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (interacted) {
                Text(
                    text = "%03d°".format(angle),
                    color = StageInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Text(" / 360°", color = StageInk.copy(alpha = 0.46f), fontSize = 10.sp)
            } else {
                Text("‹", color = StageGold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    " 拖动旋转 ",
                    color = StageInk.copy(alpha = 0.62f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text("›", color = StageGold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
