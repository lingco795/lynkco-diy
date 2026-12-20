package com.lynkco.diy.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 2023 款 领克 03+ Racing 四驱版 · 360° 真车实拍旋转素材。
 * 30 帧透明 WebP（12°/帧，`assets/car360/00.webp … 29.webp`）：第 i 帧 = 角度 i*12°。
 * 全部为原始实拍帧（牌照已换 LYNK & CO 字标，备份 `tools/car360_src30/`），
 * 不用光流插值帧 —— 跨 12° 视差/自遮挡会让插值帧扭曲，静止与拖动都保持实拍清晰度。
 */
object Car360 {
    const val COUNT = 30
    const val ANGLE_PER_FRAME = 12
    const val FRAME_W = 860
    const val FRAME_H = 358

    /** 30 帧车辆的并集包围盒（源图像素），绘制时裁掉四周透明留白，让车在卡片里更大 */
    const val CROP_X = 12
    const val CROP_Y = 34
    const val CROP_W = 836
    const val CROP_H = 290

    /** 默认视角 84°：不拖动时固定停在第 7 帧（84° / 12°），不再自动转台 */
    const val DEFAULT_ANGLE = 84

    const val DESC = "领克 03+ Racing 四驱版 360 度实拍车模，左右拖动旋转"

    fun assetName(i: Int): String = "car360/" + i.toString().padStart(2, '0') + ".webp"

    /** 角度 → 帧号（30 帧，12°/帧；84° → 第 7 帧） */
    fun frameForAngle(deg: Int): Int = Math.floorMod(deg / ANGLE_PER_FRAME, COUNT)
}

/** 展厅浅色台面（与离线展厅同一套配色：stageA / stageB / 金色地灯） */
private val StageA = Color(0xFFF9F3EA)
private val StageB = Color(0xFFE6D7BE)
private val StageGlow = Color(0x40F4AC47)
private val StageWatermark = Color(0x0F0B1916)

/** 拖动一整圈需要的横向距离 = 卡片宽度的 86%；无自动转台（默认停在 84° 视角） */
private const val DRAG_SPAN = 0.86f
/** 惯性速度按秒指数衰减（越小滑得越久）；0.04 圈/秒（≈14.4°/秒）以下视为停稳 */
private const val FLING_DECAY = 3.4f
private const val FLING_MIN = Car360.COUNT * 0.04f            // 1.2 帧/秒（= 14.4°/秒）
private const val FLING_MAX = Car360.COUNT * 1.4f             // 42 帧/秒（1.4 圈/秒）封顶

/** 旋转动画状态（只在主线程读写；不进入 Compose 快照，避免每帧重组） */
private class Car360Motion {
    var pos = 0f      // 当前帧位置（帧为单位，可正可负、可超过一圈）
    var vel = 0f      // 惯性角速度（帧/秒）
    var dragging = false
}

/** 帧缓存：LRU 36 帧（覆盖全部 30 帧，约 44MB 上限），后台线程按需解码，主线程只读；
 *  请求的帧还没解码完时先回退到最近解出的帧，拖动再快也不会闪空。 */
private object Car360Cache {
    private val lru = object : LruCache<Int, ImageBitmap>(36) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int = 1
    }
    private var last: ImageBitmap? = null

    @Synchronized
    fun peek(i: Int): ImageBitmap? = lru.get(i) ?: last

    @Synchronized
    fun has(i: Int): Boolean = lru.get(i) != null

    @Synchronized
    fun put(i: Int, b: ImageBitmap) {
        lru.put(i, b)
        last = b
    }

    fun decode(context: Context, i: Int): ImageBitmap? = runCatching {
        context.assets.open(Car360.assetName(i)).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
    }.getOrNull()
}

/**
 * 后台解码器（单消费者，按「当前帧优先」工作）：
 * - 每次请求只记录最新目标帧并唤醒，正在处理的旧目标一旦被新目标取代就立刻切到新目标
 * - 解码顺序：目标帧 → 两侧 ±1…±8（30 帧，12°/帧，覆盖 ±96°），已缓存的跳过；同一帧不会重复解码
 * - 每解出一帧回主线程通知一次（触发一次重组刷新画面）
 */
