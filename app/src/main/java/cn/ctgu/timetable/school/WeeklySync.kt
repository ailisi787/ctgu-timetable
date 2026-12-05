package cn.ctgu.timetable.school

import android.content.Context
import androidx.work.*
import cn.ctgu.timetable.data.LocalTimetableStore
import cn.ctgu.timetable.data.TimetableDatabase
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// All cookie and timetable writes share this queue, including background work.
internal object SchoolWorkQueue {
    val executor = Executors.newSingleThreadExecutor()
    val accountEpoch = SessionEpoch()
    val backgroundTasks = AtomicInteger()
}

internal object WeeklySync {
    private const val NAME = "weekly-school-sync"
    fun prefs(context: Context) = context.getSharedPreferences("sync_schedule", Context.MODE_PRIVATE)
    fun schedule(context: Context, successfulAt: Long, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val request = OneTimeWorkRequestBuilder<WeeklySyncWorker>()
            .setInitialDelay(SyncTiming.automaticDelay(successfulAt, prefs(context).getLong("attempt", 0),
                System.currentTimeMillis()), TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, SyncTiming.RETRY, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
    }
    fun cancel(context: Context) {
        SchoolWorkQueue.accountEpoch.invalidate()
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
        prefs(context).edit().clear().apply()
    }
    fun attempt(context: Context) { prefs(context).edit().putLong("attempt", System.currentTimeMillis()).apply() }
    fun result(context: Context, error: String?) {
        prefs(context).edit().putLong("result", System.currentTimeMillis()).putString("error", error).apply()
    }
}

/**
 * 每周后台同步。后台没有网页环境，无法走 CAS 静默续期，
 * 因此会话失效时只保留登录信息，等用户下次打开应用由前台 WebView 自动恢复。
 */
class WeeklySyncWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val ticket = SchoolWorkQueue.accountEpoch.current()
        SchoolWorkQueue.backgroundTasks.incrementAndGet()
        return try {
            SchoolWorkQueue.executor.submit<Result> {
                val guard = {
                    SchoolWorkQueue.accountEpoch.check(ticket)
                    if (isStopped) throw SchoolFailure("操作已取消。")
                }
                try {
                    guard()
                    val vault = LoginVault(applicationContext)
                    val saved = vault.load() ?: return@submit Result.success()
                    val liveCookie = runCatching {
                        android.webkit.CookieManager.getInstance().getCookie(CTGU_COOKIE_URL)
                    }.getOrNull()
                    val login = if (!liveCookie.isNullOrBlank() && liveCookie.contains("JSESSIONID")) {
                        CtguSession(liveCookie, saved.account)
                    } else saved
                    val store = LocalTimetableStore(TimetableDatabase.get(applicationContext).timetable())
                    val local = store.load() ?: return@submit Result.success()
                    // Recheck after waiting for the shared queue: a manual attempt or restore may have run first.
                    if (!SyncTiming.due(local.successfulAt, WeeklySync.prefs(applicationContext).getLong("attempt", 0),
                            System.currentTimeMillis())) {
                        WeeklySync.schedule(applicationContext, local.successfulAt, ExistingWorkPolicy.APPEND_OR_REPLACE)
                        return@submit Result.success()
                    }
                    WeeklySync.attempt(applicationContext)
                    // 学校可能已经换学期：旧学期也能查，不能拿它刷成功时间掩盖换学期
                    val liveTerm = runCatching { SchoolApi(login).currentTermId() }.getOrNull()
                    if (liveTerm != null && liveTerm != local.download.semester.id) {
                        WeeklySync.result(applicationContext, "学校已切换到新学期，请打开应用同步新课表。")
                        WeeklySync.schedule(applicationContext, local.successfulAt, ExistingWorkPolicy.APPEND_OR_REPLACE)
                        return@submit Result.success()
                    }
                    val downloaded = SchoolApi(login).semester(local.download.semester)
                    SchoolWorkQueue.accountEpoch.commit(ticket) {
                        guard()
                        val stored = store.save(login.account, downloaded, System.currentTimeMillis())
                        WeeklySync.result(applicationContext, null)
                        WeeklySync.schedule(applicationContext, stored.successfulAt, ExistingWorkPolicy.APPEND_OR_REPLACE)
                    }
                    Result.success()
                } catch (e: SchoolSessionExpired) {
                    // 后台没有 WebView，没法静默续期。不要清掉登录信息：
                    // 下次打开应用时前台会借 CAS 登录态自动恢复。
                    // 把本次尝试记为未发生，让前台一打开就能重新同步。
                    WeeklySync.prefs(applicationContext).edit().putLong("attempt", 0).apply()
                    Result.success()
                } catch (e: Exception) {
                    if (isStopped || SchoolWorkQueue.accountEpoch.current() != ticket) Result.success()
                    else {
                        WeeklySync.result(applicationContext, if (e is SchoolFailure) e.message else "自动同步失败，请稍后重试。")
                        Result.retry()
                    }
                }
            }.get()
        } catch (_: Exception) { Result.retry() }
        finally { SchoolWorkQueue.backgroundTasks.decrementAndGet() }
    }
}
