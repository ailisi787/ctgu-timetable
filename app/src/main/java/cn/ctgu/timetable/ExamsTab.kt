package cn.ctgu.timetable

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.ctgu.timetable.school.ExamTaskItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SHANGHAI = ZoneId.of("Asia/Shanghai")
private val EXAM_TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable
internal fun ExamsTab(
    tasks: List<ExamTaskItem>,
    loaded: Boolean,
    loading: Boolean,
    error: String?,
    semesterLabel: String,
    onRefresh: () -> Unit,
    onOpenHomework: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val today = remember { LocalDate.now(SHANGHAI) }
    val context = LocalContext.current
    val yktApi = remember { YuketangApi() }
    var yktExams by remember { mutableStateOf<List<YuketangApi.YuketangExam>>(emptyList()) }
    var yktLoading by remember { mutableStateOf(false) }
    var yktError by remember { mutableStateOf<String?>(null) }
    var yktNeedsLogin by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadYuketang(force: Boolean = false) {
        if (yktLoading) return
        yktLoading = true
        yktError = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { yktApi.exams(force = force) } }
            yktLoading = false
            outcome.onSuccess { sync ->
                yktExams = sync.exams
                yktNeedsLogin = sync.needsLogin
                yktError = if (sync.failedCourses > 0) {
                    "有 ${sync.failedCourses} 门课程获取失败，可稍后刷新"
                } else null
            }.onFailure { e ->
                if (e is YuketangApi.SessionExpired) yktNeedsLogin = true
                else yktError = "雨课堂考试同步失败：${e.message?.take(30) ?: "网络异常"}"
            }
        }
    }

    LaunchedEffect(Unit) { loadYuketang() }

    Column(modifier.fillMaxSize().background(palette.bgPage)) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.bgSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                EditorialEyebrow("EXAMS · 本学期")
                EditorialTitle("考试安排")
                Text(
                    semesterLabel.ifBlank { "教务考试与雨课堂考试" },
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Surface(
                onClick = { if (!loading) onRefresh() },
                shape = RoundedCornerShape(8.dp),
                color = Color.Transparent,
                border = BorderStroke(0.8.dp, palette.borderSubtle),
            ) {
                Text(
                    if (loading) "刷新中…" else "刷新",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

        if (!error.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.dangerSoft)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(error, color = palette.danger, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(
                    "重试",
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !loading) { onRefresh() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val useTwoColumns = maxWidth >= 720.dp
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    modifier = Modifier.widthIn(max = 920.dp).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "yuketang") {
                        YuketangExamsSection(
                            exams = yktExams,
                            loading = yktLoading,
                            error = yktError,
                            needsLogin = yktNeedsLogin,
                            onRefresh = { loadYuketang(force = true) },
                            onOpenHomework = onOpenHomework,
                            onOpenUrl = { url ->
                                if (url.isNotBlank()) {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                }
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)
                        Spacer(Modifier.height(10.dp))
                        EditorialEyebrow("EXAMS · 教务")
                        Text(
                            "教务考试",
                            fontFamily = FontFamily.Serif,
                            fontSize = 18.sp,
                            letterSpacing = (-0.2).sp,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Spacer(Modifier.height(2.dp))
                    }

                    when {
                        loading && !loaded -> item(key = "school_loading") {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(30.dp), color = palette.accent, strokeWidth = 3.dp)
                                Spacer(Modifier.height(10.dp))
                                Text("正在查询教务考试安排…", fontSize = 13.sp, color = palette.textSecondary)
                            }
                        }
                        tasks.isEmpty() -> item(key = "school_empty") {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    if (loaded) "本学期暂未公布教务考试安排" else "尚未加载教务考试安排",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text("学校公布考场信息后点击刷新即可查看", fontSize = 12.sp, color = palette.textMuted)
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = onRefresh,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                                ) {
                                    Text("刷新考试安排", color = Color.White)
                                }
                            }
                        }
                        useTwoColumns -> {
                            val pairs = tasks.chunked(2)
                            items(pairs.size, key = { idx -> "exam_row_$idx" }) { idx ->
                                val pair = pairs[idx]
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { task ->
                                        ExamCard(task, today, Modifier.weight(1f))
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        else -> items(tasks.size, key = { idx -> "${tasks[idx].courseName}_${tasks[idx].date}_$idx" }) { idx ->
                            ExamCard(tasks[idx], today, Modifier.fillMaxWidth())
                        }
                    }
                    item(key = "bottom") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun YuketangExamsSection(
    exams: List<YuketangApi.YuketangExam>,
    loading: Boolean,
    error: String?,
    needsLogin: Boolean,
    onRefresh: () -> Unit,
    onOpenHomework: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val palette = LocalAppPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            EditorialEyebrow("YUKETANG · 雨课堂")
            Text(
                "雨课堂考试",
                fontFamily = FontFamily.Serif,
                fontSize = 18.sp,
                letterSpacing = (-0.2).sp,
                color = palette.textPrimary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            if (loading) "同步中…" else "刷新",
            fontSize = 12.sp,
            color = palette.textSecondary,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !loading) { onRefresh() }
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
    Spacer(Modifier.height(8.dp))

    when {
        needsLogin -> Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text("登录雨课堂后，这里会显示雨课堂的考试和测验。", fontSize = 13.sp, color = palette.textSecondary)
            Spacer(Modifier.height(8.dp))
            Text(
                "去「作业」页登录雨课堂",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = palette.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenHomework)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        loading && exams.isEmpty() -> Row(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = palette.accent, strokeWidth = 2.dp)
            Spacer(Modifier.size(10.dp))
            Text("正在同步雨课堂考试…", fontSize = 13.sp, color = palette.textSecondary)
        }
        exams.isEmpty() -> Text(
            if (!error.isNullOrBlank()) error else "暂无雨课堂考试",
            fontSize = 13.sp,
            color = if (!error.isNullOrBlank()) palette.danger else palette.textMuted,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        else -> {
            exams.forEach { exam ->
                YuketangExamCard(exam, onOpenUrl)
                Spacer(Modifier.height(8.dp))
            }
            if (!error.isNullOrBlank()) {
                Text(error, fontSize = 12.sp, color = palette.danger, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
private fun YuketangExamCard(exam: YuketangApi.YuketangExam, onOpenUrl: (String) -> Unit) {
    val palette = LocalAppPalette.current
    val finished = exam.status == "已结束" || exam.status == "已完成"
    val timeText = buildString {
        val start = exam.startMillis?.let(::formatExamTime)
        val deadline = exam.deadlineMillis?.let(::formatExamTime)
        if (start != null && deadline != null) append("开始 $start · 截止 $deadline")
        else if (start != null) append("开始 $start")
        else if (deadline != null) append("截止 $deadline")
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.bgSurface,
        border = BorderStroke(0.6.dp, palette.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (finished) 0.72f else 1f)
            .clickable(enabled = exam.url.isNotBlank()) { onOpenUrl(exam.url) },
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    exam.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (finished) palette.bgElevated else palette.accent,
                ) {
                    Text(
                        exam.status,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (finished) palette.textMuted else Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(exam.course, fontSize = 12.sp, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (timeText.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(timeText, fontSize = 12.5.sp, color = palette.textSecondary)
            }
            exam.score?.let { score ->
                Spacer(Modifier.height(4.dp))
                Text("得分 ${formatScore(score)}", fontSize = 12.5.sp, color = palette.accent)
            }
        }
    }
}

private fun formatExamTime(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(SHANGHAI).format(EXAM_TIME_FORMAT)

private fun formatScore(score: Double): String =
    if (score % 1.0 == 0.0) score.toInt().toString()
    else String.format(java.util.Locale.US, "%.1f", score)

@Composable
private fun ExamCard(task: ExamTaskItem, today: LocalDate, modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    val parsedDate = remember(task.date) {
        if (task.date.length == 10) runCatching { LocalDate.parse(task.date) }.getOrNull() else null
    }
    val diffDays = parsedDate?.let { ChronoUnit.DAYS.between(today, it) }
    val ended = task.finished || (diffDays != null && diffDays < 0)
    val badgeText = when {
        task.finished -> "已结束"
        diffDays == null -> "待考"
        diffDays < 0 -> "已结束"
        diffDays == 0L -> "今天考试"
        else -> "还有 $diffDays 天"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.bgSurface,
        border = BorderStroke(0.6.dp, palette.borderSubtle),
        modifier = modifier.alpha(if (ended) 0.68f else 1f),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    task.courseName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (ended) palette.bgElevated else palette.accent,
                ) {
                    Text(
                        badgeText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (ended) palette.textMuted else Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val timeRange = buildString {
                append(task.date.ifBlank { "待定" })
                if (task.timeStart.isNotBlank()) {
                    append(" ${task.timeStart}")
                    if (task.timeEnd.isNotBlank()) append("—${task.timeEnd}")
                }
            }
            Text("时间：$timeRange", fontSize = 13.sp, color = palette.textSecondary)
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "考场：${task.placeName}",
                    fontSize = 13.sp,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    task.examTypeName,
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp).widthIn(max = 150.dp),
                )
            }
        }
    }
}
