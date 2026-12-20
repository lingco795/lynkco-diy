package com.lynkco.diy.domain

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 车况模型，字段对应 status/latest 的 data 分段，详见《领克车况字段映射.md》。
 * 枚举语义（0=关/1=开或锁）由实测推断，正式版应通过控车后状态翻转再确认。
 */
data class VehicleState(
    val updateTime: Long = 0L,
    val rangeKm: Int = 0,
    val fuelPct: Int = 0,
    val fuelLiters: Double = 0.0,
    val odometerKm: Double = 0.0,
    val interiorTemp: Double = 0.0,
    val pm25: Int = 0,
    val engineStatus: Int = 0,
    val preClimate: Boolean = false,
    val blower: Boolean = false,
    val drvHeatLv: Int = 0,
    val passHeatLv: Int = 0,
    val drvVent: Int = 0,
    val passVent: Int = 0,
    val steerWheelHeat: Int = 0,
    val centralLock: Int = 0,
    val doorsOpen: List<Int> = listOf(0, 0, 0, 0),
    val trunkOpen: Int = 0,
    val hoodOpen: Int = 0,
    val tankFlap: Int = 0,
    val windows: List<Int> = listOf(0, 0, 0, 0),
    val sunroof: Int = 0,
    val tirePressure: List<Double> = listOf(0.0, 0.0, 0.0, 0.0),
    val tireTemp: List<Double> = listOf(0.0, 0.0, 0.0, 0.0),
    val voltage: Double = 0.0,
    val daysToService: Int = 0,
    val distanceToService: Int = 0,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val marsCoordinates: Boolean = false,
    val posCanBeTrusted: Boolean = false,
    val trip1: Double = 0.0,
    val trip2: Double = 0.0,
    val avgFuel: Double = 0.0,
    val avgSpeed: Int = 0,
    // 阶段 3 补全：门锁、驻车、油液、后排座椅
    val doorLocks: List<Int> = listOf(0, 0, 0, 0),
    val trunkLocked: Int = 0,
    val epb: Int = 0,
    val coolantTemp: Double = 0.0,
    val coolantLevel: Int = 0,
    val brakeFluidLevel: Int = 0,
    val washerFluidLevel: Int = 0,
    val oilLevel: Int = 0,
    val rlHeatLv: Int = 0,
    val rrHeatLv: Int = 0,
    val rlVent: Int = 0,
    val rrVent: Int = 0,
    val defrost: Boolean = false,
) {
    val updatedText: String
        get() = if (updateTime > 0) SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(updateTime)) else "--"

    val updatedShort: String
        get() = if (updateTime > 0) SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(updateTime)) else "--"

    val ageMinutes: Long
        get() = if (updateTime > 0) ((System.currentTimeMillis() - updateTime) / 60000).coerceAtLeast(0) else -1

    /** 相对时间："刚刚" / "N 分钟前" / "N 小时前" */
    val ageText: String
        get() {
            val m = ageMinutes
            return when {
                m < 0 -> "未知"
                m < 1 -> "刚刚"
                m < 60 -> "${m} 分钟前"
                else -> "${m / 60} 小时 ${m % 60} 分钟前"
            }
        }

    /** T-Box 休眠阈值：实测车辆休眠时 updateTime 停在最后一次上报，超过 15 分钟视为滞后 */
    val isStale: Boolean get() = ageMinutes < 0 || ageMinutes >= STALE_MINUTES

    val locked: Boolean get() = centralLock == 1
    val allClosed: Boolean get() = doorsOpen.all { it == 0 } && trunkOpen == 0 && hoodOpen == 0
    val windowsClosed: Boolean get() = windows.all { it == 0 } && sunroof == 0

    companion object {
        const val STALE_MINUTES = 15L

        fun fromJson(text: String): VehicleState {
            val root = JSONObject(text)
            val d = root.optJSONObject("data") ?: error("响应缺少 data: ${text.take(200)}")
            val b = d.optJSONObject("basic") ?: JSONObject()
            val r = d.optJSONObject("runningStatus") ?: JSONObject()
            val c = d.optJSONObject("climateStatus") ?: JSONObject()
            val s = d.optJSONObject("drivingSafetyStatus") ?: JSONObject()
            val m = d.optJSONObject("additionalMaintenanceStatus") ?: JSONObject()
            val p = b.optJSONObject("position") ?: JSONObject()
            val pol = d.optJSONObject("pollutionStatus") ?: JSONObject()

            fun four(prefix: String, obj: JSONObject) = listOf(
                obj.optDouble(prefix + "Driver", 0.0),
                obj.optDouble(prefix + "Passenger", 0.0),
                obj.optDouble(prefix + "DriverRear", 0.0),
                obj.optDouble(prefix + "PassengerRear", 0.0),
            )

            return VehicleState(
                updateTime = d.optString("updateTime", "0").toLongOrNull() ?: 0L,
                rangeKm = b.optInt("distanceToEmpty", 0),
                fuelPct = r.optInt("fuelLevelPct", 0),
                fuelLiters = r.optDouble("fuelLevel", 0.0),
                odometerKm = m.optDouble("odometer", 0.0),
                interiorTemp = c.optDouble("interiorTemp", 0.0),
                pm25 = pol.optInt("interiorPM25Level", 0),
                engineStatus = b.optInt("engineStatus", 0),
                preClimate = c.optBoolean("preClimateActive", false),
                blower = c.optBoolean("airBlowerActive", false),
                drvHeatLv = c.optInt("drvHeatLv", 0),
                passHeatLv = c.optInt("passHeatLv", 0),
                drvVent = c.optInt("drvVentDetail", 0),
                passVent = c.optInt("passVentDetail", 0),
                steerWheelHeat = c.optInt("steerWhlHeatingSts", 0),
                centralLock = s.optInt("centralLockingStatus", 0),
                doorsOpen = listOf(
                    s.optInt("doorOpenStatusDriver", 0), s.optInt("doorOpenStatusPassenger", 0),
                    s.optInt("doorOpenStatusDriverRear", 0), s.optInt("doorOpenStatusPassengerRear", 0),
                ),
                trunkOpen = s.optInt("trunkOpenStatus", 0),
                hoodOpen = s.optInt("engineHoodOpenStatus", 0),
                tankFlap = s.optInt("tankFlapStatus", 0),
                windows = listOf(
                    c.optInt("winPosDriver", 0), c.optInt("winPosPassenger", 0),
                    c.optInt("winPosDriverRear", 0), c.optInt("winPosPassengerRear", 0),
                ),
                sunroof = c.optInt("sunroofPos", 0),
                tirePressure = four("tyreStatus", m),
                tireTemp = four("tyreTemp", m),
                voltage = m.optDouble("voltage", 0.0),
                daysToService = m.optInt("daysToService", 0),
                distanceToService = m.optInt("distanceToService", 0),
                latitude = p.optDouble("latitude", 0.0),
                longitude = p.optDouble("longitude", 0.0),
                marsCoordinates = p.optString("marsCoordinates", "false") == "true",
                posCanBeTrusted = p.optString("posCanBeTrusted", "false") == "true",
                trip1 = r.optDouble("tripMeter1", 0.0),
                trip2 = r.optDouble("tripMeter2", 0.0),
                avgFuel = r.optDouble("aveFuelConsumption", 0.0),
                avgSpeed = r.optInt("avgSpeed", 0),
                doorLocks = listOf(
                    s.optInt("doorLockStatusDriver", 0), s.optInt("doorLockStatusPassenger", 0),
                    s.optInt("doorLockStatusDriverRear", 0), s.optInt("doorLockStatusPassengerRear", 0),
                ),
                trunkLocked = s.optInt("trunkLockStatus", 0),
                epb = s.optInt("electricParkBrakeStatus", 0),
                coolantTemp = r.optDouble("engineCoolantTemperature", 0.0),
                coolantLevel = r.optInt("engineCoolantLevelStatus", 0),
                brakeFluidLevel = m.optInt("brakeFluidLevelStatus", 0),
                washerFluidLevel = m.optInt("washerFluidLevelStatus", 0),
                oilLevel = r.optInt("engineOilLevelStatus", 0),
                rlHeatLv = c.optInt("rlHeatLv", 0),
                rrHeatLv = c.optInt("rrHeatLv", 0),
                rlVent = c.optInt("rlVentDetail", 0),
                rrVent = c.optInt("rrVentDetail", 0),
                defrost = c.optBoolean("defrost", false),
            )
        }
    }
}
