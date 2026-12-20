package com.lynkco.diy.data

import com.lynkco.diy.domain.VehicleState
import org.json.JSONArray
import org.json.JSONObject

/**
 * 控车指令，与《领克控车指令速查.md》逐条对应（均来自官方 App 4.3.0 真机抓包）。
 *
 * - [body]：POST /remoteControl/control 的 JSON 请求体，同时参与 X-SIGNATURE 的 Body 段计算
 * - [verify]：用 status/latest 判断车况是否已翻转到指令预期（抓包实测的翻转值见各条注释）
 * - [optimistic]：确认后立即反映到界面，失败/超时由上层回滚
 * - [checkStatus]：寻车/闪灯没有对应车况字段，不校验状态翻转
 *
 * 引擎启动/熄火按要求不实现；座椅加热/通风关闭、副驾座椅未在抓包中出现，前者不提供，后者按
 * 主驾参数对称推断（front-right）并在确认框标注「未实测」。
 */
sealed class ControlCommand(val label: String) {

    /** 请求体 JSON 字符串 */
    abstract fun body(): String

    /** 车辆当前是否已处于目标状态（已处于时下发后不必等状态翻转） */
    open fun alreadyInTarget(s: VehicleState): Boolean = false

    /** 状态校验：true 表示 status/latest 已翻转到指令预期 */
    open fun verify(s: VehicleState): Boolean = true

    /** 乐观更新：点击确认后立即反映到界面 */
    open fun optimistic(s: VehicleState): VehicleState = s

    /** 是否需要轮询 status/latest 校验翻转 */
    open val checkStatus: Boolean = true

    /** 确认框中的补充提示 */
    open val confirmHint: String = ""

    /** 是否为真机抓包实测过的指令（false = 按同源参数推断，确认框会注明） */
    open val captured: Boolean = true

    // ───────────────────────── 车门 ─────────────────────────

    /** 解锁 RDU / door=all；实测 centralLockingStatus 1 → 0 */
    class Unlock : ControlCommand("解锁") {
        override fun body() = buildBody("start", "RDU", setting(listOf("door" to "all")))
        override fun alreadyInTarget(s: VehicleState) = !s.locked
        override fun verify(s: VehicleState) = !s.locked
        override fun optimistic(s: VehicleState) = s.copy(centralLock = 0)
        override val confirmHint = "将解除全部车门锁定"
    }

    /** 上锁 RDL / door=all；实测 centralLockingStatus 0 → 1 */
    class Lock : ControlCommand("上锁") {
        override fun body() = buildBody("start", "RDL", setting(listOf("door" to "all")))
        override fun alreadyInTarget(s: VehicleState) = s.locked
        override fun verify(s: VehicleState) = s.locked
        override fun optimistic(s: VehicleState) = s.copy(centralLock = 1)
        override val confirmHint = "上锁后 NFC 卡片钥匙将禁用，需解锁后恢复"
    }

    // ───────────────────────── 寻车 / 闪灯 ─────────────────────────

    /** 寻车 RHL / rhl=horn-light-flash；command 为空串，无 operationScheduling */
    class FindCar : ControlCommand("寻车") {
        override fun body() = buildBody("", "RHL", setting(listOf("rhl" to "horn-light-flash")))
        override val checkStatus = false
        override val confirmHint = "车辆将闪灯并鸣笛，适合在地库找车"
    }

    /** 闪灯 RHL / rhl=light-flash（地图页「闪灯」按钮） */
    class FlashLight : ControlCommand("闪灯") {
        override fun body() = buildBody("", "RHL", setting(listOf("rhl" to "light-flash")))
        override val checkStatus = false
        override val confirmHint = "车辆只闪灯不鸣笛"
    }

    // ───────────────────────── 车窗 RWS ─────────────────────────

