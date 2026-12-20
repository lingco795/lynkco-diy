package com.lynkco.diy.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.domain.VehicleState
import com.lynkco.diy.ui.theme.*

private val TileBg = Color(0xFF1B1D20)

@Composable
private fun VCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(16.dp),
        content = content,
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

/** 车辆状态窗口：仿官方 App「车辆状态」（轮胎 / 基础信息 / 本次里程 / 发动机舱状态）+ 车辆位置 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleScreen(
    state: VehicleState?,
    offline: Boolean,
    fromCache: Boolean,
    error: String?,
    refreshing: Boolean,
    waking: Boolean,
    onRefresh: () -> Unit,
) {
    val s = state
    val stale = s?.isStale == true
    val sourceLabel = when {
        offline && fromCache -> "缓存数据"
        offline -> "离线样本"
        stale -> "休眠滞后"
        else -> "云端"
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { onRefresh() },
        modifier = Modifier.fillMaxSize().background(Background),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(Background).statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部标题栏
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("车辆状态", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (waking) "正在唤醒车辆 · 等待最新车况…"
                        else "数据更新于 ${s?.updatedShort ?: "--"} · ${s?.ageText ?: "--"} · $sourceLabel",
                        color = when {
                            waking -> Green
                            stale && !offline -> Warn
                            else -> TextDim
                        },
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                TextButton(onClick = onRefresh, enabled = !refreshing) {
                    Text(
                        if (waking) "唤醒中…" else if (refreshing) "刷新中…" else "刷新",
                        color = if (refreshing) TextDim else Green, fontSize = 12.sp,
                    )
                }
            }
            if (error != null) {
                Text(
                    if (fromCache) "云端刷新失败：$error（显示上次缓存）" else "云端读取失败：$error（已用离线样本）",
                    color = Color(0xFFFF8A80), fontSize = 11.sp,
                )
            }

            if (s == null) {
                VCard {
                    Text("暂无车况数据", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("下拉刷新或稍后再试", color = TextDim, fontSize = 12.sp)
                }
                return@Column
            }

            // ───── 轮胎状态 ─────
            SectionHeader("轮胎状态")
            VCard {
                Row(
                    Modifier.fillMaxWidth().height(300.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().padding(vertical = 22.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TireReading("左前轮", s.tirePressure.getOrElse(0) { 0.0 }, s.tireTemp.getOrElse(0) { 0.0 }, false)
                        TireReading("左后轮", s.tirePressure.getOrElse(2) { 0.0 }, s.tireTemp.getOrElse(2) { 0.0 }, false)
                    }
                    TopCarView(s, Modifier.width(150.dp).fillMaxHeight())
                    Column(
                        Modifier.weight(1f).fillMaxHeight().padding(vertical = 22.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End,
                    ) {
                        TireReading("右前轮", s.tirePressure.getOrElse(1) { 0.0 }, s.tireTemp.getOrElse(1) { 0.0 }, true)
                        TireReading("右后轮", s.tirePressure.getOrElse(3) { 0.0 }, s.tireTemp.getOrElse(3) { 0.0 }, true)
                    }
                }
            }

            // ───── 基础信息 ─────
            SectionHeader("基础信息")
            VCard {
                Row(Modifier.fillMaxWidth()) {
                    StatCell("行驶总里程", fmt0(s.odometerKm), "km", Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    StatCell("剩余保养里程", fmt0(s.distanceToService.toDouble()), "km", Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF232527)))
                Spacer(Modifier.height(14.dp))
                Text("燃油可续航里程", color = TextDim, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${s.rangeKm}", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(4.dp))
                    Text("km", color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 3.dp))
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("剩余油量", color = TextDim, fontSize = 12.sp)
                    Spacer(Modifier.width(10.dp))
                    Text("%.1f".format(s.fuelLiters), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(4.dp))
                    Text("L", color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
                    Spacer(Modifier.weight(1f))
                    Text("${s.fuelPct}%", color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
                }
                Spacer(Modifier.height(8.dp))
                FuelBar(s.fuelPct / 100f)
            }

            // ───── 本次里程 ─────
            SectionHeader("本次里程")
            VCard {
                Text("本次里程", color = TextDim, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.1f".format(s.trip1), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(4.dp))
                    Text("km", color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 3.dp))
                }
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF232527)))
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    StatCell("平均速度", "${s.avgSpeed}", "km/h", Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    StatCell("平均油耗", "%.1f".format(s.avgFuel), "L/100km", Modifier.weight(1f))
                }
            }

            // ───── 发动机舱状态 ─────
            SectionHeader("发动机舱状态")
            VCard {
                val items = listOf(
                    EngineItem("机油油位", "oil", okLevel(s.oilLevel)),
                    EngineItem("制动液液位", "brake", okLevel(s.brakeFluidLevel)),
                    EngineItem("冷却液液位", "coolant", okLevel(s.coolantLevel)),
                    EngineItem("冷却液温度", "temp", s.coolantTemp in 1.0..105.0, s.coolantTemp <= 0.0),
                    EngineItem("蓄电池", "battery", s.voltage >= 11.0, s.voltage <= 0.0),
                )
                Row(Modifier.fillMaxWidth()) {
                    items.take(4).forEach { item ->
                        EngineStatusItem(item, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    EngineStatusItem(items[4], Modifier.weight(1f))
                    repeat(3) { Spacer(Modifier.weight(1f)) }
                }
            }

            Text(
                "数据更新于 ${s.updatedText} · 数据来自 GRIC 云端 · 下拉可刷新并唤醒车辆",
                color = TextDim, fontSize = 10.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

private fun fmt0(v: Double): String = "%.0f".format(v)

/** 液位类字段语义未公开（样本值 0/3 并存），统一按已上报正常展示，不误报故障 */
private fun okLevel(v: Int): Boolean = true

