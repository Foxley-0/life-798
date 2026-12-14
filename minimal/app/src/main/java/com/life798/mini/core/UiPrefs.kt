package com.life798.mini.core

import android.content.Context

/**
 * 界面偏好：主题模式、配色方案、底栏样式。
 *
 * 用 SharedPreferences 而不是 DataStore —— 这些值必须在第一帧就定下来，
 * DataStore 是异步 Flow，冷启动会先闪一下默认配色再变。
 */
class UiPrefs(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences("mini_ui", Context.MODE_PRIVATE)

    var themeMode: Int
        get() = sp.getInt(KEY_THEME, 0)
        set(value) = sp.edit().putInt(KEY_THEME, value).apply()

    var accentMode: Int
        get() = sp.getInt(KEY_ACCENT, 0)
        set(value) = sp.edit().putInt(KEY_ACCENT, value).apply()

    /** 底栏样式：0 = 胶囊悬浮（默认），1 = 经典长条。 */
    var bottomBarStyle: Int
        get() = sp.getInt(KEY_BOTTOM_BAR, BOTTOM_BAR_PILL)
        set(value) = sp.edit().putInt(KEY_BOTTOM_BAR, value).apply()

    /**
     * 用户是否在通知权限说明里选过「永不提醒」。
     *
     * 只控制扫描页黄色条幅是否再出现，设置页的通知权限入口不受影响。
     */
    var notifyBannerDismissed: Boolean
        get() = sp.getBoolean(KEY_NOTIFY_BANNER_DISMISSED, false)
        set(value) = sp.edit().putBoolean(KEY_NOTIFY_BANNER_DISMISSED, value).apply()

    /** 某个平台的「未登录」提示条是否已被永久隐藏（按平台独立）。 */
    fun loginNoticeDismissed(platform: Platform): Boolean =
        sp.getBoolean(KEY_LOGIN_NOTICE_DISMISSED + platform.id, false)

    fun setLoginNoticeDismissed(platform: Platform, dismissed: Boolean) {
        sp.edit().putBoolean(KEY_LOGIN_NOTICE_DISMISSED + platform.id, dismissed).apply()
    }

    companion object {
        const val BOTTOM_BAR_PILL = 0
        const val BOTTOM_BAR_BAR = 1
        private const val KEY_THEME = "theme_mode"
        private const val KEY_ACCENT = "accent_mode"
        private const val KEY_BOTTOM_BAR = "bottom_bar_style"
        private const val KEY_NOTIFY_BANNER_DISMISSED = "notify_banner_dismissed"
        private const val KEY_LOGIN_NOTICE_DISMISSED = "login_notice_dismissed_"
    }
}