    /** 一键透气 RWS start / target=ventilate；实测 winPos 0 → 8（四窗微开） */
    class WindowVentilate : ControlCommand("一键透气") {
        override fun body() = buildBody("start", "RWS", setting(listOf("target" to "ventilate")))
        override fun alreadyInTarget(s: VehicleState) = s.windows.any { it > 0 }
        override fun verify(s: VehicleState) = s.windows.any { it > 0 }
        override fun optimistic(s: VehicleState) = s.copy(windows = s.windows.map { if (it == 0) 8 else it })
        override val confirmHint = "四车窗微开通风（8%）"
    }

    /** 车窗全开 RWS start / target=window；实测 winPos 8 → 100 */
    class WindowOpen : ControlCommand("车窗全开") {
        override fun body() = buildBody("start", "RWS", setting(listOf("target" to "window")))
        override fun alreadyInTarget(s: VehicleState) = s.windows.all { it >= FULL_OPEN }
        override fun verify(s: VehicleState) = s.windows.all { it >= FULL_OPEN }
        override fun optimistic(s: VehicleState) = s.copy(windows = List(4) { FULL_OPEN })
        override val confirmHint = "四车窗全部打开"
    }

    /** 关窗 RWS stop / target=window（微开、全开都用它关）；实测 winPos → 0 */
    class WindowClose : ControlCommand("关闭车窗") {
        override fun body() = buildBody("stop", "RWS", setting(listOf("target" to "window")))
        override fun alreadyInTarget(s: VehicleState) = s.windowsClosed
        override fun verify(s: VehicleState) = s.windowsClosed
        override fun optimistic(s: VehicleState) = s.copy(windows = List(4) { 0 }, sunroof = 0)
        override val confirmHint = "关闭四车窗与天窗"
    }

    // ───────────────────────── 空调 / 座椅 RCE ─────────────────────────

    /** 空调开启（极速降温 15.5°C / 极速升温 28.5°C 只是 temp 不同）；实测 preClimateActive false → true */
    class ClimateOn(val temp: Double) : ControlCommand(
        if (temp <= 20.0) "极速降温 ${tempText(temp)}°C" else "极速升温 ${tempText(temp)}°C"
    ) {
        override fun body() = buildBody(
            "start", "RCE",
            setting(
                listOf("rce.conditioner" to "1", "rce.temp" to tempText(temp)),
                duration = 90,
            ),
        )
        override fun alreadyInTarget(s: VehicleState) = s.preClimate
        override fun verify(s: VehicleState) = s.preClimate
        override fun optimistic(s: VehicleState) = s.copy(preClimate = true)
        override val confirmHint = "远程开启空调，约 15 分钟后自动关闭"
    }

    /** 空调关闭 RCE stop / rce.conditioner=1，不带 operationScheduling；实测 preClimateActive true → false */
    object ClimateOff : ControlCommand("关闭空调") {
        override fun body() = buildBody("stop", "RCE", setting(listOf("rce.conditioner" to "1")))
        override fun alreadyInTarget(s: VehicleState) = !s.preClimate
        override fun verify(s: VehicleState) = !s.preClimate
        override fun optimistic(s: VehicleState) = s.copy(preClimate = false)
        override val confirmHint = "关闭远程空调"
    }

    /** 座椅加热 RCE start / rce.conditioner=3, rce.level, rce.heat=front-left|front-right；校验 drvHeatLv / passHeatLv */
    class SeatHeat(val frontLeft: Boolean = true, val level: Int = 3) : ControlCommand(
        (if (frontLeft) "主驾" else "副驾") + "座椅加热 $level 档"
    ) {
        override fun body() = buildBody(
            "start", "RCE",
            setting(
                listOf(
                    "rce.conditioner" to "3",
                    "rce.level" to level.toString(),
                    "rce.heat" to if (frontLeft) "front-left" else "front-right",
                ),
                duration = 90,
            ),
        )
        override fun alreadyInTarget(s: VehicleState) = if (frontLeft) s.drvHeatLv >= level else s.passHeatLv >= level
        override fun verify(s: VehicleState) = if (frontLeft) s.drvHeatLv > 0 else s.passHeatLv > 0
        override fun optimistic(s: VehicleState) =
            if (frontLeft) s.copy(drvHeatLv = level) else s.copy(passHeatLv = level)
        override val confirmHint = "远程启动座椅加热，约 15 分钟后自动关闭；连续远程启动超 2 次会被车端拒绝"
        override val captured = frontLeft
    }

