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

    /** 雨课堂里的考试 / 测验。 */
    data class YuketangExam(
        val id: String,
        val title: String,
        val course: String,
        val startMillis: Long?,
        val deadlineMillis: Long?,
        val status: String,
        val score: Double?,
        val url: String,
    )

    data class ExamSyncResult(
        val exams: List<YuketangExam>,
        val needsLogin: Boolean = false,
        val failedCourses: Int = 0,
    )

    class SessionExpired : Exception("雨课堂登录已过期")

    private val base = "https://changjiang.yuketang.cn"

    companion object {
        private const val EXAM_CACHE_MS = 120_000L
        @Volatile private var cachedExams: ExamSyncResult? = null
        @Volatile private var cachedExamsAt = 0L
    }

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

    /**
     * 拉取雨课堂里的考试 / 测验。两分钟内重复打开考试页会复用上一次结果，
     * 手动刷新时传 force=true 强制重新拉取。
     */
    fun exams(now: Long = System.currentTimeMillis(), force: Boolean = false): ExamSyncResult {
        if (!force) {
            val cached = cachedExams
            if (cached != null && System.currentTimeMillis() - cachedExamsAt < EXAM_CACHE_MS) return cached
        }
        val result = fetchExams(now)
        if (!result.needsLogin && result.exams.isNotEmpty()) {
            cachedExams = result
            cachedExamsAt = System.currentTimeMillis()
        }
        return result
    }

    /**
     * 拉取雨课堂里的考试 / 测验：
     * 1. 各课程待办里名字像考试、测试、期中、期末的条目（含已经结束的，方便看成绩）；
     * 2. 雨课堂「即将开始」的考试 / 测验接口。
     */
    private fun fetchExams(now: Long): ExamSyncResult {
        val cookie = CookieManager.getInstance().getCookie(base) ?: ""
        if (cookie.isBlank()) return ExamSyncResult(emptyList(), needsLogin = true)
        val courses = try {
            courses(cookie)
        } catch (_: SessionExpired) {
            return ExamSyncResult(emptyList(), needsLogin = true)
        }
        if (courses.isEmpty()) return ExamSyncResult(emptyList())
        val courseNames = courses.associate { it.classroomId to it.courseName }
        val exams = mutableListOf<YuketangExam>()
        val seen = mutableSetOf<String>()
        val completedQuizIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val pool = Executors.newFixedThreadPool(4)
        var failed = 0
        try {
            val tasks = courses.map { course ->
                pool.submit(Callable { courseExams(cookie, course, now, completedQuizIds) })
            }
            for ((index, task) in tasks.withIndex()) {
                try {
                    for (exam in task.get(45, TimeUnit.SECONDS)) {
                        if (seen.add(exam.id)) exams += exam
                    }
                } catch (e: java.util.concurrent.ExecutionException) {
                    if (e.cause is SessionExpired) return ExamSyncResult(exams, needsLogin = true, failedCourses = failed)
                    failed++
                } catch (_: java.util.concurrent.TimeoutException) {
                    task.cancel(true)
                    failed++
                }
            }
        } finally {
            pool.shutdownNow()
        }
        // 「即将开始」的考试 / 测验：已经出现在待办里的（特别是已经完成的）不重复添加
        try {
            val root = JsonParser.parseString(get(cookie, "/v/rain_exam/get_upcoming_exam/")).asJsonObject
            val data = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
            data?.forEach { element ->
                val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val type = obj.string("type").orEmpty()
                val title = obj.string("title")?.trim().takeIf { !it.isNullOrBlank() } ?: return@forEach
                if (!YuketangExamRules.isUpcomingExam(type, title)) return@forEach
                val id = obj.long("id") ?: return@forEach
                val key = "quiz:$id"
                if (key in completedQuizIds || key in seen) return@forEach
                val classroomId = obj.long("classroom_id") ?: 0
                val start = (obj.double("start_time") ?: 0.0).takeIf { it > 0 }?.let { (it * 1000).toLong() }
                val end = (obj.double("end_time") ?: 0.0).takeIf { it > 0 }?.let { (it * 1000).toLong() }
                val url = if (type == "quiz") "$base/v/quiz/quiz_info/$id"
                else "$base/v/index/course/normalcourse/examcover/$classroomId/$id"
                if (seen.add(key)) {
                    exams += YuketangExam(
                        id = key,
                        title = title.take(120),
                        course = courseNames[classroomId] ?: obj.string("classroom_name") ?: "雨课堂",
                        startMillis = start,
                        deadlineMillis = end,
                        status = YuketangExamRules.statusFor(start, end, now, completed = false),
                        score = null,
                        url = url,
                    )
                }
            }
        } catch (_: SessionExpired) {
            return ExamSyncResult(exams, needsLogin = true, failedCourses = failed)
        } catch (_: Exception) {
            // 即将考试接口失败不影响待办里已经拿到的考试
        }
        return ExamSyncResult(
            exams.sortedWith(
                compareBy<YuketangExam> { statusRank(it.status) }
                    .thenBy { it.startMillis ?: it.deadlineMillis ?: Long.MAX_VALUE }
                    .thenBy { it.title }
            ),
            failedCourses = failed,
        )
    }

    private fun statusRank(status: String): Int = when (status) {
        "进行中" -> 0
        "未开始" -> 1
        "已完成" -> 2
        "已结束" -> 3
        else -> 4
    }

    private fun courseExams(
        cookie: String,
        course: Course,
        now: Long,
        completedQuizIds: MutableSet<String>,
    ): List<YuketangExam> {
        val array = todoItems(cookie, course)
        val result = mutableListOf<YuketangExam>()
        array.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val type = obj.long("type") ?: return@forEach
            val title = obj.string("name")?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
            val link = obj.string("link_url").orEmpty()
            if (type == 9L) {
                // type 9 是测验结果：link_url 形如 /v/quiz/quiz_result/{id}/
                val quizId = Regex("/v/quiz/quiz_result/(\\d+)").find(link)?.groupValues?.getOrNull(1)
                if (quizId != null) completedQuizIds += "quiz:$quizId"
                if (!YuketangExamRules.isExamName(title)) return@forEach
                result += YuketangExam(
                    id = if (quizId != null) "quiz:$quizId" else "quiz|${course.classroomId}|$title",
                    title = title.take(120),
                    course = course.courseName,
                    startMillis = null,
                    deadlineMillis = null,
                    status = "已完成",
                    score = null,
                    url = link.ifBlank { "$base/m/v2" },
                )
                return@forEach
            }
            if (type != 5L) return@forEach
            if (!YuketangExamRules.isExamName(title)) return@forEach
            val examId = obj.string("leaf_type_id") ?: return@forEach
            val deadline = obj.long("score_deadline_ts")?.takeIf { it > 0 }
            val expired = obj.boolean("is_expired") == true
            val cover = examCover(cookie, course.classroomId, examId)
            val completed = cover?.status != null && cover.status >= 2
            val status = YuketangExamRules.examStatus(
                completed = completed,
                expired = expired,
                startMillis = cover?.startTime,
                deadlineMillis = deadline,
                now = now,
            )
            result += YuketangExam(
                id = "exam|${course.classroomId}|$examId",
                title = title.take(120),
                course = course.courseName,
                startMillis = cover?.startTime,
                deadlineMillis = deadline,
                status = status,
                score = cover?.score,
                url = link.ifBlank { "$base/v/index/course/normalcourse/examcover/${course.classroomId}/$examId" },
            )
        }
        return result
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

    /** 某门课的原始待办列表（作业、考试、课件等都混在里面）。 */
    private fun todoItems(cookie: String, course: Course): com.google.gson.JsonArray {
        val detailRoot = JsonParser
            .parseString(get(cookie, "/v2/api/web/classrooms/${course.classroomId}?role=5"))
            .asJsonObject
        val detail = detailRoot.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: if (detailRoot.has("op") || detailRoot.has("url")) throw SessionExpired() else return com.google.gson.JsonArray()
        val sku = detail.long("free_sku_id") ?: return com.google.gson.JsonArray()
        val root = JsonParser
            .parseString(
                get(cookie, "/c27/online_courseware/course/classroom/${course.classroomId}/$sku/todo_list/?client_type=h5")
            )
            .asJsonObject
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: if (root.has("op") || root.has("url")) throw SessionExpired() else return com.google.gson.JsonArray()
        return data.get("result")?.takeIf { it.isJsonArray }?.asJsonArray ?: com.google.gson.JsonArray()
    }

    private fun courseTodos(cookie: String, course: Course, now: Long): List<HomeworkItem> {
        val array = todoItems(cookie, course)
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

    private data class ExamCoverInfo(val status: Int?, val score: Double?, val startTime: Long?)

    /**
     * 作业 / 考试详情页：status 0=未开始、1=进行中、>=2 已提交/已完成；
     * score 是得分，startTime 是开始时间（毫秒）。查不到返回 null。
     */
    private fun examCover(cookie: String, classroomId: Long, examId: String): ExamCoverInfo? {
        // 单个条目的状态查不到时按「未知」处理并保留，宁可多显示一条，
        // 也不要因为一次状态请求失败把整份清单弄丢。
        val body = try {
            get(cookie, "/v/exam/cover?exam_id=$examId&classroom_id=$classroomId")
        } catch (_: Exception) {
            return null
        }
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        if (root.get("success")?.takeIf { it.isJsonPrimitive }?.asBoolean == false) return null
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val result = data.get("result")?.takeIf { it.isJsonObject }?.asJsonObject
        return ExamCoverInfo(
            status = result?.get("status")?.takeIf { it.isJsonPrimitive }?.asInt,
            score = result?.double("score"),
            startTime = data.long("start_time")?.takeIf { it > 0 },
        )
    }

    private fun examStatus(cookie: String, classroomId: Long, examId: String): Int? =
        examCover(cookie, classroomId, examId)?.status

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

    private fun JsonObject.double(key: String): Double? {
        val element: JsonElement = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { element.asDouble }.getOrNull()
    }
}

