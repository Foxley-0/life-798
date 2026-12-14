package com.life798.mini.net

import com.life798.mini.BuildConfig
import com.life798.mini.core.AccountInfo
import com.life798.mini.core.ApiResult
import com.life798.mini.core.AppLog
import com.life798.mini.core.BillRecord
import com.life798.mini.core.DeviceStatus
import com.life798.mini.core.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 只封装本应用需要的六个接口。
 *
 * 设备控制端的请求头固定为 ApplicationType=1,1 / VersionCode=3.1.9，
 * 与官方客户端保持一致，否则服务端会拒绝。
 */
class WaterApi(
    gateway: String = BuildConfig.API_GATEWAY,
    private val salt: String = BuildConfig.APP_SIGN_SALT
) {

    private val base: String = gateway.trim().trimEnd('/')

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    /** 未注入网关时视为未配置，UI 上应给出提示。 */
    val isConfigured: Boolean get() = base.isNotBlank()

    // ---------- 登录链路 ----------

    /** 图形验证码：返回图片字节。失败时给出可读原因，便于界面上直接展示。 */
    suspend fun captcha(key: String): ApiResult<ByteArray> = withContext(Dispatchers.IO) {
        if (base.isBlank()) {
            return@withContext ApiResult.Err("未配置 API 网关")
        }
        val url = "$base/captcha/?s=$key&r=${System.currentTimeMillis()}"
        try {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use ApiResult.Err("HTTP ${resp.code}")
                }
                val bytes = resp.body?.bytes()
                if (bytes == null || bytes.isEmpty()) {
                    return@use ApiResult.Err("响应为空")
                }
                if (!looksLikeImage(bytes)) {
                    // 服务端有时会返回 JSON 错误体，把前 120 字符带出来便于定位
                    val text = String(bytes, Charsets.UTF_8).take(120)
                    return@use ApiResult.Err("返回的不是图片：$text")
                }
                ApiResult.Ok(bytes)
            }
        } catch (e: Exception) {
            ApiResult.Err("网络异常：${e.message ?: "无法连接服务器"}")
        }
    }

    /** 粗略判断字节流是不是图片（JPEG / PNG / GIF / WEBP）。 */
    private fun looksLikeImage(b: ByteArray): Boolean {
        if (b.size < 4) return false
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        val jpeg = b0 == 0xFF && b1 == 0xD8
        val png = b0 == 0x89 && b1 == 0x50
        val gif = b0 == 0x47 && b1 == 0x49
        val webp = b.size > 12 && b0 == 0x52 && b1 == 0x49
        return jpeg || png || gif || webp
    }

    /** 发送短信验证码。此接口不需要签名。 */
    suspend fun sendSms(phone: String, graphCode: String, key: String): ApiResult<Unit> = io {
        val body = JSONObject()
            .put("un", phone)
            .put("authCode", graphCode)
            .put("s", key)
            .toString()
        val req = builder("$base/acc/login/code")
            .post(body.toRequestBody(jsonMedia))
            .build()
        call(req) { Unit }
    }

    /** 登录。签名是唯一需要盐值的一步。 */
    suspend fun login(phone: String, smsCode: String): ApiResult<Session> = io {
        val sign = Signer.loginSign(phone, smsCode, salt)
        val body = JSONObject()
            .put("authCode", smsCode)
            .put("un", phone)
            .toString()
        val req = builder("$base/acc/login?sign=$sign")
            .post(body.toRequestBody(jsonMedia))
            .build()
        call(req) { json ->
            val token = json.optJSONObject("data")
                ?.optJSONObject("al")
                ?.optString("token")
                .orEmpty()
            check(token.isNotBlank()) { "登录未返回 token" }
            Session(token = token, uid = "", phone = phone)
        }
    }

    /**
     * 取账户信息，补全 uid 和手机号。
     *
     * 响应里两个字段容易看错：
     * ```
     * "id":"13a0702bb1409000"   ← 账号 id，跟手机号毫无关系
     * "pn":"17772892831"        ← 绑定手机号（phone number），这才是账本 owner
     * ```
     * `name` 是昵称（默认就是手机号），只在 `pn` 缺失时拿来兜底。
     */
    suspend fun viewInfo(token: String): ApiResult<AccountInfo> = io {
        val req = builder("$base/acc/view-info")
            .header("Authorization", token)
            .get()
            .build()
        call(req) { json ->
            val data = json.optJSONObject("data")
                ?: return@call AccountInfo()
            AccountInfo(
                uid = data.optString("id"),
                phone = data.optString("pn").ifBlank { data.optString("name") },
            )
        }
    }

    // ---------- 设备控制 ----------

    suspend fun devStart(token: String, deviceId: String): ApiResult<Unit> = io {
        val url = "$base/dev/start?did=${encode(deviceId)}&upgrade=true&ptype=91&rcp=false"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { Unit }
    }

    /**
     * 关闭设备。
     *
     * 官方客户端会额外带一个 sign 参数，但服务端对 dev/end 的校验是可选的
     * （完整版客户端同样只传 did + rcp，仅靠 Authorization 即可通过），
     * 这里与 [devStart] 保持对称，不引入签名依赖。
     */
    suspend fun devEnd(token: String, deviceId: String): ApiResult<Unit> = io {
        val url = "$base/dev/end?did=${encode(deviceId)}&rcp=false"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { Unit }
    }

    /** 查询设备是否正在出水，用于进入启动页时同步真实状态。 */
    suspend fun devStatus(token: String, deviceId: String): ApiResult<DeviceStatus> = io {
        val url = "$base/ui/app/dev/status?did=${encode(deviceId)}&more=false"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { json ->
            val gene = json.optJSONObject("data")
                ?.optJSONObject("device")
                ?.optJSONObject("gene")
            val status = gene?.optInt("status", 0) ?: 0
            val out = gene?.optDouble("out", 0.0) ?: 0.0
            // gene.time 只在出水中下发，停水后字段直接消失
            val time = gene?.optLong("time", 0L) ?: 0L
            DeviceStatus(
                running = status == 1,
                rawStatus = status,
                outLiters = out,
                sessionTime = time.takeIf { it > 0L }
            )
        }
    }

    /** 设备主页，只取设备名。响应里带一堆广告字段，全部忽略。 */
    suspend fun devHome(token: String, deviceId: String): ApiResult<String> = io {
        val url = "$base/ui/app/dev/home/1?did=${encode(deviceId)}&apply=6"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { json ->
            json.optJSONObject("data")
                ?.optJSONObject("device")
                ?.optString("name")
                .orEmpty()
        }
    }

    // ---------- 账单 ----------

    /**
     * 账单列表，`status=3` 即「已付款」。
     *
     * 一次要 [BILL_PAGE_SIZE] 条。实测（2026-11-11，官方 token 直连）服务端
     * 不设上限也不截断，`size=1000` 能把 28 条全部返回，所以正常账号一次请求
     * 就拉完，**没有翻页这回事**。
     *
     * 唯一的兜底：万一返回条数正好等于请求条数，说明可能真的超过 1000 条，
     * 调用方再补一次 `page=1`（见 [BillSync]）。不做循环。
     *
     * 列表**不含用量**，只有时间、金额、设备名（在 msg 里）。用量得靠
     * [billDetail] 逐条补，所以这里返回的记录 `liters` 一律为 null。
     *
     * 0 元账单（`payment<=0`）在解析处直接丢弃 —— 那是「扫码了但没出水」的空会话，
     * 抓包实证其 `gene.out` 全程不变，记进账本只会污染统计。
     */
    suspend fun billList(token: String, page: Int = 0): ApiResult<List<BillRecord>> = io {
        val url = "$base/bill/lst-owner?page=$page&size=$BILL_PAGE_SIZE&hasCount=true&status=3"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { json ->
            // 没有数据时服务端返回 {"code":0,"size":"0"}，根本没有 data 字段
            val array = json.optJSONArray("data") ?: return@call emptyList()
            val items = buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    if (id.isBlank()) continue
                    val payment = item.optDouble("payment", 0.0)
                    // 0 元是「启动了但没出水」的空账单，抓包实证：out 全程不变，用量 0 升
                    if (payment <= 0.0) continue
                    // utime 是结算时刻，ctime 是创建时刻；结算时刻更贴近实际用水结束
                    val at = item.optLong("utime", 0L).takeIf { it > 0L }
                        ?: item.optLong("ctime", 0L)
                    if (at <= 0L) continue
                    add(
                        BillRecord(
                            id = id,
                            at = at,
                            yuan = payment,
                            deviceName = deviceNameFromMsg(item.optString("msg")),
                            liters = null,
                            secs = null,
                            // 惠生活798 全部是淋浴/热水龙头，类型没有第二种可能
                            category = BillRecord.CATEGORY_SHOWER
                        )
                    )
                }
            }
            items
        }
    }

    /**
     * 结算专用：原样返回服务端账单列表。
     *
     * 和 [billList] 只差三处，都是为了「这一次用水」的结束态通知：
     * 1. **不过滤 0 元单** —— 开了阀没出水也是一次真实的开关水，要告诉用户「未产生费用」
     * 2. 解析设备编号，用于和当前会话精确匹配（`dev.id` 优先，其次列表层常见别名）
     * 3. 返回独立模型 [SettleBill]，不经过账本、不落任何存储
     *
     * 账本同步继续走 [billList]，两边互不影响。
     */
    suspend fun billListForSettle(token: String, page: Int = 0): ApiResult<List<SettleBill>> = io {
        val url = "$base/bill/lst-owner?page=$page&size=$BILL_PAGE_SIZE&hasCount=true&status=3"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { json ->
            val array = json.optJSONArray("data") ?: return@call emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    if (id.isBlank()) continue
                    // utime 是结算时刻，ctime 是创建时刻；结算时刻更贴近实际用水结束
                    val at = item.optLong("utime", 0L).takeIf { it > 0L }
                        ?: item.optLong("ctime", 0L)
                    if (at <= 0L) continue
                    add(
                        SettleBill(
                            id = id,
                            at = at,
                            // 这里刻意保留 0 元：它就是「开了阀没出水」的凭据
                            yuan = item.optDouble("payment", 0.0),
                            deviceId = deviceIdOf(item, item.optJSONObject("data")),
                            deviceName = deviceNameFromMsg(item.optString("msg")),
                            type = item.optInt("type", -1),
                            cata = if (item.has("cata")) item.optInt("cata", -1) else null,
                        )
                    )
                }
            }
        }
    }

    /** 账单里的设备编号：`dev.id` 优先，其余是列表层的常见别名。 */
    private fun deviceIdOf(item: JSONObject, data: JSONObject?): String? {
        item.optJSONObject("dev")?.optString("id")?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        for (key in DEVICE_ID_KEYS) {
            item.optString(key, "").trim().takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (data != null) {
            for (key in DEVICE_ID_KEYS) {
                data.optString(key, "").trim().takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    /**
     * 账单详情，只有这里有用水量。
     *
     * 关键字段：`data.bill.dev.subs[0].out` 是本次用量（升），
     * `data.bill.dev.gene.secs` 是出水时长（秒）。
     */
    suspend fun billDetail(token: String, billId: String): ApiResult<BillRecord> = io {
        val url = "$base/bill/view-full?id=${encode(billId)}"
        val req = builder(url).header("Authorization", token).get().build()
        call(req) { json ->
            val bill = json.optJSONObject("data")?.optJSONObject("bill")
                ?: error("账单详情为空")
            val dev = bill.optJSONObject("dev")
            val subs = dev?.optJSONArray("subs")
            // subs 是数组，实测只有一项，取第一项的 out
            val liters = subs?.optJSONObject(0)?.optDouble("out", -1.0)
                ?.takeIf { it >= 0.0 }
            val secs = dev?.optJSONObject("gene")?.optDouble("secs", -1.0)
                ?.takeIf { it >= 0.0 }
            val at = bill.optLong("utime", 0L).takeIf { it > 0L }
                ?: bill.optLong("ctime", 0L)
            BillRecord(
                id = bill.optString("id").ifBlank { billId },
                at = at,
                yuan = bill.optDouble("payment", 0.0),
                deviceName = dev?.optString("name")?.takeIf { it.isNotBlank() }
                    ?: deviceNameFromMsg(bill.optString("msg")),
                liters = liters,
                secs = secs,
                category = BillRecord.CATEGORY_SHOWER
            )
        }
    }

    /** `水表/淋浴器设备(雅5-1楼-洗漱间-热水龙头2)消费` → `雅5-1楼-洗漱间-热水龙头2`。 */
    private fun deviceNameFromMsg(msg: String): String? {
        if (msg.isBlank()) return null
        val matched = DEVICE_NAME.find(msg)?.groupValues?.getOrNull(1)?.trim()
        return matched?.takeIf { it.isNotBlank() }
    }

    // ---------- 内部工具 ----------

    private fun builder(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("ApplicationType", "1,1")
        .header("VersionCode", "3.1.9")
        .header("User-Agent", "Android_ilife798_3.1.9")

    private suspend fun <T> io(block: () -> ApiResult<T>): ApiResult<T> =
        withContext(Dispatchers.IO) {
            runCatching { block() }
                .getOrElse { ApiResult.Err(it.message ?: "网络请求失败") }
        }

    private fun <T> call(req: Request, transform: (JSONObject) -> T): ApiResult<T> {
        val query = req.url.query
        val target = req.url.encodedPath + if (query.isNullOrBlank()) "" else "?$query"
        AppLog.d("Api", "${req.method} $target")

        val response: Response = try {
            client.newCall(req).execute()
        } catch (e: Exception) {
            AppLog.e("Api", "请求失败 $target", e)
            return ApiResult.Err("网络异常：${e.message ?: "无法连接服务器"}")
        }

        return response.use { resp ->
            val text = resp.body?.string().orEmpty()
            AppLog.d("Api", "← ${resp.code} ${AppLog.preview(text, 300)}")

            if (text.isBlank()) {
                AppLog.w("Api", "响应为空 HTTP ${resp.code}")
                return@use ApiResult.Err("服务端返回为空（HTTP ${resp.code}）")
            }
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                AppLog.e("Api", "JSON 解析失败", e)
                return@use ApiResult.Err("响应解析失败")
            }
            val code = json.optInt("code", Int.MIN_VALUE)
            if (code != 0) {
                val raw = json.optString("msg")
                // 业务码与上游客户端保持一致，直接给出可读原因，别把 code 甩给用户
                val msg = when (code) {
                    -99 -> "登录已过期，请重新登录"
                    -21 -> "需要设备控制登录信息，请重新登录"
                    -88 -> "未签约代扣协议，请先在服务端完成签约"
                    -87 -> "签约已过期，请重新签约"
                    -52 -> "账户欠费，请充值后使用"
                    -20 -> "未绑定一卡通账号，请先完成账户绑定"
                    -19 -> "设备准备中，请稍后"
                    -82 -> "需要支付"
                    else -> raw.ifBlank { "请求失败（code=$code）" }
                }
                AppLog.w("Api", "业务失败 code=$code msg=$raw")
                return@use ApiResult.Err(msg, code)
            }
            try {
                ApiResult.Ok(transform(json))
            } catch (e: Exception) {
                AppLog.e("Api", "数据解析异常", e)
                ApiResult.Err(e.message ?: "数据异常")
            }
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        /** 从 `水表/淋浴器设备(XXX)消费` 里抠出设备名。 */
        private val DEVICE_NAME = Regex("""设备\((.+?)\)""")

        /**
         * 账单里可能出现的设备编号键名。
         *
         * `dev.id` 是详情接口里确认存在的位置（`dev.subs` / `dev.gene` 就在同一个对象里），
         * 列表层是否有独立字段没有实证，所以按常见别名依次尝试 —— 全都取不到就返回 null，
         * 由调用方退回设备名匹配。宁可退级，也不能匹配错。
         */
        private val DEVICE_ID_KEYS = arrayOf("did", "deviceId", "device_id")

        /**
         * 单次请求条数。
         *
         * 实测（2026-11-11，官方 App token 直连 i.ilife798.com）：
         * `size=100 / 200 / 500 / 1000` 全部原样返回，服务端**不设上限、也不截断**，
         * 只有 `size=0` / `size=abc` 这类非法值才返回 `code:-100`。
         * 所以直接开大：正常账号一次请求就拿到全部历史，不需要翻页。
         */
        const val BILL_PAGE_SIZE = 1000
    }
}

/**
 * 结算通知用的一条账单。
 *
 * 不复用 [BillRecord]：账本是「只记真实消费」的口径（0 元单要过滤、编号不需要），
 * 而结算要回答的是「刚才这一次到底发生了什么」——0 元单也得显示成「未产生费用」。
 * 两个诉求相反，混在一个模型里迟早互相污染，所以单独开一条只读通道。
 */
data class SettleBill(
    val id: String,
    /** 结算时刻，毫秒。 */
    val at: Long,
    /** 实付金额，0 表示开了阀但没出水。 */
    val yuan: Double,
    /** 设备编号，取自 `dev.id` 或列表层别名；取不到为 null。 */
    val deviceId: String?,
    /** 设备名，从 `msg` 的 `设备(…)` 里提取。 */
    val deviceName: String?,
    /** 服务端单据类型，用水单是 91。 */
    val type: Int,
    /** 品类码，用水是 6；没有该字段时为 null。 */
    val cata: Int?,
) {
    /** 是否是用水单。没有 `cata` 的老数据按用水处理，避免把账单全漏掉。 */
    val isWater: Boolean get() = type == 91 && (cata == null || cata == 6)
}
