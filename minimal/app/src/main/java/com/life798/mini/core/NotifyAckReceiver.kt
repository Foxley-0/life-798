package com.life798.mini.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 「知道了」按钮的回调：只做一件事 —— 把对应的结束态通知收掉。
 *
 * 结束态用 ongoing 挂着（洗衣完成不能被自动收走），所以必须由用户明确确认。
 */
class NotifyAckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SessionNotify.ACTION_ACK) return
        val id = intent.getIntExtra(SessionNotify.EXTRA_NOTIFY_ID, 0)
        if (id != 0) SessionNotify.cancel(context, id)
    }
}
