package cn.ctgu.timetable

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

data class HomeworkItem(
    val id: String,
    val title: String,
    val source: String,
    val deadlineText: String,
    val deadlineMillis: Long?,
    val url: String,
    val importedAt: Long,
    /** 雨课堂考试 / 测验条目，和作业放在同一个清单里。 */
    val exam: Boolean = false,
    /** 考试状态：未开始 / 进行中 / 已结束 / 已完成。 */
    val statusText: String? = null,
    val score: Double? = null,
)

/**
 * 雨课堂作业：MVP 阶段只保存"从网页导入"的结果，存在本地。
 */
internal class HomeworkStore(context: Context) {
    private val prefs = context.getSharedPreferences("yuketang_homework", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun load(): List<HomeworkItem> = synchronized(LOCK) {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return@synchronized emptyList()
        runCatching {
            val type = object : TypeToken<List<HomeworkItem>>() {}.type
            gson.fromJson<List<HomeworkItem>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun save(items: List<HomeworkItem>) = synchronized(LOCK) {
        prefs.edit().putString(KEY_ITEMS, gson.toJson(items)).apply()
    }

    /** 读最新清单 → 变换 → 保存，整个过程加锁，避免前后台同时同步时互相覆盖。 */
    fun update(transform: (List<HomeworkItem>) -> List<HomeworkItem>): List<HomeworkItem> =
        synchronized(LOCK) {
            val next = transform(load())
            save(next)
            next
        }

    fun merge(existing: List<HomeworkItem>, incoming: List<HomeworkItem>): List<HomeworkItem> =
        synchronized(LOCK) {
            // 用「标题 + 截止时间」去重：同一条作业在不同页面被识别到也只保留一份。
            val byKey = LinkedHashMap<String, HomeworkItem>()
            existing.forEach { byKey[keyOf(it)] = it }
            incoming.forEach { byKey[keyOf(it)] = it }
            byKey.values.sortedWith(
                // 已完成的考试排到最后；其余按截止时间，未完成的作业和即将开始的考试优先
                compareBy<HomeworkItem> { it.exam && (it.statusText == "已完成" || it.statusText == "已结束") }
                    .thenBy { it.deadlineMillis ?: Long.MAX_VALUE }
                    .thenBy { it.title }
            )
        }

    private fun keyOf(item: HomeworkItem): String =
        // 接口条目的 id 已包含 classroomId + leaf + 截止时间，直接用它去重，
        // 避免同名课程（不同班级）里标题/截止日相同的作业被合并掉
        if (item.id.startsWith("ykt|")) item.id
        else item.title.trim() + "|" + item.source.trim() + "|" +
            (item.deadlineMillis?.let { it / 86_400_000 } ?: item.deadlineText)

    /** 上次停留的雨课堂页面，下次打开网页时直接回到作业页。 */
    fun lastPage(): String? = prefs.getString(KEY_LAST_PAGE, null)

    fun saveLastPage(url: String) {
        prefs.edit().putString(KEY_LAST_PAGE, url).apply()
    }

    /** 用户在本机删除/清空的作业 id：下次同步时不要自动恢复。 */
    fun deletedIds(): Set<String> = synchronized(LOCK) {
        prefs.getStringSet(KEY_DELETED, emptySet())?.toSet() ?: emptySet()
    }

    fun markDeleted(ids: Collection<String>) = synchronized(LOCK) {
        if (ids.isEmpty()) return@synchronized
        val merged = (deletedIds() + ids).toList().takeLast(MAX_DELETED)
        prefs.edit().putStringSet(KEY_DELETED, merged.toSet()).apply()
    }

    /** 清空 / 恢复时把「已删除」记录一起清掉，下一次同步才能重新拉回来。 */
    fun clearDeleted() = synchronized(LOCK) {
        prefs.edit().remove(KEY_DELETED).apply()
    }

    private companion object {
        val LOCK = Any()
        const val KEY_ITEMS = "items_v1"
        const val KEY_LAST_PAGE = "last_page"
        const val KEY_DELETED = "deleted_ids"
        const val MAX_DELETED = 500
    }
}

/** 从网页抓回来的一条原始记录。 */
internal data class ScrapedHomework(
    val text: String,
    val url: String,
    val pageTitle: String,
)

internal object HomeworkParser {
    private val yearMonthDay = Regex("(20\\d{2})[-/.](\\d{1,2})[-/.](\\d{1,2})(?:\\s+(\\d{1,2}):(\\d{2}))?")
    private val monthDay = Regex("(\\d{1,2})月(\\d{1,2})日(?:\\s*(\\d{1,2}):(\\d{2}))?")
    private val relative = Regex("(今天|明天|后天)(?:\\s*(\\d{1,2}):(\\d{2}))?")
    private val trailingTime = Regex("(\\d{1,2}):(\\d{2})")

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 自动识别时，文本里要出现这些词才当作作业，避免把课程介绍/公告收进来。 */
    private val AUTO_KEYWORDS = Regex("作业|习题|练习|提交|截止|待办|任务|报告|论文|测验")

    fun parse(scraped: List<ScrapedHomework>, now: Long = System.currentTimeMillis()): List<HomeworkItem> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val result = LinkedHashMap<String, HomeworkItem>()
        scraped.forEach { item ->
            val text = item.text.replace(Regex("\\s+"), " ").trim()
            if (text.isBlank()) return@forEach
            val deadline = findDeadline(text, today)
            var title = text
            deadline?.first?.let { title = title.replace(it, " ") }
            title = title.replace(Regex("[·•|\\-—]{2,}"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim(',', '，', '.', '。', ':', '：', ';', '；')
            // 去掉被日期分隔后残留在末尾的「截止 / 截止时间 / （11天后）」等词
            title = title.replace(Regex("\\s*[（(]\\s*\\d+\\s*天后\\s*[）)]"), " ")
            title = title.replace(Regex("\\s*(截止时间|截止日期|截止|截至)\\s*$"), "").trim()
            if (title.isBlank()) title = item.pageTitle.ifBlank { "雨课堂作业" }
            val id = "${title}|${deadline?.second ?: ""}|${item.url}"
            result[id] = HomeworkItem(
                id = id,
                title = title.take(160),
                source = item.pageTitle.take(60),
                deadlineText = deadline?.first ?: "",
                deadlineMillis = deadline?.second,
                url = item.url,
                importedAt = now,
            )
        }
        return result.values.sortedWith(
            compareBy<HomeworkItem> { it.deadlineMillis ?: Long.MAX_VALUE }.thenBy { it.title }
        )
    }

    /** 自动识别：只收「像作业 + 有截止时间」的条目，避免把普通课程内容也导进清单。 */
    fun parseAuto(scraped: List<ScrapedHomework>, now: Long = System.currentTimeMillis()): List<HomeworkItem> {
        return parse(scraped, now).filter { item ->
            item.deadlineMillis != null && (
                AUTO_KEYWORDS.containsMatchIn(item.title) ||
                    AUTO_KEYWORDS.containsMatchIn(item.source)
                )
        }
    }

    private fun findDeadline(text: String, today: LocalDate): Pair<String, Long>? {
        yearMonthDay.find(text)?.let { m ->
            val date = runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull() ?: return@let
            val time = timeOf(m.groupValues[4], m.groupValues[5]) ?: LocalTime.of(23, 59)
            return m.value to LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
        }
        monthDay.find(text)?.let { m ->
            var date = runCatching {
                LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }.getOrNull() ?: return@let
            // 年末年初时「12月25日」指的是去年；已过去的日期保持过去，不要加一年显示成未来
            if (date.isAfter(today.plusDays(180))) date = date.minusYears(1)
            val time = timeOf(m.groupValues[3], m.groupValues[4]) ?: LocalTime.of(23, 59)
            return m.value to LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
        }
        relative.find(text)?.let { m ->
            val offset = when (m.groupValues[1]) {
                "今天" -> 0L
                "明天" -> 1L
                else -> 2L
            }
            val time = timeOf(m.groupValues[2], m.groupValues[3]) ?: LocalTime.of(23, 59)
            return m.value to LocalDateTime.of(today.plusDays(offset), time)
                .atZone(zone).toInstant().toEpochMilli()
        }
        // 只有 “HH:mm” 时按今天算
        trailingTime.find(text)?.let { m ->
            val time = timeOf(m.groupValues[1], m.groupValues[2]) ?: return@let
            return m.value to LocalDateTime.of(today, time).atZone(zone).toInstant().toEpochMilli()
        }
        return null
    }

    private fun timeOf(hour: String, minute: String): LocalTime? {
        val h = hour.toIntOrNull() ?: return null
        val m = minute.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return LocalTime.of(h, m)
    }

    /** 供界面展示的倒计时文案。 */
    fun countdownText(deadlineMillis: Long?, now: Long = System.currentTimeMillis()): String {
        val millis = deadlineMillis ?: return "未识别截止时间"
        val diff = millis - now
        if (diff <= 0) return "已截止"
        val minutes = diff / 60_000
        val hours = minutes / 60
        val days = hours / 24
        return when {
            days >= 1 -> "还有 $days 天"
            hours >= 1 -> "还有 $hours 小时"
            else -> "还有 ${minutes.coerceAtLeast(1)} 分钟"
        }
    }
}
