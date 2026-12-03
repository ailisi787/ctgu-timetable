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

    class SessionExpired : Exception("雨课堂登录已过期")

    private val base = "https://changjiang.yuketang.cn"

    /** 拉取全部课程的待办，只保留带截止时间、未过期、有名字的条目。 */
    fun syncAll(now: Long = System.currentTimeMillis()): List<HomeworkItem> {
        val cookie = CookieManager.getInstance().getCookie(base) ?: ""
        if (cookie.isBlank()) throw SessionExpired()
        val courses = courses(cookie)
        if (courses.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(4)
        return try {
            val tasks = courses.map { course ->
                pool.submit(Callable { courseTodos(cookie, course, now) })
            }
            tasks.flatMap { it.get(25, TimeUnit.SECONDS) }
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
        return array.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            // type=5 是作业卷；0/7 是课程视频节点、导论等，不算作业
            if (obj.long("type") != 5L) return@mapNotNull null
            // 雨课堂「未完成」只统计 30 天内到期的作业，与网页口径保持一致
            if (obj.boolean("within_30_days") != true) return@mapNotNull null
            val title = obj.string("name")?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val deadline = obj.long("score_deadline_ts") ?: return@mapNotNull null
            if (obj.boolean("is_expired") == true) return@mapNotNull null
            if (deadline <= 0) return@mapNotNull null
            val leaf = obj.string("leaf_type_id") ?: obj.string("leaf_id") ?: title
            val link = obj.string("link_url") ?: "$base/m/v2"
            HomeworkItem(
                id = "ykt|${course.classroomId}|$leaf|$deadline",
                title = title.take(160),
                source = course.courseName.take(60),
                deadlineText = obj.string("score_deadline") ?: "",
                deadlineMillis = deadline,
                url = link,
                importedAt = now,
            )
        }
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
