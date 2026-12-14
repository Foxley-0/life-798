package com.life798.mini.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.life798.mini.MainActivity
import com.life798.mini.R

/**
 * 设备状态通知（全部走系统原生能力，不写任何厂商私有参数）。
 *
 * 走 Android 16 起的 **实时更新（Live Updates）** 通道：声明
 * `POST_PROMOTED_NOTIFICATIONS`、`setRequestPromotedOngoing(true)`、`setOngoing(true)`、
 * 给出 `contentTitle`，系统就会把这条通知提升成状态栏胶囊 / 锁屏置顶卡片。
 * 厂商想把它映射成自家的岛，是系统自己的事，App 只提供标准字段。
 *
 * 不支持实时更新的系统（Android 15 及以下、未实现该特性的 ROM）同一条通知
 * 就是普通常驻通知，功能不缺失、界面不报错。
 *
 * **两条通知必须分开用 id**：前台服务同一时刻只允许挂一条通知，淋浴和洗衣
 * 共用一个 id 时后一次 `startForeground` 会把前一条顶掉。
 */
object SessionNotify {

    /** 进行中：常驻、静默、可被提升。 */
    const val CHANNEL_RUNNING = "session_running"

    /** 结束态：本次用量与费用，会响一下。 */
    const val CHANNEL_RESULT = "session_result"

    /** 淋浴通知（有淋浴时它就是前台服务通知）。 */
    const val ID_SHOWER = 9101

    /** 洗衣通知。淋浴在跑时它是普通通知，不占前台服务那个位置。 */
    const val ID_LAUNDRY = 9103

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RUNNING,
                "设备运行中",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "淋浴、洗衣进行中时显示状态与计时"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULT,
                "用水洗衣结果",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "设备结束后提示本次用量与费用"
                setShowBadge(true)
            }
        )
    }

    /**
     * 这条通知能不能被系统提升成实时更新。
     *
     * `POST_PROMOTED_NOTIFICATIONS` 是普通权限，装了就有；但用户可以在设置里
     * 关掉实时更新，所以每次发之前问一次，别硬发。
     */
    fun canPromote(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return runCatching {
            NotificationManagerCompat.from(ctx).canPostPromotedNotifications()
        }.getOrDefault(false)
    }

    /**
     * 进行中 / 结算中：常驻、静默。
     *
     * @param startedAt 非空则挂系统计时器（秒由系统自己走，App 不刷新）；
     *   此时**不再设** `shortCriticalText` —— 文档要求二者不要并用。
     * @param shortText 静态短文案，只在没有计时器时使用。胶囊最宽 96dp，
     *   少于 7 个字符才完整显示。
     * @param iconRes 状态栏图标。淋浴传花洒、洗衣传洗衣机，空闲回落到通用水滴。
     *   系统只取 alpha 通道重新着色，所以永远只能是单色剪影。
     */
    fun buildLive(
        ctx: Context,
        channel: String,
        title: String,
        text: String,
        shortText: String?,
        startedAt: Long?,
        promote: Boolean,
        iconRes: Int = R.drawable.ic_notify_session,
    ): Notification {
        val builder = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(promote)

        if (startedAt != null) {
            builder.setWhen(startedAt).setShowWhen(true).setUsesChronometer(true)
        } else {
            builder.setShowWhen(false)
            if (!shortText.isNullOrBlank()) builder.setShortCriticalText(shortText)
        }

        val n = builder.build()
        logPromoted(n, promote)
        return n
    }

    /**
     * 结束态：本次用量与费用。
     *
     * 仍然是 ongoing + promoted —— 只有这样才能留在同一处实时更新上，
     * 换 id 或去掉 ongoing 系统会当成另一条普通通知，进不了胶囊。
     *
     * @param keepUntilAck 为 true 时一直挂在通知栏，只有用户点 [actionLabel]
     *   才会消失（洗衣用这个：衣服还在机器里，消息不能被自动收走）。
     *   为 false 时由调用方控制展示时长（淋浴是 5 秒）。
     * @param iconRes 与进行中保持一致（淋浴花洒 / 洗衣机），切换状态时图标不跳变。
     */
    fun buildEnd(
        ctx: Context,
        channel: String,
        title: String,
        text: String,
        bigText: String?,
        shortText: String,
        promote: Boolean,
        iconRes: Int = R.drawable.ic_notify_session,
        notifyId: Int = 0,
        actionLabel: String? = null,
    ): Notification {
        val builder = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShortCriticalText(shortText)
            .setRequestPromotedOngoing(promote)

        // 传 null 就保持单行：洗衣这种一句话就够，别摊开大段说明
        if (!bigText.isNullOrBlank()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
        }

        if (!actionLabel.isNullOrBlank() && notifyId != 0) {
            builder.addAction(0, actionLabel, ackIntent(ctx, notifyId))
        }

        val n = builder.build()
        logPromoted(n, promote)
        return n
    }

    private fun logPromoted(n: Notification, promote: Boolean) {
        if (!promote || Build.VERSION.SDK_INT < 36) return
        // 系统到底提没提，只有这个 flag 说了算 —— 真机验收就看这条日志
        val promoted = (n.flags and Notification.FLAG_PROMOTED_ONGOING) != 0
        AppLog.i("Notify", "实时更新 请求=true 实际提升=$promoted")
    }

    fun post(ctx: Context, id: Int, n: Notification) {
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }

    fun cancel(ctx: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(ctx).cancel(id) }
    }

    private fun openApp(ctx: Context): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            ctx,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 「知道了」：广播回 [NotifyAckReceiver] 把这条结束态收掉。 */
    private fun ackIntent(ctx: Context, notifyId: Int): PendingIntent {
        val intent = Intent(ctx, NotifyAckReceiver::class.java)
            .setAction(ACTION_ACK)
            .putExtra(EXTRA_NOTIFY_ID, notifyId)
        return PendingIntent.getBroadcast(
            ctx,
            notifyId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    const val ACTION_ACK = "com.life798.mini.action.NOTIFY_ACK"

    const val EXTRA_NOTIFY_ID = "notify_id"
}
