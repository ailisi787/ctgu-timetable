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
)

/**
 * 雨课堂作业：MVP 阶段只保存"从网页导入"的结果，存在本地。
 */
internal class HomeworkStore(context: Context) {
    private val prefs = context.getSharedPreferences("yuketang_homework", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun load(): List<HomeworkItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<HomeworkItem>>() {}.type
            gson.fromJson<List<HomeworkItem>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun save(items: List<HomeworkItem>) {
        prefs.edit().putString(KEY_ITEMS, gson.toJson(items)).apply()
    }

    fun merge(existing: List<HomeworkItem>, incoming: List<HomeworkItem>): List<HomeworkItem> {
        val byId = LinkedHashMap<String, HomeworkItem>()
        existing.forEach { byId[it.id] = it }
        incoming.forEach { byId[it.id] = it }
        return byId.values.sortedWith(
            compareBy<HomeworkItem> { it.deadlineMillis ?: Long.MAX_VALUE }.thenBy { it.title }
        )
    }

    private companion object {
        const val KEY_ITEMS = "items_v1"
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
            if (date.isBefore(today.minusDays(30))) date = date.plusYears(1)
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
