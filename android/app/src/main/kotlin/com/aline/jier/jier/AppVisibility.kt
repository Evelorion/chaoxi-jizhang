package com.aline.jier.jier

import android.content.Context

/**
 * App 是否在前台。
 *
 * 只用来决定"要不要弹后台提醒"：前台时队列会马上被消化，提醒纯属打扰；
 * 后台/锁屏时才值得叫用户回来。
 * 进程被系统杀掉时没人写 false，所以超过两分钟就当它不在前台。
 */
object AppVisibility {
    private const val PREFS_NAME = "jier_app_state"
    private const val KEY_FOREGROUND = "foreground"
    private const val KEY_UPDATED_AT = "updated_at"
    private const val STALE_MS = 2 * 60 * 1000L

    fun setForeground(context: Context, foreground: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FOREGROUND, foreground)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    fun isForeground(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_FOREGROUND, false)) return false
        val updatedAt = prefs.getLong(KEY_UPDATED_AT, 0L)
        return System.currentTimeMillis() - updatedAt <= STALE_MS
    }
}