    /** 座椅通风 RCE start / rce.conditioner=4, rce.level, rce.ventilation=front-left|front-right */
    class SeatVent(val frontLeft: Boolean = true, val level: Int = 3) : ControlCommand(
        (if (frontLeft) "主驾" else "副驾") + "座椅通风 $level 档"
    ) {
        override fun body() = buildBody(
            "start", "RCE",
            setting(
                listOf(
                    "rce.conditioner" to "4",
                    "rce.level" to level.toString(),
                    "rce.ventilation" to if (frontLeft) "front-left" else "front-right",
                ),
                duration = 90,
            ),
        )
        override fun alreadyInTarget(s: VehicleState) = if (frontLeft) s.drvVent >= level else s.passVent >= level
        override fun verify(s: VehicleState) = if (frontLeft) s.drvVent > 0 else s.passVent > 0
        override fun optimistic(s: VehicleState) =
            if (frontLeft) s.copy(drvVent = level) else s.copy(passVent = level)
        override val confirmHint = "远程启动座椅通风，约 15 分钟后自动关闭；连续远程启动超 2 次会被车端拒绝"
        override val captured = frontLeft
    }

    // ───────────────────────── 座舱通风 RCC ─────────────────────────

    /** 座舱通风 RCC start / rcc.conditioner=50, rcc.ventilation=0, duration=6（分钟级）；实测 blower false → true，约 2 分钟自动关 */
    object CabinVent : ControlCommand("座舱通风") {
        override fun body() = buildBody(
            "start", "RCC",
            setting(
                listOf("rcc.conditioner" to "50", "rcc.ventilation" to "0"),
                duration = 6,
            ),
        )
        override fun alreadyInTarget(s: VehicleState) = s.blower
        override fun verify(s: VehicleState) = s.blower
        override fun optimistic(s: VehicleState) = s.copy(blower = true)
        override val confirmHint = "换气模式，开启约 1 分钟后自动关闭"
    }

    companion object {
        /** 抓包中车窗全开时的 winPos 值 */
        const val FULL_OPEN = 100

        /** 首页「空调」快捷按钮默认温度 */
        const val QUICK_TEMP = 15.5

        fun tempText(temp: Double): String =
            if (temp == temp.toInt().toDouble()) temp.toInt().toString() else temp.toString()

        private fun setting(params: List<Pair<String, String>>, duration: Int? = null): JSONObject {
            val setting = JSONObject()
            if (duration != null) setting.put("operationScheduling", JSONObject().put("duration", duration))
            setting.put("serviceParameters", JSONArray().apply {
                params.forEach { (k, v) -> put(JSONObject().put("key", k).put("value", v)) }
            })
            return setting
        }

        private fun buildBody(command: String, serviceId: String, setting: JSONObject): String =
            JSONObject()
                .put("command", command)
                .put("serviceId", serviceId)
                .put("setting", setting)
                .toString()

        /** 「更多车控」面板的全部指令（顺序与展示分组一致） */
        fun all(): List<ControlCommand> = listOf(
            Unlock(), Lock(),
            WindowVentilate(), WindowOpen(), WindowClose(),
            ClimateOn(15.5), ClimateOn(28.5), ClimateOff,
            SeatHeat(true, 3), SeatVent(true, 3), SeatHeat(false, 3), SeatVent(false, 3),
            FindCar(), FlashLight(), CabinVent,
        )
    }
}
