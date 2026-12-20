package com.lynkco.diy.data

import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 坐标工具：车辆云端坐标为 WGS84（marsCoordinates=false）或 GCJ-02（true），
 * 高德瓦片 / 高德地图 App 使用 GCJ-02，需要时做 WGS84→GCJ-02 偏移。
 */
object Geo {
    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323
    /** 模糊网格边长：纬度方向约 1 km（0.009°）；经度方向按当前纬度折算成同样约 1 km */
    private const val FUZZY_LAT_STEP = 0.009

    /**
     * 把坐标吸附到约 1 km 网格的中心，用于界面上的模糊位置显示。
     * 卡片不再给出 5 位小数（≈1 m）的精确经纬度，地图瓦片也据此取景，
     * 静止画面无法反推 5–10 m 内的停车点；精确坐标只在用户主动「打开地图」时使用。
     */
    fun fuzzy(lat: Double, lon: Double): Pair<Double, Double> {
        val lonStep = FUZZY_LAT_STEP / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        return gridCenter(lat, FUZZY_LAT_STEP) to gridCenter(lon, lonStep)
    }

    private fun gridCenter(v: Double, step: Double): Double = (floor(v / step) + 0.5) * step

    fun outOfChina(lat: Double, lon: Double): Boolean =
        lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271

    private fun transformLat(x: Double, y: Double): Double {
        var r = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        r += (20.0 * sin(6.0 * x * Math.PI) + 20.0 * sin(2.0 * x * Math.PI)) * 2.0 / 3.0
        r += (20.0 * sin(y * Math.PI) + 40.0 * sin(y / 3.0 * Math.PI)) * 2.0 / 3.0
        r += (160.0 * sin(y / 12.0 * Math.PI) + 320.0 * sin(y * Math.PI / 30.0)) * 2.0 / 3.0
        return r
    }

    private fun transformLon(x: Double, y: Double): Double {
        var r = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        r += (20.0 * sin(6.0 * x * Math.PI) + 20.0 * sin(2.0 * x * Math.PI)) * 2.0 / 3.0
        r += (20.0 * sin(x * Math.PI) + 40.0 * sin(x / 3.0 * Math.PI)) * 2.0 / 3.0
        r += (150.0 * sin(x / 12.0 * Math.PI) + 300.0 * sin(x / 30.0 * Math.PI)) * 2.0 / 3.0
        return r
    }

    fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> {
        if (outOfChina(lat, lon)) return lat to lon
        var dLat = transformLat(lon - 105.0, lat - 35.0)
        var dLon = transformLon(lon - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * Math.PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = dLat * 180.0 / ((A * (1 - EE)) / (magic * sqrtMagic) * Math.PI)
        dLon = dLon * 180.0 / (A / sqrtMagic * cos(radLat) * Math.PI)
        return (lat + dLat) to (lon + dLon)
    }

    /** Web 墨卡托瓦片坐标（返回带小数的瓦片号，整数部分为瓦片索引） */
    fun tileFraction(lat: Double, lon: Double, z: Int): Pair<Double, Double> {
        val n = 2.0.pow(z)
        val x = (lon + 180.0) / 360.0 * n
        val latRad = Math.toRadians(lat)
        val y = (1.0 - asinh(tan(latRad)) / Math.PI) / 2.0 * n
        return x to y
    }
}
