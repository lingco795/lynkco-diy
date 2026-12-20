package com.lynkco.diy.data

import android.content.Context

/**
 * 最近一次成功拉取的车况 JSON 缓存（SharedPreferences 单条）。
 * 作用：① 冷启动先用缓存秒开，再拉云端覆盖；② 后台 Worker 只写缓存不打扰前台；
 * ③ 网络失败时回落最近一次真实数据，而不是离线样本。
 */
class StatusCache(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("status_cache", Context.MODE_PRIVATE)

    fun read(): String? = prefs.getString(KEY_JSON, null)

    fun fetchedAt(): Long = prefs.getLong(KEY_AT, 0L)

    fun write(json: String) {
        prefs.edit()
            .putString(KEY_JSON, json)
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_JSON = "json"
        const val KEY_AT = "fetched_at"
    }
}
