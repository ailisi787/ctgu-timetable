package cn.ctgu.timetable

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import cn.ctgu.timetable.data.LocalTimetableStore
import cn.ctgu.timetable.data.TimetableDatabase
import cn.ctgu.timetable.school.SchoolCourse
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** 自己添加的课程/事件：开始前 15 分钟发一条本地通知。 */
internal object CourseReminders {
    const val CHANNEL_ID = "course_reminders"
    const val WORK_NAME = "course-reminders"
    private const val ONCE_TAG = "course-reminder-once"
    private const val LEAD_MINUTES = 15L

    /**
     * 按每个安排自己选的提前分钟数，给未来的安排各排一个一次性任务。
     * 15 分钟的周期任务只能兜底，5/10 分钟这种短提醒必须靠精确的一次性任务。
     */
    fun scheduleAll(context: Context, courses: List<SchoolCourse>) {
        createChannel(context)
        val manager = WorkManager.getInstance(context)
        runCatching { manager.cancelAllWorkByTag(ONCE_TAG) }
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.now(zone)
        courses.asSequence()
            .filter { it.manual && it.remind && !it.date.isBefore(now.toLocalDate()) }
            .forEach { course ->
                val start = course.date.atTime(course.start).atZone(zone)
                if (!start.isAfter(now)) return@forEach
                val lead = course.remindMinutes.coerceIn(1, 240).toLong()
                val notifyAt = start.minusMinutes(lead)
                val delay = Duration.between(now, notifyAt).toMillis().coerceAtLeast(0)
                val request = OneTimeWorkRequestBuilder<CourseReminderWorker>()
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .addTag(ONCE_TAG)
                    .build()
                manager.enqueue(request)
            }
    }

    fun ensureScheduled(context: Context) {
        createChannel(context)
        val request = PeriodicWorkRequestBuilder<CourseReminderWorker>(15, TimeUnit.MINUTES).build()
        runCatching {
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "上课提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "自己添加的课程或事件开始前的本地提醒"
                }
            )
        }
    }

    fun post(context: Context, course: SchoolCourse) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            course.localId?.hashCode() ?: course.name.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val detail = buildString {
            append(course.start)
            course.rooms.firstOrNull()?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            if (course.notes.isNotBlank()) append(" · ").append(course.notes.take(40))
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${course.name} 即将开始")
            .setContentText(detail)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching {
            manager.notify(course.localId?.hashCode() ?: course.name.hashCode(), notification)
        }
    }

    fun leadMinutes(): Long = LEAD_MINUTES

    /** 是否到了该提醒的时间（用户选的提前分钟数到开课之间）。 */
    fun shouldNotify(course: SchoolCourse, today: LocalDate, now: LocalTime): Boolean {
        if (!course.manual || !course.remind || course.date != today) return false
        val lead = course.remindMinutes.coerceIn(1, 240)
        val notifyAt = course.start.minusMinutes(lead.toLong())
        return !now.isBefore(notifyAt) && now.isBefore(course.start)
    }
}

class CourseReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        CourseReminders.createChannel(app)
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone)
        val now = LocalTime.now(zone)
        val courses = runCatching {
            LocalTimetableStore(TimetableDatabase.get(app).timetable()).load()?.effectiveCourses
        }.getOrNull().orEmpty()
        val prefs = app.getSharedPreferences("course_reminders", Context.MODE_PRIVATE)

        courses.asSequence()
            .filter { it.manual && it.remind && it.date == today }
            .forEach { course ->
                if (CourseReminders.shouldNotify(course, today, now)) {
                    val key = "${course.date}|${course.start}|${course.name}"
                    if (!prefs.getBoolean(key, false)) {
                        CourseReminders.post(app, course)
                        prefs.edit().putBoolean(key, true).apply()
                    }
                }
            }

        // 清理两天前的去重标记，避免首选项无限增长
        val cutoff = today.minusDays(2).toString()
        val stale = prefs.all.keys.filter { it.length > 10 && it.substringBefore('|') < cutoff }
        if (stale.isNotEmpty()) {
            prefs.edit().apply { stale.forEach { remove(it) } }.apply()
        }
        return Result.success()
    }
}
