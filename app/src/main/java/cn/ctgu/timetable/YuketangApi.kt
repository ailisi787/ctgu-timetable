package cn.ctgu.timetable

import android.webkit.CookieManager
import cn.ctgu.timetable.school.MOBILE_UA
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 长江雨课堂网页接口：直接读取「我听的课」+ 每门课的待办列表，
 * 打开 App 就能同步全部课程的作业，不需要在网页里逐个点开。
 */
internal class YuketangApi {

    data class Course(val classroomId: Long, val courseName: String)

    /** 同步结果：items 是本次拉到的未完成作业，failedCourseIds 是没能取到的课程。 */
    data class SyncResult(val items: List<HomeworkItem>, val failedCourseIds: Set<Long>)

    class SessionExpired : Exception("雨课堂登录已过期")

    private val base = "https://changjiang.yuketang.cn"

    /** 拉取全部课程的待办，只保留带截止时间、未过期、未完成的作业。 */
    fun syncAll(now: Long = System.currentTimeMillis()): SyncResult {
        val cookie = CookieManager.getInstance().getCookie(base) ?: ""
        if (cookie.isBlank()) throw SessionExpired()
        val courses = courses(cookie)
        if (courses.isEmpty()) return SyncResult(emptyList(), emptySet())
        val pool = Executors.newFixedThreadPool(4)
        return try {
            val tasks = courses.map { course ->
                pool.submit(Callable { courseTodos(cookie, course, now) })
            }
            val items = mutableListOf<HomeworkItem>()
            val failed = mutableSetOf<Long>()
            for ((index, task) in tasks.withIndex()) {
                try {
                    items += task.get(45, TimeUnit.SECONDS)
                } catch (e: java.util.concurrent.ExecutionException) {
                    // 登录失效要整体失败；某一门课临时出错只跳过它，不要拖累其它课程
                    if (e.cause is SessionExpired) throw e.cause as SessionExpired
                    failed += courses[index].classroomId
                } catch (_: java.util.concurrent.TimeoutException) {
                    task.cancel(true)
                    failed += courses[index].classroomId
                }
            }
            if (items.isEmpty() && failed.size == courses.size) {
                throw IllegalStateException("所有课程都没有同步成功，请稍后重试")
            }
            SyncResult(items, failed)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun courses(cookie: String): List<Course> {
        val root = JsonParser.parseString(get(cookie, "/v/course_meta/learning_list/")).asJsonObject
        val data = root.get("data")
        // 登录过期时接口会返回 HTTP 200 + {"url":"/login/weixinapp/...","op":"mobile_redirect"}，
        // 这不能当成「没有课程」，否则同步会把作业清单清空。
        if (data == null || !data.isJsonArray) throw SessionExpired()
        return data.asJsonArray.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val id = obj.long("classroom_id") ?: return@mapNotNull null
            val name = obj.string("course_name") ?: obj.string("classroom_name") ?: return@mapNotNull null
            Course(id, name)
        }.distinctBy { it.classroomId }
    }

    private fun courseTodos(cookie: String, course: Course, now: Long): List<HomeworkItem> {
        val detailRoot = JsonParser
            .parseString(get(cookie, "/v2/api/web/classrooms/${course.classroomId}?role=5"))
            .asJsonObject
        val detail = detailRoot.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: if (detailRoot.has("op") || detailRoot.has("url")) throw SessionExpired() else return emptyList()
        val sku = detail.long("free_sku_id") ?: return emptyList()
        val root = JsonParser
            .parseString(
                get(cookie, "/c27/online_courseware/course/classroom/${course.classroomId}/$sku/todo_list/?client_type=h5")
            )
            .asJsonObject
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: if (root.has("op") || root.has("url")) throw SessionExpired() else return emptyList()
        val array = data.get("result")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        data class Candidate(val item: HomeworkItem, val examId: String, val type: Long)

        val candidates = array.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val type = obj.long("type") ?: return@mapNotNull null
            val title = obj.string("name")?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val deadline = obj.long("score_deadline_ts") ?: return@mapNotNull null
            // 不再用 within_30_days 过滤：新发布的作业截止日期常常超过 30 天，
            // 但仍然是未完成作业，应该出现在清单里。
            if (!YuketangHomeworkRules.shouldInclude(type, obj.boolean("is_expired"), deadline, now, null)) {
                return@mapNotNull null
            }
            val leaf = obj.string("leaf_type_id") ?: obj.string("leaf_id") ?: title
            val link = obj.string("link_url")?.takeIf { it.isNotBlank() } ?: "$base/m/v2"
            Candidate(
                HomeworkItem(
                    id = "ykt|${course.classroomId}|$leaf|$deadline",
                    title = title.take(160),
                    source = course.courseName.take(60),
                    deadlineText = obj.string("score_deadline") ?: "",
                    deadlineMillis = deadline,
                    url = link,
                    importedAt = now,
                ),
                examId = obj.string("leaf_type_id").orEmpty(),
                type = type,
            )
        }
        // 作业卷（type=5）再看一次详情页的作答状态：已提交/已完成的不要再出现，
        // 未作答（status 0/1）或状态未知的保留。
        return candidates.mapNotNull { candidate ->
            if (candidate.type == 5L && candidate.examId.isNotBlank()) {
                val status = examStatus(cookie, course.classroomId, candidate.examId)
                if (YuketangHomeworkRules.isCompleted(status)) return@mapNotNull null
            }
            candidate.item
        }
    }

