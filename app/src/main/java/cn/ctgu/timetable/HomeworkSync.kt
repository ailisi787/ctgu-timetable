package cn.ctgu.timetable

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * 雨课堂作业 / 考试的合并逻辑，前台同步和后台 worker 共用。
 * 列表为空（用户点过清空）时重新拉取；某门课程失败时保留它上一次的条目。
 */
internal fun mergeHomework(
    store: HomeworkStore,
    existing: List<HomeworkItem>,
    sync: YuketangApi.SyncResult,
): List<HomeworkItem> {
    val blocked = if (existing.isEmpty()) {
        store.clearDeleted()
        emptySet()
    } else {
        store.deletedIds()
    }
    val fresh = sync.items.filterNot { it.id in blocked }
    val failedPrefixes = sync.failedCourseIds.map { "ykt|$it|" }
    val oldForFailed = existing.filter { item -> failedPrefixes.any { item.id.startsWith(it) } }
    val kept = existing.filter { !it.id.startsWith("ykt|") } + oldForFailed
    return store.merge(kept, fresh)
}

internal object HomeworkSync {
    private const val PERIODIC = "yuketang-homework-periodic"

    /** 每 6 小时后台同步一次，打开作业页时即使很久没进来也能看到较新的清单。 */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<YuketangSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** 后台定期同步雨课堂作业与考试；登录失效或网络异常时保留旧清单，不打扰用户。 */
class YuketangSyncWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val store = HomeworkStore(applicationContext)
        val existing = store.load()
        return try {
            val sync = YuketangApi().syncAll()
            store.save(mergeHomework(store, existing, sync))
            Result.success()
        } catch (_: YuketangApi.SessionExpired) {
            // 等用户打开作业页用网页重新登录，后台不弹任何东西
            Result.success()
        } catch (_: Exception) {
            Result.success()
        }
    }
}
