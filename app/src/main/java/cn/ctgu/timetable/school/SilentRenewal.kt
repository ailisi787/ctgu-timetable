package cn.ctgu.timetable.school

/** 静默续期的结果。 */
internal enum class RenewOutcome {
    /** CAS 凭已有登录态自动回跳，并且新的会话已经过接口验证。 */
    RENEWED,

    /** 学校把登录表单渲染出来了：统一身份认证也过期了，必须让用户重新登录。 */
    NEEDS_PASSWORD,

    /** 页面根本没加载出来：网络问题，不能据此清掉登录态。 */
    NETWORK_ERROR,

    /** 等不到结果（页面一直没回跳或网络太慢）。 */
    TIMEOUT,
}

/** 会话探测结果。 */
internal enum class VerifyOutcome {
    /** Cookie 能正常访问需要登录的接口。 */
    OK,

    /** 接口把请求打回了登录页，会话确实无效。 */
    EXPIRED,

    /** 探测请求本身失败（断网、WAF 拦截等），不能据此判断会话有效性。 */
    UNREACHABLE,
}

/**
 * 会话过期后的无感续期：让隐藏的 WebView 重新打开教务模块页，
 * 教务会跳到学校统一身份认证，而 CAS 仍认得 WebView 里保存的登录 Cookie，
 * 于是自动回跳并下发新的 JSESSIONID。
 *
 * 注意：不能把「Cookie 字符串变了」当成续期成功 —— 模块页每次加载都会刷新 WAF 的 _WEU，
 * 跳 CAS 前也可能先下发一个未认证的 JSESSIONID。这里只在拿到候选 Cookie 后
 * 真正调用一次需要登录的接口（verifySession），通过才算续期成功。
 *
 * 页面加载、Cookie 读写、接口探测都由调用方注入，方便用假时钟在单元测试里覆盖各种时序。
 */
internal class SilentRenewal(
    private val load: () -> Unit,
    private val currentCookie: () -> String?,
    private val loadedPage: () -> String?,
    private val loadError: () -> String?,
    private val verifySession: (String) -> VerifyOutcome,
    private val adoptCookie: () -> Boolean,
    private val checkAlive: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun run(timeoutMs: Long): RenewOutcome {
        val before = currentCookie()
        val beforeSession = sessionId(before)
        load()
        val deadline = now() + timeoutMs
        var lastVerifyAt: Long? = null

        while (now() < deadline) {
            checkAlive()
            if (loadError() != null) return RenewOutcome.NETWORK_ERROR

            val page = loadedPage()
            if (page != null && isLoginPage(page)) {
                // 登录页可能只是 CAS 自动回跳的中间页：学校统一认证仍有效时，
                // 它会自己跳走。给它足够的时间，并在期间持续观察是否已经离开；
                // 只有登录页一直停在那里，才说明真的需要用户输密码。
                val seenAt = now()
                var leftLoginPage = false
                while (now() - seenAt < LOGIN_PAGE_GRACE_MS) {
                    checkAlive()
                    if (loadError() != null) return RenewOutcome.NETWORK_ERROR
                    val current = loadedPage()
                    if (current == null || !isLoginPage(current)) {
                        leftLoginPage = true
                        break
                    }
                    sleep(POLL_MS)
                }
                if (!leftLoginPage && loadedPage()?.let(::isLoginPage) == true) {
                    return RenewOutcome.NEEDS_PASSWORD
                }
            }

            val live = currentCookie()
            val liveSession = sessionId(live)
            val sessionChanged = liveSession != null && liveSession != beforeSession
            val pageReturned = page != null && isJwappPage(page)
            val sinceVerify = lastVerifyAt?.let { now() - it } ?: Long.MAX_VALUE
            if (live != null && liveSession != null && (sessionChanged || pageReturned) &&
                sinceVerify >= VERIFY_INTERVAL_MS
            ) {
                lastVerifyAt = now()
                if (verifySession(live) == VerifyOutcome.OK && adoptCookie()) {
                    return RenewOutcome.RENEWED
                }
            }
            sleep(POLL_MS)
        }

        // 刚好在截止前完成的情况：最后再验证一次
        val last = currentCookie()
        val lastSession = sessionId(last)
        if (last != null && lastSession != null && lastSession != beforeSession &&
            verifySession(last) == VerifyOutcome.OK && adoptCookie()
        ) {
            return RenewOutcome.RENEWED
        }
        return RenewOutcome.TIMEOUT
    }

    companion object {
        private const val POLL_MS = 350L
        // 登录页可能是 CAS 自动回跳或静默自动填充提交的中间页，给慢网留足时间
        private const val LOGIN_PAGE_GRACE_MS = 16_000L
        private const val VERIFY_INTERVAL_MS = 2_000L

        /** 取出 Cookie 里的 JSESSIONID 值；没有就返回 null。 */
        fun sessionId(cookie: String?): String? = cookie
            ?.split(';')
            ?.asSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("JSESSIONID=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }

        fun isLoginPage(url: String): Boolean =
            url.contains("dbLogin", ignoreCase = true) ||
                url.contains("authserver", ignoreCase = true) ||
                url.contains("/cas/", ignoreCase = true)

        /** 教务站内的正常页面（排除登录页与 CAS 页）。 */
        fun isJwappPage(url: String): Boolean =
            !isLoginPage(url) &&
                (url.startsWith(CTGU_BASE_URL) || url.startsWith("https://$CTGU_HOST", ignoreCase = true))
    }
}

/**
 * 隐藏预热 WebView 的状态跟踪（主线程写回调，工作线程轮询）。
 * generation 与页面 URL/错误在同一把锁下原子更新，避免旧页面迟到的
 * onPageFinished 覆盖新发起的预热请求。
 */
internal class WarmupTracker {
    data class Snapshot(
        val generation: Long,
        val startedUrl: String?,
        val finishedUrl: String?,
        val error: String?,
    )

    private var state = Snapshot(generation = 0L, startedUrl = null, finishedUrl = null, error = null)

    @Synchronized
    fun begin(): Long {
        val next = state.generation + 1
        state = Snapshot(generation = next, startedUrl = null, finishedUrl = null, error = null)
        return next
    }

    @Synchronized
    fun onStarted(generation: Long, url: String?) {
        if (generation != state.generation) return
        state = state.copy(startedUrl = url, finishedUrl = null)
    }

    @Synchronized
    fun onFinished(generation: Long, url: String?): Boolean {
        if (generation != state.generation) return false
        state = state.copy(startedUrl = url, finishedUrl = url)
        return true
    }

    @Synchronized
    fun onFailed(generation: Long, url: String?) {
        if (generation != state.generation) return
        state = state.copy(startedUrl = null, finishedUrl = null, error = url ?: "load-failed")
    }

    @Synchronized
    fun snapshot(): Snapshot = state
}