private class Car360Loader(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    @Volatile private var target = -1
    @Volatile private var onLoaded: (() -> Unit)? = null

    init {
        scope.launch {
            for (sig in signal) {
                while (isActive) {
                    val center = target
                    var superseded = false
                    for (d in ORDER) {
                        if (target != center) { superseded = true; break }
                        val f = Math.floorMod(center + d, Car360.COUNT)
                        if (!Car360Cache.has(f)) {
                            val bmp = Car360Cache.decode(context, f)
                            if (bmp != null) Car360Cache.put(f, bmp)
                            withContext(Dispatchers.Main.immediate) { onLoaded?.invoke() }
                        }
                        if (target != center) { superseded = true; break }
                    }
                    if (!superseded) break
                }
            }
        }
    }

    fun request(center: Int, onLoaded: () -> Unit) {
        this.onLoaded = onLoaded
        target = center
        signal.trySend(Unit)
    }

    fun close() {
        scope.cancel()
    }
}

/** 解码顺序：目标帧 → 两侧由近到远 */
private val ORDER: IntArray = IntArray(1 + 2 * 8) { k ->
    when {
        k == 0 -> 0
        k % 2 == 1 -> (k + 1) / 2
        else -> -(k / 2)
    }
}

/**
 * 360° 旋转舞台：自带展厅背景 + 转台阴影 + 车模，铺满调用方给的区域。
 * - 默认停在 [initialAngle] 视角（84° = 第 7 帧），不自动旋转
 * - 左右拖动旋转（竖直滑动不拦截，交给外层列表滚动），松手后按拖动速度惯性滑行衰减、停在哪个实拍帧就停在哪
 * - 30 帧全部为原始实拍（12°/帧），不需要吸附、也没有插值帧，拖动与静止画面都清晰
 * - 停稳后完全静止、不跑帧时钟（[active] 为 false 时同样停帧，不耗电）
 */
@Composable
fun Car360View(
    active: Boolean,
    modifier: Modifier = Modifier,
    initialAngle: Int = Car360.DEFAULT_ANGLE,
    onFrame: (Int) -> Unit = {},
    onInteract: () -> Unit = {},
) {
    val context = LocalContext.current
    val startFrame = remember { Car360.frameForAngle(initialAngle) }
    val motion = remember { Car360Motion().also { it.pos = startFrame.toFloat() } }
    val frame = remember { mutableIntStateOf(startFrame) }
    var tick by remember { mutableIntStateOf(0) }
    var flingId by remember { mutableIntStateOf(0) }
    val frameCb by rememberUpdatedState(onFrame)
    val interactCb by rememberUpdatedState(onInteract)
    val loader = remember { Car360Loader(context.applicationContext) }
    DisposableEffect(loader) { onDispose { loader.close() } }

    // 帧到达计数（tick）参与 remember 键：新帧解码完成后触发一次重组
    val framesVersion = tick
    val bitmap = remember(frame.intValue, framesVersion) { Car360Cache.peek(frame.intValue) }
    val textMeasurer = rememberTextMeasurer()

    // 目标帧改变：当前帧立即解码，随后按邻近顺序预取 ±8 帧（12°/帧，覆盖 ±96°；默认帧放最前，保证首屏最快出图）
    LaunchedEffect(frame.intValue) {
        loader.request(frame.intValue, onLoaded = { tick++ })
    }

    // 帧位置推进（拖动 / 惯性共用）
    fun push(p: Float) {
        motion.pos = p
        val f = Math.floorMod(p.roundToInt(), Car360.COUNT)
        if (frame.intValue != f) {
            frame.intValue = f
            frameCb(f)
        }
    }

    // 惯性滑行帧时钟：只在松手带速度时启动（flingId 递增触发），滑到停稳即退出，静止时零帧回调
    LaunchedEffect(active, flingId) {
        if (!active || flingId == 0) return@LaunchedEffect
        var last = 0L
        while (isActive && !motion.dragging && abs(motion.vel) > FLING_MIN) {
            withFrameNanos { now ->
                if (last != 0L && !motion.dragging) {
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    motion.vel *= exp(-FLING_DECAY * dt)
                    push(motion.pos + motion.vel * dt)
                    if (abs(motion.vel) <= FLING_MIN) motion.vel = 0f
                }
                last = now
            }
        }
    }

    val gesture = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            motion.vel = 0f
            // 只识别横向拖动：纵向滑动超过阈值前就会放行给外层滚动
            val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
            if (slop == null) return@awaitEachGesture

            motion.dragging = true
            interactCb()

            val framesPerPx = Car360.COUNT / (DRAG_SPAN * size.width.coerceAtLeast(1))
            var lastX = slop.position.x
            var lastT = slop.uptimeMillis
            var velPx = 0f
            // 越过触摸阈值前手指已滑过的那一小段也计入旋转
            push(motion.pos + (slop.position.x - down.position.x) * framesPerPx)

            // 手动跟踪横向位移（同时记录时间戳，用于松手瞬间的甩尾速度）
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    change.consume()
                    break
                }
                val dx = change.position.x - lastX
                val dt = (change.uptimeMillis - lastT).coerceAtLeast(1L)
                val inst = dx / (dt / 1000f)
                velPx = velPx * 0.55f + inst * 0.45f
                lastX = change.position.x
                lastT = change.uptimeMillis
                if (dx != 0f) {
                    push(motion.pos + dx * framesPerPx)
                    change.consume()
                }
            }

            motion.dragging = false
            // 松手前手指已停住，或速度太慢：不甩尾；否则启动惯性滑行（按松手速度衰减，停在哪个实拍帧就停在哪）
            val idleMs = SystemClock.uptimeMillis() - lastT
            motion.vel = if (idleMs > 90L || abs(velPx) < 120f) 0f else (velPx * framesPerPx).coerceIn(-FLING_MAX, FLING_MAX)
            if (abs(motion.vel) > FLING_MIN) flingId++
        }
    }

    Canvas(
        modifier
            .fillMaxSize()
            .then(gesture)
            .semantics { contentDescription = Car360.DESC },
    ) {
        drawStage()
        drawWatermark(textMeasurer)
        drawSheen()
        val bmp = bitmap ?: return@Canvas
        // 按裁切后的包围盒等比适配，垂直中心略低于卡片中心（上方留给标题、下方留给状态条）
        val s = min(size.width / Car360.CROP_W, size.height / Car360.CROP_H)
        val dw = Car360.CROP_W * s
        val dh = Car360.CROP_H * s
        val left = (size.width - dw) / 2f
        val top = size.height * 0.53f - dh / 2f
        drawFloorShadow(left + dw / 2f, top + dh * 0.955f, dw * 0.43f, dh * 0.075f)
        drawImage(
            image = bmp,
            srcOffset = IntOffset(Car360.CROP_X, Car360.CROP_Y),
            srcSize = IntSize(Car360.CROP_W, Car360.CROP_H),
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }
}

