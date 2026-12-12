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
import java.util.concurrent.TimeUnit

/**
 * 教务会话的存活维护：学校 jwapp 的 JSESSIONID 是短会话，空闲一段时间就过期。
 * 前台每 10 分钟会重新加载一次课表页；这里在后台每 20 分钟用同一个 Cookie
 * 请求一次需要登录的接口，尽量让会话保持活跃。
 *
 * 后台没有网页环境，不能走 CAS 静默续期；请求失败时只安静地跳过，
 * 等用户回到前台由隐藏 WebView 自动恢复。
 */
internal object SessionKeepAlive {
    private const val NAME = "session-keep-alive"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SessionKeepAliveWorker>(20, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}

class SessionKeepAliveWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val saved = runCatching { LoginVault(applicationContext).load() }.getOrNull()
            ?: return Result.success()
        val live = runCatching {
            CookieManager.getInstance().getCookie(CTGU_COOKIE_URL)
        }.getOrNull()
        val cookie = live?.takeIf { it.contains("JSESSIONID") } ?: saved.cookie
        return try {
            SchoolApi(CtguSession(cookie, saved.account)).verifySession()
            Result.success()
        } catch (_: Exception) {
            // 后台不重试、不清登录态；下次打开 App 会自动预热 / 静默续期
            Result.success()
        }
    }
}
