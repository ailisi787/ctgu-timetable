package cn.ctgu.timetable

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.ctgu.timetable.school.ExamTaskItem
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@Composable
internal fun ExamsTab(
    tasks: List<ExamTaskItem>,
    loaded: Boolean,
    loading: Boolean,
    error: String?,
    semesterLabel: String,
    onRefresh: () -> Unit,
    onRelogin: () -> Unit,
    bottomBarPadding: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val today = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")) }

    Column(modifier.fillMaxSize()) {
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
                    semesterLabel.ifBlank { "当前学期考场与时间安排" },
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
                Text(
                    "重新登录",
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !loading) { onRelogin() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        when {
            loading && !loaded -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(34.dp), color = palette.accent, strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("正在查询考试安排…", fontSize = 13.sp, color = palette.textSecondary)
                    }
                }
            }
            tasks.isEmpty() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(
                            if (loaded) "本学期暂未公布考试安排" else "尚未加载考试安排",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("学校公布考场信息后点击刷新即可查看", fontSize = 12.sp, color = palette.textMuted)
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        ) {
                            Text("刷新考试安排", color = Color.White)
                        }
                    }
                }
            }
            else -> {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val useTwoColumns = maxWidth >= 720.dp
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        LazyColumn(
                            modifier = Modifier.widthIn(max = 920.dp).fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = bottomBarPadding),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (useTwoColumns) {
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
                            } else {
                                items(tasks.size, key = { idx -> "${tasks[idx].courseName}_${tasks[idx].date}_$idx" }) { idx ->
                                    ExamCard(tasks[idx], today, Modifier.fillMaxWidth())
                                }
                            }
                            item(key = "bottom") { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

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