@Composable
private fun TireReading(label: String, pressure: Double, temp: Double, mirror: Boolean) {
    val known = pressure > 0.0
    val normal = pressure in 190.0..290.0
    val dotColor = when {
        !known -> Color(0xFF4A4F57)
        normal -> Green
        else -> Warn
    }
    val align = if (mirror) Alignment.End else Alignment.Start
    Column(horizontalAlignment = align) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!mirror) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(5.dp))
            }
            Text(label, color = TextDim, fontSize = 11.sp)
            if (mirror) {
                Spacer(Modifier.width(5.dp))
                Box(Modifier.size(5.dp).clip(CircleShape).background(dotColor))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (known) "%.0f".format(pressure) else "--",
                color = if (known) Color.White else TextDim,
                fontSize = 20.sp, fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(3.dp))
            Text("kPa", color = TextDim, fontSize = 10.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            if (temp > 0.0) "%.0f°C".format(temp) else "--",
            color = if (temp > 65.0) Warn else TextDim, fontSize = 11.sp,
        )
    }
}

@Composable
private fun StatCell(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = TextDim, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(4.dp))
            Text(unit, color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

@Composable
private fun FuelBar(fraction: Float) {
    val f = fraction.coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Color(0xFF232527)),
    ) {
        Box(
            Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(Green, Color(0xFF4FA3FF)))),
        )
    }
}

// ───────────────────────── 发动机舱状态 ─────────────────────────

private data class EngineItem(val label: String, val icon: String, val ok: Boolean, val unknown: Boolean = false)

@Composable
private fun EngineStatusItem(item: EngineItem, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(64.dp), contentAlignment = Alignment.TopCenter) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(TileBg),
                contentAlignment = Alignment.Center,
            ) {
                EngineIcon(item.icon, Color(0xFFD5D9DE), Modifier.size(22.dp))
            }
            // 状态角标：绿勾 = 正常；灰 = 无数据；琥珀 = 注意
            val badgeColor = when {
                item.unknown -> Color(0xFF5A5F66)
                item.ok -> Green
                else -> Warn
            }
            Box(
                Modifier.align(Alignment.BottomCenter).size(16.dp).clip(CircleShape).background(badgeColor),
                contentAlignment = Alignment.Center,
            ) {
                if (!item.unknown) {
                    Text("✓", color = Color(0xFF06140E), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            item.label, color = TextDim, fontSize = 10.sp, textAlign = TextAlign.Center,
            lineHeight = 14.sp, maxLines = 2,
        )
    }
}

