package cn.ctgu.timetable.school

import android.content.Context
import android.webkit.CookieManager
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * 教务会话与 CAS 统一认证的存活维护：
 * - 教务站 JSESSIONID 是短会话，空闲或切换后台不久就可能过期；
 * - 前/后台都在可用网络下定期探活，不仅刷新 jwapp 的 JSESSIONID/_WEU，
 *   也会轻触 CAS SSO 首页顺延免登录窗口，并在 JSESSIONID 失效时优先走
 *   纯 HTTP CAS 回跳无感续签，失败后再退回隐藏 WebView 或页内轻登录。
 */
internal object SessionKeepAlive {
    private const val NAME = "session-keep-alive"
    private const val MAX_SSO_HOPS = 10

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SessionKeepAliveWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }

    /** 读取 CookieManager 里教务站与 /jwapp/ 两个作用域合并后的完整 Cookie（后者优先）。 */
    fun readLiveJwxtCookie(manager: CookieManager?): String? {
        if (manager == null) return null
        val root = runCatching { manager.getCookie(CTGU_BASE_URL) }.getOrNull()
        val jwapp = runCatching { manager.getCookie(CTGU_COOKIE_URL) }.getOrNull()
        return mergeCookieStrings(root, jwapp).takeIf { it.isNotBlank() }
    }

    /** 把 jwapp 响应头下发的新 Cookie 写回 WebView CookieManager，并生成合并后的会话串。 */
    fun applyServerCookies(
        manager: CookieManager?,
        currentCookie: String,
        setCookieHeaders: List<String>,
    ): String {
        if (setCookieHeaders.isEmpty()) return currentCookie
        manager?.let { m ->
            setCookieHeaders.forEach { header ->
                runCatching { m.setCookie(CTGU_COOKIE_URL, header) }
            }
            runCatching { m.flush() }
        }
        return mergeSetCookies(currentCookie, setCookieHeaders)
    }

    /**
     * 轻触 CAS 统一身份认证首页，刷新服务端滑动窗口与 CASTGC / 免登录 Cookie。
     * 不跟随跳转、不清除本地会话；仅作为后台保活加分项。
     */
    fun touchCasSso(manager: CookieManager?): Boolean {
        if (manager == null) return false
        val casCookie = runCatching { manager.getCookie(CTGU_CAS_INDEX_URL) }.getOrNull()
        if (casCookie.isNullOrBlank()) return false
        val connection = runCatching {
            URL(CTGU_CAS_INDEX_URL).openConnection() as HttpURLConnection
        }.getOrNull() ?: return false
        return try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", MOBILE_UA)
            connection.setRequestProperty("Cookie", casCookie)
            val code = connection.responseCode
            val setCookies = extractSetCookieHeaders(connection.headerFields)
            if (setCookies.isNotEmpty()) {
                setCookies.forEach { h -> runCatching { manager.setCookie(CTGU_CAS_INDEX_URL, h) } }
                runCatching { manager.flush() }
            }
            code in 200..299
        } catch (_: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 纯 HTTP CAS 静默回跳续签（耗时通常 < 1s，无需拉起 WebView）：
     * 从 [startUrl] 发起请求，携带每个域的 Cookie 跟随最多 [MAX_SSO_HOPS] 次同源/CAS 跳转，
     * 完整走完 `?ticket=ST-...` 的回调与落库。若途中停在需要输入密码或验证码的页面则立即返回 null。
     */
    fun tryRefreshFromSso(
        manager: CookieManager?,
        startUrl: String = CTGU_WARMUP_URL,
        existingJwxtCookie: String? = null,
    ): String? {
        if (manager == null) return null
        val hostJar = HashMap<String, String>()
        run {
            val baseCookie = mergeCookieStrings(existingJwxtCookie, readLiveJwxtCookie(manager))
            if (baseCookie.isNotBlank()) hostJar[CTGU_HOST] = baseCookie
        }
        var currentUrl = startUrl
        var sawCasOrTicket = false

        repeat(MAX_SSO_HOPS) {
            val uri = runCatching { URI(currentUrl) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!isAllowedHost(host, "ctgu.edu.cn")) return null

            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            try {
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10_000
                conn.readTimeout = 12_000
                conn.setRequestProperty("User-Agent", MOBILE_UA)
                val liveStep = runCatching { manager.getCookie(currentUrl) }.getOrNull()
                val stepCookie = mergeCookieStrings(liveStep, hostJar[host])
                if (stepCookie.isNotBlank()) conn.setRequestProperty("Cookie", stepCookie)

                val code = conn.responseCode
                val setCookies = extractSetCookieHeaders(conn.headerFields)
                if (setCookies.isNotEmpty()) {
                    setCookies.forEach { h -> runCatching { manager.setCookie(currentUrl, h) } }
                    hostJar[host] = mergeSetCookies(hostJar[host], setCookies)
                }

                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.takeIf { it.isNotBlank() } ?: return null
                    val nextUrl = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                        ?: return null
                    val nextUri = runCatching { URI(nextUrl) }.getOrNull() ?: return null
                    val nextHost = nextUri.host?.lowercase() ?: return null
                    if (!isAllowedHost(nextHost, "ctgu.edu.cn")) return null
                    if (nextHost == "ids.ctgu.edu.cn" || nextUrl.contains("ticket=")) {
                        sawCasOrTicket = true
                    }
                    currentUrl = nextUrl
                } else if (code in 200..299) {
                    val preview = readSmallBodyPreview(conn)
                    if (!isAllowedHost(host, CTGU_HOST)) return null
                    if (SilentRenewal.isLoginPage(currentUrl) || looksLikeLoginHtml(preview)) return null
                    // 没有经过 CAS / ticket 回跳，说明这次请求并没有真正换发新会话，避免盲目复用旧 Cookie。
                    if (!sawCasOrTicket) return null
                    val finalCookie = mergeCookieStrings(
                        mergeCookieStrings(existingJwxtCookie, readLiveJwxtCookie(manager)),
                        hostJar[CTGU_HOST],
                    )
                    if (!finalCookie.contains("JSESSIONID=")) return null
                    runCatching { manager.flush() }
                    return finalCookie
                } else {
                    return null
                }
            } catch (_: Exception) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun readSmallBodyPreview(conn: HttpURLConnection): String = runCatching {
        conn.inputStream.use { input ->
            val buf = ByteArray(4096)
            val out = ByteArrayOutputStream()
            while (out.size() < 16_384) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    }.getOrDefault("")
}

/** 收集 HttpURLConnection 响应头中大小写不敏感的所有 Set-Cookie 行。 */
internal fun extractSetCookieHeaders(headerFields: Map<String?, List<String>>?): List<String> =
    headerFields
        ?.entries
        ?.filter { it.key.equals("Set-Cookie", ignoreCase = true) }
        ?.flatMap { it.value.orEmpty() }
        .orEmpty()

/** 判断服务端 200 HTML 响应是否实际落入了登录页或 CAS 认证页，而非业务页。 */
internal fun looksLikeLoginHtml(html: String): Boolean {
    if (html.isBlank()) return false
    val lower = html.lowercase()
    return lower.contains("authserver/login") ||
        lower.contains("/dblogin/") ||
        (lower.contains("type=\"password\"") && lower.contains("username"))
}

/** 合并两组 `a=1; b=2` Cookie 字符串，[override] 同名键覆盖 [base]。 */
internal fun mergeCookieStrings(base: String?, override: String?): String {
    val map = LinkedHashMap<String, String>()
    parseCookiePairsInto(base, map)
    parseCookiePairsInto(override, map)
    return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

private fun parseCookiePairsInto(raw: String?, dest: MutableMap<String, String>) {
    raw.orEmpty().split(';').forEach { part ->
        val trimmed = part.trim()
        val eq = trimmed.indexOf('=')
        if (eq > 0) {
            val name = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty()) dest[name] = value
        }
    }
}

private fun isDeletingSetCookie(rawSetCookie: String, value: String): Boolean {
    if (value.isEmpty()) return true
    val attrs = rawSetCookie.substringAfter(';', "")
    if (attrs.isBlank()) return false
    return attrs.split(';').any { attr ->
        val kv = attr.trim()
        kv.equals("max-age=0", ignoreCase = true) ||
            (kv.startsWith("max-age=", ignoreCase = true) &&
                (kv.substringAfter('=').trim().toLongOrNull() ?: 1L) <= 0L)
    }
}

/** 把 HTTP 响应头里的 Set-Cookie（如 JSESSIONID / _WEU）合并回现有 Cookie 字符串。 */
internal fun mergeSetCookies(existingCookie: String?, setCookieHeaders: List<String>): String {
    val map = LinkedHashMap<String, String>()
    parseCookiePairsInto(existingCookie, map)
    setCookieHeaders.forEach { raw ->
        val pair = raw.substringBefore(';').trim()
        val eq = pair.indexOf('=')
        if (eq > 0) {
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            if (name.isNotEmpty()) {
                if (isDeletingSetCookie(raw, value)) map.remove(name) else map[name] = value
            }
        }
    }
    return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

class SessionKeepAliveWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val ticket = SchoolWorkQueue.accountEpoch.current()
        val vault = LoginVault(applicationContext)
        val saved = runCatching { vault.load() }.getOrNull()
            ?: return Result.success()
        val manager = runCatching { CookieManager.getInstance() }.getOrNull()

        // 顺手轻触 CAS 统一认证首页，尽可能延长免登录生命周期。
        SessionKeepAlive.touchCasSso(manager)

        val live = SessionKeepAlive.readLiveJwxtCookie(manager)
        val cookie = mergeCookieStrings(saved.cookie, live).takeIf { it.contains("JSESSIONID=") }
            ?: saved.cookie
        val received = mutableListOf<String>()
        val alive = try {
            SchoolApi(
                CtguSession(cookie, saved.account),
                HttpSchoolTransport(cookie) { headers ->
                    received.addAll(headers)
                },
            ).verifySession()
        } catch (_: Exception) {
            // 断网 / 临时拦截：不清登录态，等下次周期或回到前台处理
            return Result.success()
        }

        if (alive) {
            val merged = if (received.isNotEmpty()) {
                SessionKeepAlive.applyServerCookies(manager, cookie, received)
            } else {
                cookie
            }
            if (merged.contains("JSESSIONID=") && merged != saved.cookie) {
                persistIfSameAccount(vault, ticket, CtguSession(merged, saved.account), manager)
            }
            return Result.success()
        }

        // JSESSIONID 已过期：尝试利用 CAS 统一身份认证保存的 Cookie 走纯 HTTP 重定向静默换新会话
        if (manager != null) {
            val ssoCookie = SessionKeepAlive.tryRefreshFromSso(
                manager = manager,
                startUrl = CTGU_WARMUP_URL,
                existingJwxtCookie = cookie,
            )
            if (!ssoCookie.isNullOrBlank() && ssoCookie.contains("JSESSIONID=")) {
                val ok = runCatching {
                    SchoolApi(CtguSession(ssoCookie, saved.account)).verifySession()
                }.getOrDefault(false)
                if (ok) {
                    persistIfSameAccount(vault, ticket, CtguSession(ssoCookie, saved.account), manager)
                }
            }
        }
        return Result.success()
    }

    private fun persistIfSameAccount(
        vault: LoginVault,
        ticket: Long,
        fresh: CtguSession,
        manager: CookieManager?,
    ) {
        runCatching { manager?.flush() }
        runCatching {
            SchoolWorkQueue.accountEpoch.commit(ticket) {
                if (vault.load()?.account == fresh.account) {
                    vault.save(fresh)
                }
            }
        }
    }
}
