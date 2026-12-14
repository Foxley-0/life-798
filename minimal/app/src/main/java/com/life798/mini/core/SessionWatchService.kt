package com.life798.mini.core

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.life798.mini.R
import com.life798.mini.core.laundry.LaundryPhase
import com.life798.mini.core.laundry.LaundryReading
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.net.PangguaiApi
import com.life798.mini.net.PangguaiWasherApi
import com.life798.mini.net.SettleBill
import com.life798.mini.net.WaterApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * 设备看护（前台服务）。
 *
 * 「有卡片就保活」：只要还有淋浴会话、或者还有洗衣在跑，这个服务就一直在，
 * 系统通知栏里就有一条常驻通知。全部结束才退出。
 *
 * 三件事：
 * 1. 淋浴：每分钟问一次 798 设备还在不在出水，顺便把「已用 X 分」刷上去
 * 2. 洗衣：每分钟拉一次 `/order/detail`，自己维护状态（不依赖界面存活）
 * 3. 两个都结束后：结算 → 结束态通知（用量 + 费用）停留 5 秒后自动收掉
 *
 * 通知走 Android 原生实时更新，见 [SessionNotify]。淋浴和洗衣用不同 id，
 * 各走各的，不会互相顶掉。
 */
class SessionWatchService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val api = WaterApi()
    private val washerApi by lazy { PangguaiWasherApi(PangguaiApi(this)) }

    private lateinit var sessionStore: DeviceSessionStore
    private lateinit var laundryStore: PangguaiLaundryStore
    private lateinit var sessionPrefs: PlatformSessionStore

    private var watchJob: Job? = null

    /** 结束态要停留几秒，到点直接 cancel，靠主线程 Handler 计时（不随服务协程被取消）。 */
    private val handler = Handler(Looper.getMainLooper())

    /** 当前占着前台服务那条通知的 id。 */
    private var fgId = 0

    /**
     * 正在结算（轮询账单）。
     *
     * 结算期间绝不能被「洗衣状态刷新」之类的新启动打断 —— 打断一次，这笔的
     * 费用通知就没了，而且会话已经清掉，没有第二次机会。所以新的启动请求直接忽略。
     */
    @Volatile
    private var settling = false

    /** 上一轮还在跑的洗衣会话，用来识别「这一轮结束了」。 */
    private val seenRunning = mutableSetOf<String>()

    /** 没登录只在日志里说一次，别每分钟刷。 */
    private var laundryTokenWarned = false

    /** 洗衣结束态发出的时刻：退出前要按它把 5 秒停留补满。 */
    private var lastLaundryEndAt = 0L

    override fun onCreate() {
        super.onCreate()
        sessionStore = DeviceSessionStore(this, Platform.HUI798)
        laundryStore = PangguaiLaundryStore(this)
        sessionPrefs = PlatformSessionStore(this)
        SessionNotify.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val shower = sessionStore.load()
        val laundry = runningLaundry()

        if (shower == null && laundry.isEmpty()) {
            // startForegroundService 要求 5 秒内必须进前台，先顶上再退
            if (!promoteFg(SessionNotify.ID_SHOWER, idleNotification())) {
                AppLog.e(TAG, "进前台失败，服务退出")
                shutdown()
                return START_NOT_STICKY
            }
            AppLog.i(TAG, "没有正在运行的设备，服务退出")
            shutdown()
            return START_NOT_STICKY
        }

        if (settling) {
            AppLog.i(TAG, "结算进行中，忽略这次启动请求")
            return START_STICKY
        }

        if (watchJob?.isActive == true && intent?.action != ACTION_FINISH) {
            // 已经在看护：只把通知刷成最新状态，不重启循环
            render(shower, laundry, unknown = false)
            return START_STICKY
        }

        watchJob?.cancel()

        if (intent?.action == ACTION_FINISH && shower != null) {
            // 界面里点了关水：直接进结算，通知不闪断
            if (!promoteFg(SessionNotify.ID_SHOWER, endingNotification(shower))) {
                AppLog.e(TAG, "进前台失败，放弃这次结算请求")
                shutdown()
                return START_NOT_STICKY
            }
            watchJob = scope.launch {
                if (handleShowerEnd(shower)) watch()
            }
            return START_NOT_STICKY
        }

        if (!render(shower, laundry, unknown = false)) {
            AppLog.e(TAG, "进前台失败，服务退出")
            shutdown()
            return START_NOT_STICKY
        }
        watchJob = scope.launch { watch() }
        AppLog.i(TAG, "开始看护 shower=${shower?.deviceId ?: "-"} laundry=${laundry.size}")
        return START_STICKY
    }

    override fun onDestroy() {
        watchJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------- 看护循环 ----------------

    private suspend fun watch() {
        var unknown = false
        // 连续几次看到「没出水」。启动瞬间设备可能还没起水，一次结论不足以下判断
        var notRunningStreak = 0
        while (coroutineContext.isActive) {
            val shower = sessionStore.load()
            if (shower != null) {
                val token = token()
                if (token == null) {
                    if (!unknown) AppLog.w(TAG, "没有 798 登录态，无法核对设备状态")
                    unknown = true
                } else {
                    when (val r = api.devStatus(token, shower.deviceId)) {
                        is ApiResult.Ok -> {
                            val st = r.data
                            // 任一方没有时间就只看出水状态，不硬判
                            val sameSession = shower.sessionTime == null ||
                                st.sessionTime == null ||
                                shower.sessionTime == st.sessionTime
                            when {
                                // 会话身份证变了：这一单已经结束，别人开了新的一次
                                !sameSession -> {
                                    AppLog.i(TAG, "会话已换人 running=${st.running} → 结算")
                                    unknown = false
                                    notRunningStreak = 0
                                    if (!handleShowerEnd(shower)) return
                                    continue
                                }

                                st.running -> {
                                    if (unknown) AppLog.i(TAG, "状态恢复")
                                    unknown = false
                                    notRunningStreak = 0
                                }

                                else -> {
                                    notRunningStreak++
                                    val graceOver =
                                        System.currentTimeMillis() - shower.startedAt > START_GRACE_MS
                                    if (notRunningStreak >= 2 || graceOver) {
                                        AppLog.i(TAG, "设备已停（第 $notRunningStreak 次确认）→ 结算")
                                        unknown = false
                                        notRunningStreak = 0
                                        if (!handleShowerEnd(shower)) return
                                        continue
                                    }
                                    AppLog.i(TAG, "首次看到未出水，疑似刚启动，下一轮再确认")
                                }
                            }
                        }

                        is ApiResult.Err -> {
                            // 网络失败不代表水停了：不清会话，只在通知上标一下
                            if (!unknown) AppLog.w(TAG, "状态查询失败: ${r.message}")
                            unknown = true
                        }
                    }
                }
            }

            val running = pollLaundry()
            val leftShower = sessionStore.load()
            if (leftShower == null && running.isEmpty()) {
                // 洗衣刚结束：结束态要留在通知栏等用户确认，退出时只解绑不删除
                val keepEnd = fgId == SessionNotify.ID_LAUNDRY &&
                    System.currentTimeMillis() - lastLaundryEndAt < END_ACK_WINDOW_MS
                AppLog.i(TAG, "没有在跑的设备，服务退出 detach=$keepEnd")
                return shutdown(detach = keepEnd)
            }
            render(leftShower, running, unknown)
            delay(POLL_INTERVAL_MS)
        }
    }

    // ---------------- 淋浴结算 ----------------

    /**
     * 结算流程：结算中 → 轮询账单 → 结束态（用量 + 费用）→ 停留 5 秒。
     *
     * @return true 表示洗衣还在跑，服务继续看护；false 表示已经收工。
     */
    private suspend fun handleShowerEnd(session: DeviceSession): Boolean {
        if (settling) {
            AppLog.i(TAG, "已经在结算，跳过重复请求")
            return false
        }
        settling = true
        try {
            promoteFg(SessionNotify.ID_SHOWER, endingNotification(session))
            val endedAt = System.currentTimeMillis()

            // 只清「自己看的这一次」：用户可能已经立刻开了下一台，别把新会话清掉
            val stored = sessionStore.load()
            if (stored != null &&
                stored.deviceId == session.deviceId &&
                stored.startedAt == session.startedAt
            ) {
                sessionStore.clear()
            }
            sendBroadcast(
                Intent(ACTION_SESSION_ENDED)
                    .setPackage(packageName)
                    .putExtra(EXTRA_DEVICE_ID, session.deviceId)
            )

            val result = pollBill(session, endedAt)
            if (result == null) {
                AppLog.w(TAG, "账单轮询超时 did=${session.deviceId}")
            } else {
                AppLog.i(
                    TAG,
                    "结算命中 账单=${result.bill.id} 金额=${result.bill.yuan} " +
                        "账单编号=${result.bill.deviceId ?: "无"} " +
                        "会话编号=${session.deviceId} 命中方式=${result.matchedBy}"
                )
            }

            // 结束态：同一个 id 原地切，系统才认这是同一条实时更新的终态
            promoteFg(
                SessionNotify.ID_SHOWER,
                showerEndNotification(session, result, endedAt, SessionNotify.canPromote(this))
            )

            // 让结束态在岛上/通知栏站满 5 秒
            delay(END_LINGER_MS)

            val laundry = runningLaundry()
            if (laundry.isEmpty()) {
                shutdown()
                return false
            }

            AppLog.i(TAG, "淋浴结束，继续看护洗衣 ${laundry.size} 台")
            promoteFg(
                SessionNotify.ID_LAUNDRY,
                laundryNotification(laundry, SessionNotify.canPromote(this))
            )
            return true
        } finally {
            settling = false
        }
    }

    /**
     * 结算结果：命中的账单 + 只读补到的用量 + 用了哪一级匹配。
     *
     * 账单只用于这一次通知的展示，不写账本 —— 账本由常规同步负责，两边口径互不影响。
     */
    private data class SettleResult(
        val bill: SettleBill,
        val liters: Double?,
        val secs: Double?,
        val matchedBy: String,
    )

    /**
     * 轮询账单，命中本次这一笔就补一次详情拿升数。
     *
     * 全程只读服务器，不读也不写本机账本：
     * - 数据源是 [WaterApi.billListForSettle]，包含 0 元单
     * - 进入结算先拉一次当基线，用来区分「刚出的账」和「关水前就在的旧账」
     * - 之后每 2 秒一次，最多 20 次
     *
     * 匹配顺序：设备编号 → 设备名 → 时间窗口；编号取不到就退到下一级，不猜。
     */
    private suspend fun pollBill(session: DeviceSession, endedAt: Long): SettleResult? {
        val account = runCatching { sessionPrefs.loadAll()[Platform.HUI798] }.getOrNull()
        val token = account?.token.orEmpty()
        if (token.isBlank()) {
            AppLog.w(TAG, "未登录，无法轮询账单")
            return null
        }

        // 基线：结算开始时服务端已有的账单 id，用来区分旧账
        val baseline = when (val first = api.billListForSettle(token)) {
            is ApiResult.Ok -> first.data.map { it.id }.toSet()
            is ApiResult.Err -> {
                AppLog.w(TAG, "结算前拉基线失败: ${first.message}")
                emptySet()
            }
        }

        repeat(BILL_POLL_MAX) { index ->
            delay(if (index == 0) FIRST_POLL_DELAY_MS else BILL_POLL_INTERVAL_MS)
            when (val r = api.billListForSettle(token)) {
                is ApiResult.Ok -> {
                    val hit = pickSettleBill(session, r.data, baseline, endedAt)
                    if (hit != null) {
                        val (bill, matchedBy) = hit
                        // 列表不带升数，补一次详情；失败也照样出结束态，金额是硬数据
                        val full = when (val d = api.billDetail(token, bill.id)) {
                            is ApiResult.Ok -> d.data
                            is ApiResult.Err -> {
                                AppLog.w(TAG, "详情失败，按列表数据出结果: ${d.message}")
                                null
                            }
                        }
                        return SettleResult(
                            bill = bill,
                            liters = full?.liters,
                            secs = full?.secs,
                            matchedBy = matchedBy,
                        )
                    }
                }

                is ApiResult.Err -> AppLog.w(TAG, "账单轮询失败: ${r.message}")
            }
        }
        return null
    }

    /**
     * 从一份账单列表里挑出「本次」这一笔。
     *
     * 服务器按时间倒序返回，所以同级候选取第一条。三级依次尝试：
     * 1. 新出现的单（id 不在基线里）+ 设备编号相同
     * 2. 新出现的单 + 设备名归一化后相同
     * 3. 新出现的单里最新一笔（没有编号也没有名字时，只能靠时间窗口）
     *
     * 一笔新单都没有，说明关水瞬间服务端就出账、基线把它包了进去，
     * 此时只接受「紧贴关水时刻」的那笔，避免把上一轮的旧账当成本次。
     */
    private fun pickSettleBill(
        session: DeviceSession,
        list: List<SettleBill>,
        baseline: Set<String>,
        endedAt: Long,
    ): Pair<SettleBill, String>? {
        val inWindow = list
            .filter { it.isWater && it.at >= endedAt - MATCH_WINDOW_MS }
            .sortedByDescending { it.at }
        if (inWindow.isEmpty()) return null

        val fresh = inWindow.filter { it.id !in baseline }
        val sid = session.deviceId
        val name = session.deviceName.orEmpty()

        if (fresh.isNotEmpty()) {
            if (sid.isNotBlank()) {
                fresh.firstOrNull { it.deviceId != null && it.deviceId == sid }
                    ?.let { return it to "编号" }
            }
            if (name.isNotBlank()) {
                fresh.firstOrNull { sameDevice(it.deviceName, name) }
                    ?.let { return it to "名称" }
            }
            // 编号和名称都对不上（或会话没带名字）：只靠时间窗口，取最新
            return fresh.first() to "时间窗口"
        }

        // 基线里已经包含本次：只认紧贴关水时刻的那笔
        val tight = inWindow.filter { it.at >= endedAt - BASELINE_TIGHT_MS }
        if (tight.isEmpty()) return null
        if (sid.isNotBlank()) {
            tight.firstOrNull { it.deviceId != null && it.deviceId == sid }
                ?.let { return it to "编号(基线)" }
        }
        if (name.isNotBlank()) {
            tight.firstOrNull { sameDevice(it.deviceName, name) }
                ?.let { return it to "名称(基线)" }
        }
        return null
    }

    /** 设备名归一化比较：去掉空白和常见分隔符，相等或互相包含都算同一台。 */
    private fun sameDevice(a: String?, b: String?): Boolean {
        val x = normalizeDevice(a) ?: return false
        val y = normalizeDevice(b) ?: return false
        return x == y || x.contains(y) || y.contains(x)
    }

    private fun normalizeDevice(raw: String?): String? =
        raw?.lowercase()
            ?.replace(DEVICE_NAME_NOISE, "")
            ?.takeIf { it.isNotEmpty() }

    // ---------------- 洗衣 ----------------

    private fun runningLaundry(): List<LaundrySession> =
        runCatching { laundryStore.load().filter { it.running } }.getOrDefault(emptyList())

    /**
     * 拉一次所有在跑的洗衣订单，写回本地记录。
     *
     * 自己轮询而不是等界面：界面被划掉后 ViewModel 就没了，只有服务活着，
     * 洗衣结束才可能被发现。
     *
     * @return 这一轮仍在跑的会话
     */
    private suspend fun pollLaundry(): List<LaundrySession> {
        val running = runningLaundry()

        if (running.isNotEmpty()) {
            val token = pangguaiToken()
            if (token.isBlank()) {
                if (!laundryTokenWarned) {
                    AppLog.w(TAG, "没有胖乖登录态，洗衣状态无法核对")
                    laundryTokenWarned = true
                }
            } else {
                if (laundryTokenWarned) AppLog.i(TAG, "胖乖登录态恢复")
                laundryTokenWarned = false
                // 串行查：sessions 是单份可变状态，并发回写会互相覆盖
                for (s in running) {
                    when (val r = washerApi.orderDetail(token, s.orderNo)) {
                        is ApiResult.Ok -> applyReading(s.sessionId, r.data)
                        is ApiResult.Err -> {
                            if (!isAuthError(Platform.PANGGUAI, r.code)) {
                                AppLog.w(
                                    TAG,
                                    "洗衣状态查询失败 ${s.orderNo.takeLast(8)}: ${r.message}"
                                )
                            }
                        }
                    }
                }
            }
        }

        val nowRunning = runningLaundry()
        val nowIds = nowRunning.mapTo(HashSet()) { it.sessionId }

        // 上一轮在跑、这一轮不在跑 → 结束了，补一条结束态
        val endedIds = seenRunning - nowIds
        if (endedIds.isNotEmpty()) {
            val all = runCatching { laundryStore.load() }.getOrDefault(emptyList())
            endedIds.forEach { id ->
                val s = all.firstOrNull { it.sessionId == id } ?: return@forEach
                if (s.phase == LaundryPhase.Ended) postLaundryEnd(s)
            }
            lastLaundryEndAt = System.currentTimeMillis()
        }

        seenRunning.clear()
        seenRunning.addAll(nowIds)
        return nowRunning
    }

    /**
     * 把一次 `/order/detail` 的结果写回本地记录。
     *
     * 只改这一条，其余原样保存；用户已经移除的记录不恢复。
     */
    private fun applyReading(sessionId: String, d: LaundryReading) {
        val list = runCatching { laundryStore.load() }.getOrDefault(emptyList())
        val current = list.firstOrNull { it.sessionId == sessionId } ?: return
        // 身份校验：订单号与设备对不上就不更新，避免串到别的会话
        if (d.orderNo != current.orderNo ||
            (d.deviceId.isNotBlank() && d.deviceId != current.deviceId)
        ) return

        val phase = when (d.status) {
            3 -> LaundryPhase.Ended
            1 -> if (current.phase == LaundryPhase.Starting) LaundryPhase.Closed else current.phase
            2 -> LaundryPhase.Running
            else -> current.phase
        }
        val next = current.copy(
            phase = phase,
            expectedEndMillis = d.expectedEndMillis ?: current.expectedEndMillis,
            finishedAtMillis = d.finishedAtMillis ?: current.finishedAtMillis,
            startedAtMillis = d.paidAtMillis ?: current.startedAtMillis,
            createdAtMillis = d.createdAtMillis ?: current.createdAtMillis,
            minutes = d.minutes ?: current.minutes,
            deviceName = d.deviceName.ifBlank { current.deviceName },
            shopName = d.shopName.ifBlank { current.shopName },
            skuName = d.program.ifBlank { current.skuName },
        )
        if (next == current) return

        laundryStore.save(list.map { if (it.sessionId == sessionId) next else it })
        if (phase != current.phase) {
            AppLog.i(TAG, "洗衣 ${current.orderNo.takeLast(8)} ${current.phase} → $phase")
        }
    }

    /**
     * 洗完：结束态一直挂着，直到用户点「知道了」。
     *
     * 衣服还在机器里，这条消息不能被 5 秒后自动收走 —— 服务退出时用
     * `STOP_FOREGROUND_DETACH` 把它留在通知栏，去掉前台服务的绑定但不删除。
     */
    private fun postLaundryEnd(s: LaundrySession) {
        val n = laundryEndNotification(s, SessionNotify.canPromote(this))
        SessionNotify.post(this, SessionNotify.ID_LAUNDRY, n)
        AppLog.i(TAG, "洗衣结束通知 ${s.orderNo.takeLast(8)}（等待用户确认）")
    }

    // ---------------- 通知内容 ----------------

    private fun render(
        shower: DeviceSession?,
        laundry: List<LaundrySession>,
        unknown: Boolean,
    ): Boolean {
        val promote = SessionNotify.canPromote(this)
        return when {
            // 淋浴占用前台服务那条通知，洗衣走普通通知 —— 两条互不覆盖
            shower != null -> {
                val ok = promoteFg(
                    SessionNotify.ID_SHOWER,
                    showerNotification(shower, unknown, promote)
                )
                if (laundry.isNotEmpty()) {
                    SessionNotify.post(
                        this,
                        SessionNotify.ID_LAUNDRY,
                        laundryNotification(laundry, promote)
                    )
                }
                ok
            }

            laundry.isNotEmpty() -> {
                val ok = promoteFg(
                    SessionNotify.ID_LAUNDRY,
                    laundryNotification(laundry, promote)
                )
                SessionNotify.cancel(this, SessionNotify.ID_SHOWER)
                ok
            }

            else -> promoteFg(SessionNotify.ID_SHOWER, idleNotification())
        }
    }

    private fun showerNotification(
        session: DeviceSession,
        unknown: Boolean,
        promote: Boolean,
    ): Notification {
        val used = elapsedMinutes(session)
        return SessionNotify.buildLive(
            ctx = this,
            channel = SessionNotify.CHANNEL_RUNNING,
            title = "淋浴中",
            text = if (unknown) "状态未知 · ${sessionLabel(session)}"
            else "已用 $used 分 · ${sessionLabel(session)}",
            // 挂了系统计时器就不再设短文案（文档要求二者不并用）
            shortText = null,
            startedAt = session.startedAt,
            promote = promote,
            iconRes = R.drawable.ic_notify_shower,
        )
    }

    private fun endingNotification(session: DeviceSession): Notification =
        SessionNotify.buildLive(
            ctx = this,
            channel = SessionNotify.CHANNEL_RUNNING,
            title = "淋浴已结束",
            text = "正在结算 · ${sessionLabel(session)}",
            shortText = "结算中",
            startedAt = null,
            promote = SessionNotify.canPromote(this),
            iconRes = R.drawable.ic_notify_shower,
        )

    private fun showerEndNotification(
        session: DeviceSession,
        result: SettleResult?,
        endedAt: Long,
        promote: Boolean,
    ): Notification {
        if (result == null) {
            return SessionNotify.buildEnd(
                ctx = this,
                channel = SessionNotify.CHANNEL_RESULT,
                title = "淋浴已结束",
                text = "本次账单稍后可在「用量」页查看",
                bigText = "${sessionLabel(session)}\n账单还没出，出来后会自动同步到账本。",
                shortText = "已结束",
                promote = promote,
                iconRes = R.drawable.ic_notify_shower,
            )
        }

        val money = String.format(Locale.US, "¥%.2f", result.bill.yuan)
        val period = "${timeText(session.startedAt)}–${timeText(endedAt)}"

        // 0 元 = 开了阀没出水。照样给一个明确的结束态，但绝不能说「已记账」
        if (result.bill.yuan <= 0.0) {
            val liters = result.liters?.let { String.format(Locale.US, "%.1f 升", it) } ?: "0.0 升"
            val text = "$liters · 未产生费用"
            return SessionNotify.buildEnd(
                ctx = this,
                channel = SessionNotify.CHANNEL_RESULT,
                title = "本次 $money",
                text = text,
                bigText = "$text\n${sessionLabel(session)} · $period\n本次未出水，不计入用量统计。",
                shortText = money,
                promote = promote,
                iconRes = R.drawable.ic_notify_shower,
            )
        }

        val liters = result.liters?.let { String.format(Locale.US, "%.1f 升", it) } ?: "升数待补"
        val text = "$liters · ${sessionLabel(session)}"
        return SessionNotify.buildEnd(
            ctx = this,
            channel = SessionNotify.CHANNEL_RESULT,
            title = "本次淋浴 $money",
            text = text,
            bigText = "$text\n$period · 已结算",
            shortText = money,
            promote = promote,
            iconRes = R.drawable.ic_notify_shower,
        )
    }

    private fun laundryNotification(
        laundry: List<LaundrySession>,
        promote: Boolean,
    ): Notification {
        if (laundry.size == 1) {
            val s = laundry[0]
            return SessionNotify.buildLive(
                ctx = this,
                channel = SessionNotify.CHANNEL_RUNNING,
                title = "洗衣中",
                text = "${laundryEndText(s)} · ${remainText(s)}",
                shortText = remainText(s),
                startedAt = null,
                promote = promote,
                iconRes = R.drawable.ic_notify_washer,
            )
        }

        val soonest = laundry.filter { it.expectedEndMillis != null }
            .minByOrNull { it.expectedEndMillis!! }
        return SessionNotify.buildLive(
            ctx = this,
            channel = SessionNotify.CHANNEL_RUNNING,
            title = "洗衣中",
            text = "${laundry.size} 台运行中" +
                (soonest?.let { " · 最近 ${timeText(it.expectedEndMillis!!)} 结束" } ?: ""),
            shortText = "洗衣 ${laundry.size} 台",
            startedAt = null,
            promote = promote,
            iconRes = R.drawable.ic_notify_washer,
        )
    }

    /**
     * 洗衣结束：只提醒「可以取衣」，不报金额（费用进 App 看）。
     * 一句话 + 设备名，展开就两行，不铺大段文字。
     */
    private fun laundryEndNotification(s: LaundrySession, promote: Boolean): Notification {
        val place = s.deviceName.ifBlank { s.displayName }
        return SessionNotify.buildEnd(
            ctx = this,
            channel = SessionNotify.CHANNEL_RESULT,
            title = "衣服可以取了",
            text = place,
            bigText = null,
            shortText = "请取衣",
            promote = promote,
            iconRes = R.drawable.ic_notify_washer,
            notifyId = SessionNotify.ID_LAUNDRY,
            actionLabel = "知道了",
        )
    }

    private fun idleNotification(): Notification =
        SessionNotify.buildLive(
            ctx = this,
            channel = SessionNotify.CHANNEL_RUNNING,
            title = "设备状态",
            text = "正在退出",
            shortText = "已结束",
            startedAt = null,
            promote = false,
        )

    /**
     * 进前台。
     *
     * 失败只记日志并返回 false：`startForeground` 抛异常会让服务直接崩，
     * 崩了就没有人看护、记录也清不掉。
     */
    private fun promoteFg(id: Int, n: Notification): Boolean {
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(id, n)
            }
        }.onFailure { AppLog.e(TAG, "进前台失败 id=$id: ${it.message}", it) }.isSuccess
        if (!ok) return false
        // 换了 id：把上一条被顶下来的通知清掉，别在通知栏留一条僵尸
        if (fgId != 0 && fgId != id) SessionNotify.cancel(this, fgId)
        fgId = id
        return true
    }

    /**
     * 收工。
     *
     * @param detach true = 只解除前台服务绑定、通知留在通知栏（洗衣结束态等用户确认）；
     *   false = 连通知一起收掉（淋浴结束态已经展示够了）。
     */
    private fun shutdown(detach: Boolean = false) {
        watchJob?.cancel()
        // 通知不可见时 detach 没有意义：留一条用户看不见、「知道了」也点不到的通知
        val keep = detach && notificationsEnabled()
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(if (keep) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(!keep)
        }
        stopSelf()
    }

    /** 系统层面通知是否可见（权限被关、渠道被关都算不可见）。 */
    private fun notificationsEnabled(): Boolean =
        runCatching { NotificationManagerCompat.from(this).areNotificationsEnabled() }
            .getOrDefault(false)

    // ---------------- 杂项 ----------------

    private suspend fun token(): String? =
        runCatching { sessionPrefs.loadAll()[Platform.HUI798]?.token }.getOrNull()
            ?.takeIf { it.isNotBlank() }

    private suspend fun pangguaiToken(): String =
        runCatching { sessionPrefs.loadAll()[Platform.PANGGUAI]?.token }.getOrNull().orEmpty()

    private fun elapsedMinutes(session: DeviceSession): Long =
        ((System.currentTimeMillis() - session.startedAt).coerceAtLeast(0L)) / 60_000L

    private fun remainText(s: LaundrySession): String {
        val end = s.expectedEndMillis ?: return "剩余时间待定"
        val leftMinutes = ((end - System.currentTimeMillis()) + 59_999L) / 60_000L
        return if (leftMinutes <= 0L) "即将结束" else "剩 $leftMinutes 分"
    }

    private fun laundryEndText(s: LaundrySession): String {
        val end = s.expectedEndMillis ?: return "预计结束时间待定"
        return "预计 ${timeText(end)} 结束"
    }

    private fun sessionLabel(session: DeviceSession): String =
        session.deviceName?.takeIf { it.isNotBlank() } ?: session.deviceId

    private fun timeText(at: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))

    companion object {
        private const val TAG = "SessionWatch"

        /** 有会话就每分钟核对一次；洗衣也是这个节奏。 */
        private const val POLL_INTERVAL_MS = 60_000L

        /** 结束态在通知栏 / 岛上停留的时长。 */
        private const val END_LINGER_MS = 5_000L

        /**
         * 洗衣结束态刚发出多久内退出服务要「只解绑不删除」。
         *
         * 超过这个窗口说明结束态早就挂在那里了（比如用户半小时后才回来），
         * 那时退出走普通收尾即可，不会误删。
         */
        private const val END_ACK_WINDOW_MS = 10 * 60_000L

        /**
         * 刚启动这段时间里，一次「没出水」不作数。
         *
         * 点完「开始用水」到设备真的起水有一两秒到十几秒的延迟，
         * 这时候查到 running=false 是正常的，不能当成本次用水结束。
         */
        private const val START_GRACE_MS = 90_000L

        /** 关水后第一次问账单，稍等一下，别在结算接口还没落库时白问一次。 */
        private const val FIRST_POLL_DELAY_MS = 1_500L

        /** 之后每 2 秒问一次。 */
        private const val BILL_POLL_INTERVAL_MS = 2_000L

        /** 最多问 20 次，约 41 秒；再不出来就交给账本页。 */
        private const val BILL_POLL_MAX = 20

        /** 账单时间匹配窗口：关水前 3 分钟（手机与服务端时钟可能有偏差）。 */
        private const val MATCH_WINDOW_MS = 3 * 60_000L

        /**
         * 基线里已经包含本次账单时，只接受「离关水时刻这么近」的那笔。
         *
         * 检测关水靠每分钟一次的轮询，最多晚 60 秒，所以放到 90 秒；
         * 再往前就可能是上一轮的旧账了。
         */
        private const val BASELINE_TIGHT_MS = 90_000L

        /** 设备名比较时忽略的字符：空白与常见分隔符。 */
        private val DEVICE_NAME_NOISE = Regex("""[\s\-_·（）()【】\[\]]""")

        private const val ACTION_FINISH = "com.life798.mini.action.SESSION_FINISH"

        /** 广播：会话已结束，界面要把「正在使用」卡片收掉。 */
        const val ACTION_SESSION_ENDED = "com.life798.mini.action.SESSION_ENDED"

        const val EXTRA_DEVICE_ID = "device_id"

        /** 有会话开始时调用。重复调用是安全的 —— 服务只是重建一遍通知。 */
        fun start(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, SessionWatchService::class.java)
                )
            }.onFailure { AppLog.w(TAG, "启动看护失败: ${it.message}") }
        }

        /** 界面里点了关水：立刻进结算流程（而不是直接停服务，否则没有费用通知）。 */
        fun finish(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, SessionWatchService::class.java).setAction(ACTION_FINISH)
                )
            }.onFailure { AppLog.w(TAG, "启动结算失败: ${it.message}") }
        }
    }
}