/** 展厅底色：暖白 → 浅驼线性渐变 + 金色地灯晕光 */
private fun DrawScope.drawStage() {
    drawRect(Brush.linearGradient(listOf(StageA, StageB), start = Offset.Zero, end = Offset(size.width, size.height)))
    drawRect(
        Brush.radialGradient(
            colors = listOf(StageGlow, Color.Transparent),
            center = Offset(size.width * 0.5f, size.height * 0.46f),
            radius = size.width * 0.62f,
        ),
    )
}

/** 台面右侧的隐约「03」大号水印 */
private fun DrawScope.drawWatermark(measurer: androidx.compose.ui.text.TextMeasurer) {
    val layout = measurer.measure(
        text = "03",
        style = TextStyle(fontSize = 118.sp, fontWeight = FontWeight.Black, letterSpacing = (-5).sp, color = StageWatermark),
    )
    drawText(layout, topLeft = Offset(size.width - layout.size.width * 0.9f, size.height * 0.14f))
}

/** 顶部一道柔和天光 */
private fun DrawScope.drawSheen() {
    drawRect(
        Brush.verticalGradient(
            colors = listOf(Color(0x38FFFFFF), Color.Transparent),
            startY = 0f,
            endY = size.height * 0.30f,
        ),
    )
}

/** 转台地面阴影：压扁的径向渐变椭圆，让车「落」在台面上 */
private fun DrawScope.drawFloorShadow(cx: Float, cy: Float, rx: Float, ry: Float) {
    if (rx <= 0f || ry <= 0f) return
    val ratio = (ry / rx).coerceIn(0.04f, 1f)
    scale(scaleX = 1f, scaleY = ratio, pivot = Offset(cx, cy)) {
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(0f to Color(0x42000000), 0.55f to Color(0x26000000), 1f to Color(0x00000000)),
                center = Offset(cx, cy),
                radius = rx,
            ),
            radius = rx,
            center = Offset(cx, cy),
        )
    }
}