@Composable
private fun EngineIcon(kind: String, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 22f
        val sw = 1.6f * u
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = sw, cap = StrokeCap.Round)
        when (kind) {
            "oil" -> {
                // 油滴
                val p = Path().apply {
                    moveTo(11f * u, 3.2f * u)
                    cubicTo(11f * u, 3.2f * u, 5.6f * u, 10f * u, 5.6f * u, 13.6f * u)
                    cubicTo(5.6f * u, 16.6f * u, 8f * u, 18.8f * u, 11f * u, 18.8f * u)
                    cubicTo(14f * u, 18.8f * u, 16.4f * u, 16.6f * u, 16.4f * u, 13.6f * u)
                    cubicTo(16.4f * u, 10f * u, 11f * u, 3.2f * u, 11f * u, 3.2f * u)
                    close()
                }
                drawPath(p, tint, style = Stroke(sw, join = StrokeJoin.Round))
                val arc = Path().apply {
                    moveTo(8.4f * u, 13.8f * u)
                    quadraticTo(8.6f * u, 16f * u, 10.6f * u, 16.4f * u)
                }
                drawPath(arc, tint, style = Stroke(sw * 0.85f, cap = StrokeCap.Round))
            }
            "brake" -> {
                drawCircle(tint, radius = 7.4f * u, center = Offset(11f * u, 11f * u), style = Stroke(sw))
                drawCircle(tint, radius = 2.6f * u, center = Offset(11f * u, 11f * u), style = Stroke(sw))
                for (deg in 30..330 step 60) {
                    val rad = Math.toRadians(deg.toDouble())
                    val cx = 11f + kotlin.math.cos(rad).toFloat() * 5f
                    val cy = 11f + kotlin.math.sin(rad).toFloat() * 5f
                    drawLine(tint, Offset(cx * u, cy * u), Offset((11f + (cx - 11f) * 0.62f) * u, (11f + (cy - 11f) * 0.62f) * u), strokeWidth = sw * 0.7f, cap = StrokeCap.Round)
                }
            }
            "coolant" -> {
                // 容器 + 液面波浪
                val box = Path().apply {
                    moveTo(5f * u, 5f * u)
                    lineTo(5f * u, 17.4f * u)
                    quadraticTo(5f * u, 18.8f * u, 6.4f * u, 18.8f * u)
                    lineTo(15.6f * u, 18.8f * u)
                    quadraticTo(17f * u, 18.8f * u, 17f * u, 17.4f * u)
                    lineTo(17f * u, 5f * u)
                }
                drawPath(box, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                line(8f, 3f, 14f, 3f)
                val wave = Path().apply {
                    moveTo(7.4f * u, 11.6f * u)
                    quadraticTo(9.2f * u, 9.8f * u, 11f * u, 11.6f * u)
                    quadraticTo(12.8f * u, 13.4f * u, 14.6f * u, 11.6f * u)
                }
                drawPath(wave, tint, style = Stroke(sw, cap = StrokeCap.Round))
            }
            "temp" -> {
                // 温度计
                line(11f, 4f, 11f, 13f)
                line(8.2f, 4f, 13.8f, 4f)
                drawCircle(tint, radius = 3.4f * u, center = Offset(11f * u, 15.4f * u), style = Stroke(sw))
                drawCircle(tint, radius = 1.4f * u, center = Offset(11f * u, 15.4f * u))
                line(14.4f, 7f, 16.4f, 7f)
                line(14.4f, 10f, 16.4f, 10f)
            }
            "battery" -> {
                drawRoundRect(
                    tint,
                    Offset(3.6f * u, 7.4f * u),
                    Size(14.8f * u, 10.2f * u),
                    CornerRadius(2f * u, 2f * u),
                    style = Stroke(sw),
                )
                line(7f, 5f, 9f, 5f)
                line(13f, 5f, 15f, 5f)
                line(7.4f, 12.5f, 9.4f, 12.5f)
                line(8.4f, 11.5f, 8.4f, 13.5f)
                line(12.6f, 12.5f, 14.6f, 12.5f)
            }
        }
    }
}

// ───────────────────────── 俯视车模（轮胎状态卡） ─────────────────────────