/** 雨课堂考试 / 测验的识别与状态规则。 */
internal object YuketangExamRules {
    private val EXAM_KEYWORDS = listOf("考试", "测试", "测验", "期中", "期末", "补考", "重修")

    fun isExamName(title: String): Boolean = EXAM_KEYWORDS.any { title.contains(it) }

    /** 「即将开始」接口里，考试（exam）全部保留；测验（quiz）只保留名字像考试的。 */
    fun isUpcomingExam(type: String?, title: String): Boolean = type == "exam" || isExamName(title)

    /** 待办里的考试状态：已完成优先，其次看是否截止、是否还没开始。 */
    fun examStatus(
        completed: Boolean,
        expired: Boolean,
        startMillis: Long?,
        deadlineMillis: Long?,
        now: Long,
    ): String = when {
        completed -> "已完成"
        expired || (deadlineMillis != null && deadlineMillis <= now) -> "已结束"
        startMillis != null && startMillis > now -> "未开始"
        else -> "进行中"
    }

    /** 「即将开始」接口的状态：只有开始时间、结束时间或已完成三种信息。 */
    fun statusFor(startMillis: Long?, endMillis: Long?, now: Long, completed: Boolean): String = when {
        completed -> "已完成"
        startMillis != null && startMillis > now -> "未开始"
        endMillis != null && endMillis > 0 && endMillis <= now -> "已结束"
        startMillis != null || (endMillis != null && endMillis > 0) -> "进行中"
        else -> "待定"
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