    /** 作业详情页的作答状态：0=未开始，1=进行中，>=2 已提交/已完成；拿不到返回 null。 */
    private fun examStatus(cookie: String, classroomId: Long, examId: String): Int? {
        // 单个作业的状态查不到时按「未知」处理并保留，宁可多显示一条，
        // 也不要因为一次状态请求失败把整份作业清单弄丢。
        val body = try {
            get(cookie, "/v/exam/cover?exam_id=$examId&classroom_id=$classroomId")
        } catch (_: Exception) {
            return null
        }
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        if (root.get("success")?.takeIf { it.isJsonPrimitive }?.asBoolean == false) return null
        val result = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("result")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return result.get("status")?.takeIf { it.isJsonPrimitive }?.asInt
    }

    private fun get(cookie: String, path: String): String {
        val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", MOBILE_UA)
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Referer", "$base/m/v2")
            // 雨课堂接口要求学堂标识，长江学堂的值为 changjiang
            setRequestProperty("XTBZ", "changjiang")
            setRequestProperty("Cookie", cookie)
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 401 || code == 403 || body.trimStart().startsWith("<")) {
                throw SessionExpired()
            }
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.long(key: String): Long? {
        val element: JsonElement = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { element.asLong }.getOrNull()
    }

    private fun JsonObject.boolean(key: String): Boolean? {
        val element: JsonElement = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { element.asBoolean }.getOrNull()
    }
}

/**
 * 雨课堂作业的收录规则。
 * type 5 是作业卷，type 6 是另一种「作业」条目；0/7/8/9 是视频、导论、课件、测验结果。
 * 截止时间超过 30 天的新作业也要收录，所以不能再用 within_30_days 过滤。
 */
internal object YuketangHomeworkRules {
    fun isHomeworkType(type: Long?): Boolean = type == 5L || type == 6L

    /** 作业详情页 status：0 未开始、1 进行中、>=2 已提交/已完成。 */
    fun isCompleted(examStatus: Int?): Boolean = examStatus != null && examStatus >= 2

    fun shouldInclude(type: Long?, expired: Boolean?, deadline: Long?, now: Long, examStatus: Int?): Boolean {
        if (!isHomeworkType(type)) return false
        if (expired == true) return false
        if (deadline == null || deadline <= 0 || deadline <= now) return false
        return !isCompleted(examStatus)
    }
}
