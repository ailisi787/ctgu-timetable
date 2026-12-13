package cn.ctgu.timetable.school

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * 教务会话的存活维护：学校 jwapp 的 JSESSIONID 是短会话，空闲一段时间就过期。
 * - 前台每 10 分钟及冷启动/回前台由隐藏 WebView 预热并走 CAS/自动填充无感续期；
 * - 后台每 15 分钟探测会话、同步服务端下发的 Set-Cookie，并在 JSESSIONID 失效时
 *   尝试用 ids.ctgu.edu.cn 保存的 SSO Cookie 进行纯 HTTP CAS 回跳续签。
 */
internal object SessionKeepAlive {
    private const val NAME = "session-keep-alive"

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
}

/** 把 HTTP 响应头里的 Set-Cookie（如 JSESSIONID / _WEU）合并回现有 Cookie 字符串。 */
internal fun mergeSetCookies(existingCookie: String?, setCookieHeaders: List<String>): String {
    val map = LinkedHashMap<String, String>()
    existingCookie.orEmpty().split(';').forEach { part ->
        val trimmed = part.trim()
        val eq = trimmed.indexOf('=')
        if (eq > 0) {
            val name = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (name.isNotEmpty()) map[name] = value
        }
    }
    setCookieHeaders.forEach { raw ->
        val pair = raw.substringBefore(';').trim()
        val eq = pair.indexOf('=')
        if (eq > 0) {
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            if (name.isNotEmpty()) {
                if (value.isEmpty()) map.remove(name) else map[name] = value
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
        val live = runCatching { manager?.getCookie(CTGU_COOKIE_URL) }.getOrNull()
        val cookie = live?.takeIf { it.contains("JSESSIONID") } ?: saved.cookie
        val received = mutableListOf<String>()
        val alive = try {
            SchoolApi(
                CtguSession(cookie, saved.account),
                HttpSchoolTransport(cookie) { headers ->
                    received.addAll(headers)
                    manager?.let { m -> headers.forEach { h -> runCatching { m.setCookie(CTGU_COOKIE_URL, h) } } }
                },
            ).verifySession()
        } catch (_: Exception) {
            // 断网 / 临时拦截：不清登录态，等下次周期或回到前台处理
            return Result.success()
        }

        if (alive) {
            if (received.isNotEmpty()) {
                val merged = mergeSetCookies(cookie, received)
                if (merged.contains("JSESSIONID") && merged != saved.cookie) {
                    persistIfSameAccount(vault, ticket, CtguSession(merged, saved.account), manager)
                }
            }
            return Result.success()
        }

        // JSESSIONID 已过期：尝试利用 CAS 统一身份认证保存的 Cookie 走纯 HTTP 重定向静默换新会话
        if (manager != null) {
            val ssoCookie = tryRefreshFromSso(manager)
            if (!ssoCookie.isNullOrBlank() && ssoCookie.contains("JSESSIONID")) {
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

    private fun tryRefreshFromSso(manager: CookieManager): String? {
        var currentUrl = CTGU_WARMUP_URL
        repeat(6) {
            val uri = runCatching { Uri.parse(currentUrl) }.getOrNull() ?: return null
            if (!isAllowedHost(uri.host, "ctgu.edu.cn")) return null
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            try {
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10_000
                conn.readTimeout = 12_000
                conn.setRequestProperty("User-Agent", MOBILE_UA)
                val stepCookie = runCatching { manager.getCookie(currentUrl) }.getOrNull()
                if (!stepCookie.isNullOrBlank()) conn.setRequestProperty("Cookie", stepCookie)

                val code = conn.responseCode
                val setCookies = conn.headerFields
                    ?.entries
                    ?.firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
                    ?.value
                    .orEmpty()
                setCookies.forEach { h -> runCatching { manager.setCookie(currentUrl, h) } }

                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.takeIf { it.isNotBlank() } ?: return null
                    val nextUrl = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull() ?: return null
                    val nextUri = runCatching { Uri.parse(nextUrl) }.getOrNull() ?: return null
                    if (!isAllowedHost(nextUri.host, "ctgu.edu.cn")) return null
                    currentUrl = nextUrl
                    if (SilentRenewal.isJwappPage(currentUrl) && !currentUrl.contains("ticket=")) {
                        runCatching { manager.flush() }
                        return runCatching { manager.getCookie(CTGU_COOKIE_URL) }.getOrNull()
                    }
                } else {
                    if (SilentRenewal.isJwappPage(currentUrl)) {
                        runCatching { manager.flush() }
                        return runCatching { manager.getCookie(CTGU_COOKIE_URL) }.getOrNull()
                    }
                    return null
                }
            } catch (_: Exception) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        runCatching { manager.flush() }
        return if (SilentRenewal.isJwappPage(currentUrl)) {
            runCatching { manager.getCookie(CTGU_COOKIE_URL) }.getOrNull()
        } else null
    }
}