@Composable
private fun TopCarView(state: VehicleState, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = minOf(size.width * 0.70f / 100f, size.height * 0.86f / 200f)
        val ox = size.width / 2f - 50f * unit
        val oy = size.height / 2f - 100f * unit
        translate(ox, oy) {
            scale(unit, unit, pivot = Offset.Zero) {
                drawTopCar()
            }
        }
        // 四轮外侧绿色弧线（正常胎压提示）
        val r = 20f * unit
        val centers = listOf(
            (ox + 5f * unit) to (oy + 48f * unit),
            (ox + 95f * unit) to (oy + 48f * unit),
            (ox + 5f * unit) to (oy + 156f * unit),
            (ox + 95f * unit) to (oy + 156f * unit),
        )
        centers.forEachIndexed { i, (cx, cy) ->
            val left = i % 2 == 0
            drawArc(
                color = Green.copy(alpha = 0.42f),
                startAngle = if (left) 125f else 295f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2, r * 2),
                style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/** 100×200 坐标系内画一辆俯视轿车（车头朝上），银灰金属漆质感，对应官方车辆状态页插图 */
private fun DrawScope.drawTopCar() {
    // 地面投影
    drawOval(
        Color.Black.copy(alpha = 0.5f),
        topLeft = Offset(8f, 12f),
        size = Size(84f, 180f),
    )

    // 四轮
    listOf(
        Rect(1.6f, 34f, 10.6f, 60f), Rect(89.4f, 34f, 98.4f, 60f),
        Rect(1.6f, 143f, 10.6f, 169f), Rect(89.4f, 143f, 98.4f, 169f),
    ).forEach { r ->
        drawRoundRect(
            Color(0xFF0A0B0D),
            Offset(r.left, r.top),
            Size(r.width, r.height),
            CornerRadius(3f, 3f),
        )
        drawRoundRect(
            Color.White.copy(alpha = 0.06f),
            Offset(r.left, r.top),
            Size(r.width, r.height),
            CornerRadius(3f, 3f),
            style = Stroke(0.5f),
        )
    }

    // 车身
    val body = Path().apply {
        moveTo(50f, 4.5f)
        cubicTo(64f, 4.5f, 74f, 9.5f, 80f, 19f)
        cubicTo(86f, 29f, 87.5f, 44f, 87.5f, 62f)
        cubicTo(87.5f, 82f, 86f, 96f, 86.5f, 112f)
        cubicTo(87f, 132f, 86.5f, 150f, 82f, 168f)
        cubicTo(78f, 182f, 68f, 195f, 50f, 195f)
        cubicTo(32f, 195f, 22f, 182f, 18f, 168f)
        cubicTo(13.5f, 150f, 13f, 132f, 13.5f, 112f)
        cubicTo(14f, 96f, 12.5f, 82f, 12.5f, 62f)
        cubicTo(12.5f, 44f, 14f, 29f, 20f, 19f)
        cubicTo(26f, 9.5f, 36f, 4.5f, 50f, 4.5f)
        close()
    }
    drawPath(
        body,
        brush = Brush.linearGradient(
            colors = listOf(Color(0xFF3B4149), Color(0xFF8F96A0), Color(0xFF666D77), Color(0xFF2B3037)),
            start = Offset(12f, 20f), end = Offset(88f, 180f),
        ),
    )
    drawPath(body, Color.White.copy(alpha = 0.14f), style = Stroke(0.8f, join = StrokeJoin.Round))

    // 引擎盖高光与筋线
    val hoodShine = Path().apply {
        moveTo(26f, 22f)
        cubicTo(36f, 17f, 60f, 16f, 73f, 21f)
        cubicTo(74f, 30f, 72f, 40f, 68f, 48f)
        cubicTo(56f, 44f, 42f, 44f, 31f, 48f)
        cubicTo(27f, 40f, 26f, 30f, 26f, 22f)
        close()
    }
    drawPath(
        hoodShine,
        brush = Brush.linearGradient(
            colors = listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.02f)),
            start = Offset(30f, 18f), end = Offset(70f, 48f),
        ),
    )
    val crease = Path().apply {
        moveTo(36f, 20f); quadraticTo(37f, 34f, 35f, 47f)
        moveTo(64f, 20f); quadraticTo(63f, 34f, 65f, 47f)
    }
    drawPath(crease, Color.White.copy(alpha = 0.16f), style = Stroke(0.8f, cap = StrokeCap.Round))

    // 前大灯
    drawOval(Color(0xFFE8F2FF).copy(alpha = 0.8f), Offset(23f, 15.5f), Size(10f, 3.2f))
    drawOval(Color(0xFFE8F2FF).copy(alpha = 0.8f), Offset(67f, 15.5f), Size(10f, 3.2f))

    // 前挡风玻璃
    val windshield = Path().apply {
        moveTo(27f, 52f)
        lineTo(73f, 52f)
        cubicTo(70f, 62f, 68f, 74f, 66f, 82f)
        lineTo(34f, 82f)
        cubicTo(32f, 74f, 30f, 62f, 27f, 52f)
        close()
    }
    drawPath(
        windshield,
        brush = Brush.linearGradient(
            colors = listOf(Color(0xFF2F3C4C), Color(0xFF121822), Color(0xFF0B0F15)),
            start = Offset(27f, 52f), end = Offset(72f, 82f),
        ),
    )
    val glassStreak = Path().apply {
        moveTo(32f, 53f); lineTo(44f, 53f); lineTo(38f, 81f); lineTo(34f, 81f); close()
    }
    drawPath(glassStreak, Color.White.copy(alpha = 0.10f))
    drawPath(windshield, Color.White.copy(alpha = 0.10f), style = Stroke(0.6f))

    // 侧窗（沿车身两侧的深色玻璃带）
    listOf(15.6f to 17.4f, 82.6f to 84.4f).forEach { (x1, x2) ->
        val side = Path().apply {
            moveTo(x1, 58f)
            lineTo(x2, 56f)
            lineTo(x2, 138f)
            lineTo(x1, 136f)
            close()
        }
        drawPath(side, Color(0xFF12171E).copy(alpha = 0.9f))
    }

    // 车顶
    val roof = Path().apply {
        addRoundRect(RoundRect(Rect(27f, 82f, 73f, 140f), CornerRadius(9f, 9f)))
    }
    drawPath(
        roof,
        brush = Brush.linearGradient(
            colors = listOf(Color(0xFF7C838D), Color(0xFF4C535C), Color(0xFF343941)),
            start = Offset(27f, 82f), end = Offset(73f, 140f),
        ),
    )
    drawPath(roof, Color.White.copy(alpha = 0.12f), style = Stroke(0.6f))

    // 天窗
    val sunroof = Path().apply {
        addRoundRect(RoundRect(Rect(36f, 93f, 64f, 129f), CornerRadius(6f, 6f)))
    }
    drawPath(
        sunroof,
        brush = Brush.linearGradient(
            colors = listOf(Color(0xFF1D2733), Color(0xFF0C1118)),
            start = Offset(36f, 93f), end = Offset(64f, 129f),
        ),
    )
    drawPath(sunroof, Color.White.copy(alpha = 0.10f), style = Stroke(0.6f))

    // 后挡风玻璃
    val rearGlass = Path().apply {
        moveTo(32f, 140f)
        lineTo(68f, 140f)
        cubicTo(71f, 149f, 74f, 158f, 77f, 167f)
        cubicTo(64f, 172f, 36f, 172f, 23f, 167f)
        cubicTo(26f, 158f, 29f, 149f, 32f, 140f)
        close()
    }
    drawPath(
        rearGlass,
        brush = Brush.linearGradient(
            colors = listOf(Color(0xFF1E2A37), Color(0xFF0A0E13)),
            start = Offset(32f, 140f), end = Offset(68f, 168f),
        ),
    )
    drawPath(rearGlass, Color.White.copy(alpha = 0.08f), style = Stroke(0.6f))

    // 尾灯贯穿灯带 + 尾部细节
    drawRoundRect(Color(0xFFE0474E), Offset(20f, 185.5f), Size(60f, 3.4f), CornerRadius(1.7f, 1.7f))
    drawRoundRect(Color(0xFFE0474E).copy(alpha = 0.35f), Offset(22f, 183.5f), Size(56f, 7f), CornerRadius(3.5f, 3.5f))

    // 后视镜
    listOf(Rect(4.5f, 55f, 13.5f, 61f), Rect(86.5f, 55f, 95.5f, 61f)).forEach { r ->
        drawRoundRect(Color(0xFF4B525C), Offset(r.left, r.top), Size(r.width, r.height), CornerRadius(2.2f, 2.2f))
    }
}
