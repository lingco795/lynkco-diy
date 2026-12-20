package com.lynkco.diy.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lynkco.diy.data.AmapTiles
import com.lynkco.diy.data.Geo
import com.lynkco.diy.ui.theme.*
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 车辆位置地图卡：高德公开栅格瓦片（无需 Key），车辆坐标按需 WGS84→GCJ-02，
 * 以模糊后的区域中心取 5×3 瓦片（z=15），中心绿点标记车辆；点击用高德/系统地图打开。
 *
 * 隐私：卡片不直接显示精确到 5–10 m 的经纬度，也不显示具体地点名。
 * 绘制地图用的中心点经 [Geo.fuzzy] 吸附到约 1 km 网格，缩放从 z=16 降到 z=15
 * （约 9 m/显示像素，绿点只代表公里级区域），因此截图/旁人观看无法读出停车点；
 * 点击「打开地图」属于用户主动行为，仍传入精确坐标用于寻车。
 */
@Composable
fun MapCard(
    latitude: Double,
    longitude: Double,
    marsCoordinates: Boolean,
    ageText: String,
    stale: Boolean,
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val hasFix = latitude != 0.0 || longitude != 0.0
    // 精确坐标（仅用于用户主动点击「打开地图」）
    val gcj = remember(latitude, longitude, marsCoordinates) {
        if (marsCoordinates) latitude to longitude else Geo.wgs84ToGcj02(latitude, longitude)
    }
    // 卡片/瓦片只用模糊后的约 1 km 网格中心，不暴露 5–10 m 级位置
    val shown = remember(gcj, hasFix) { if (hasFix) Geo.fuzzy(gcj.first, gcj.second) else gcj }
    val zoom = 15
    val center = remember(shown) { Geo.tileFraction(shown.first, shown.second, zoom) }
    val cx = floor(center.first).toInt()
    val cy = floor(center.second).toInt()
    val tiles = remember { mutableStateMapOf<String, ImageBitmap>() }
    // 高德浅色瓦片 → 暗色地图：先降饱和，再做反相 + 蓝黑基调映射（白底变深色，文字/道路保留）
    val tileFilter = remember {
        val tone = ColorMatrix(
            floatArrayOf(
                -0.86f, 0f, 0f, 0f, 232f,
                0f, -0.86f, 0f, 0f, 238f,
                0f, 0f, -0.86f, 0f, 248f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val m = ColorMatrix()
        m.setToSaturation(0.42f)
        m.timesAssign(tone)
        ColorFilter.colorMatrix(m)
    }

    LaunchedEffect(hasFix, cx, cy) {
        if (!hasFix) return@LaunchedEffect
        // 由中心向外加载 5 列 × 3 行瓦片
        val offsets = buildList {
            for (dx in -2..2) for (dy in -1..1) add(dx to dy)
        }.sortedBy { (dx, dy) -> dx * dx + dy * dy }
        coroutineScope {
            offsets.forEach { (dx, dy) ->
                launch {
                    val x = cx + dx
                    val y = cy + dy
                    val k = AmapTiles.key(zoom, x, y)
                    if (tiles.containsKey(k)) return@launch
                    AmapTiles.load(appContext, zoom, x, y)?.let { bmp -> tiles[k] = bmp }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(CardBg2)
            .clickable(enabled = hasFix) { openInMap(context, gcj.first, gcj.second) },
    ) {
        if (hasFix) {
            Canvas(Modifier.fillMaxSize()) {
                val tilePx = 124.dp.toPx()
                val fx = center.first.toFloat()
                val fy = center.second.toFloat()
                for (dx in -2..2) for (dy in -1..1) {
                    val x = cx + dx
                    val y = cy + dy
                    val bmp = tiles[AmapTiles.key(zoom, x, y)] ?: continue
                    val left = size.width / 2f + (x - fx) * tilePx
                    val top = size.height / 2f + (y - fy) * tilePx
                    val l = left.roundToInt()
                    val t = top.roundToInt()
                    val r = (left + tilePx).roundToInt()
                    val b = (top + tilePx).roundToInt()
                    drawImage(
                        image = bmp,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(bmp.width, bmp.height),
                        dstOffset = IntOffset(l, t),
                        dstSize = IntSize(r - l, b - t),
                        colorFilter = tileFilter,
                        filterQuality = FilterQuality.Low,
                    )
                }
            }
        }

        // 整体压暗 + 上下暗角，保证叠加文字可读
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.0f to Color(0xE60A0A0A),
                    0.30f to Color(0x1F0A0A0A),
                    0.58f to Color(0x1F0A0A0A),
                    1.0f to Color(0xF50A0A0A),
                ),
            ),
        )

        // 车辆标记（地图以车辆为中心，固定居中）
        if (hasFix) {
            Box(
                Modifier.align(Alignment.Center).size(34.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Green.copy(alpha = 0.20f)))
                Box(
                    Modifier.size(14.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Green))
                }
            }
        }

        // 标题
        Row(
            Modifier.align(Alignment.TopStart).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("车辆位置", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (!hasFix) {
                Spacer(Modifier.width(8.dp))
                Text("暂无定位", color = TextDim, fontSize = 11.sp)
            } else if (stale) {
                Spacer(Modifier.width(8.dp))
                Text("休眠滞后", color = Warn, fontSize = 11.sp)
            }
        }

        // 模糊位置说明 + 时间 + 版权：不显示经纬度、不显示具体地点名
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                if (hasFix) "位置已模糊 · 约 1 km 范围" else "等待云端定位",
                color = Color.White, fontSize = 12.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (hasFix) "$ageText · © 高德地图" else "车辆位置字段为空",
                color = TextDim, fontSize = 9.sp,
            )
        }
        if (hasFix) {
            Text(
                "打开地图 ›",
                color = Green, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = 14.dp, vertical = 14.dp),
            )
        }
    }
}

private fun openInMap(context: Context, gcjLat: Double, gcjLon: Double) {
    val label = Uri.encode("我的车辆")
    val amap = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("androidamap://viewMap?sourceApplication=lynkco_diy&poiname=$label&lat=$gcjLat&lon=$gcjLon&dev=0"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(amap) }.isSuccess) return
    val geo = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("geo:$gcjLat,$gcjLon?q=$gcjLat,$gcjLon($label)"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(geo) }.isSuccess) return
    Toast.makeText(context, "未找到可用的地图应用", Toast.LENGTH_SHORT).show()
}
