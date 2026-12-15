package cn.ctgu.timetable

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.ctgu.timetable.school.CourseGradeItem
import cn.ctgu.timetable.school.GradeReport
import cn.ctgu.timetable.school.SemesterGradeGroup

@Composable
internal fun GradesTab(
    report: GradeReport?,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onRelogin: (() -> Unit)? = null,
    bottomBarPadding: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    var selectedSemesterId by remember { mutableStateOf("ALL") }
    var expandedKey by remember { mutableStateOf("") }

    val displayedGroups = remember(report, selectedSemesterId) {
        if (report == null) emptyList()
        else if (selectedSemesterId == "ALL") report.semesters
        else report.semesters.filter { it.semesterId == selectedSemesterId }
    }

    val heroGp = if (report == null) "--"
    else if (selectedSemesterId == "ALL") report.totalGp
    else displayedGroups.firstOrNull()?.semesterGp ?: "--"

    val heroCredits = if (report == null) "--"
    else if (selectedSemesterId == "ALL") report.totalCredits
    else displayedGroups.firstOrNull()?.semesterCredits ?: "--"

    val courseCount = displayedGroups.sumOf { it.lessons.size }

    Column(modifier.fillMaxSize()) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.bgSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                EditorialEyebrow("GRADES · 三峡大学教务")
                EditorialTitle("成绩查询")
                Text(
                    "直连三峡大学教务 · 点击课程查看分项",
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
                if (onRelogin != null) {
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
        }

        when {
            loading && report == null -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(34.dp), color = palette.accent, strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("正在从教务系统拉取成绩单…", fontSize = 13.sp, color = palette.textSecondary)
                    }
                }
            }
            report == null -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text("尚未加载成绩数据", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text("点击下方按钮向教务系统请求成绩记录", fontSize = 12.sp, color = palette.textMuted)
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        ) {
                            Text("立即查询成绩", color = Color.White)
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
                            contentPadding = PaddingValues(start = 16.dp, top = 14.dp, end = 16.dp, bottom = bottomBarPadding),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item(key = "hero") {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (palette.isDark) Color(0xFF272420) else Color(0xFF1C1A17),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                if (selectedSemesterId == "ALL") "总平均绩点 (GPA)" else "所选学期绩点 (GPA)",
                                                fontSize = 11.sp,
                                                color = Color(0xFFCFC8BB),
                                            )
                                            Text(
                                                heroGp,
                                                fontSize = 28.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.width(88.dp),
                                        ) {
                                            Text("已修学分", fontSize = 11.sp, color = Color(0xFFCFC8BB))
                                            Text(
                                                heroCredits,
                                                fontSize = 22.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.width(72.dp),
                                        ) {
                                            Text("课程门数", fontSize = 11.sp, color = Color(0xFFCFC8BB))
                                            Text(
                                                "$courseCount",
                                                fontSize = 22.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "pills") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(end = 16.dp, top = 2.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SemesterFilterChip("全部学期", selectedSemesterId == "ALL") {
                                        selectedSemesterId = "ALL"
                                    }
                                    report.semesters.forEach { group ->
                                        SemesterFilterChip(group.semesterLabel, selectedSemesterId == group.semesterId) {
                                            selectedSemesterId = group.semesterId
                                        }
                                    }
                                }
                            }

                            if (courseCount == 0) {
                                item(key = "empty") {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                                        Text("暂无已发布成绩", fontSize = 14.sp, color = palette.textMuted)
                                    }
                                }
                            } else {
                                displayedGroups.forEach { group ->
                                    item(key = "hdr_${group.semesterId}") {
                                        SemesterSectionHeader(group)
                                    }
                                    if (useTwoColumns) {
                                        val pairs = group.lessons.chunked(2)
                                        items(pairs.size, key = { idx -> "row_${group.semesterId}_$idx" }) { idx ->
                                            val rowItems = pairs[idx]
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                rowItems.forEach { item ->
                                                    val cardKey = "${group.semesterId}_${item.lessonId}"
                                                    CourseGradeCard(
                                                        item = item,
                                                        expandable = item.subGrades.isNotEmpty(),
                                                        expanded = expandedKey == cardKey,
                                                        onToggle = { expandedKey = if (expandedKey == cardKey) "" else cardKey },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                if (rowItems.size == 1) {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    } else {
                                        items(
                                            count = group.lessons.size,
                                            key = { idx -> "${group.semesterId}_${group.lessons[idx].lessonId}_$idx" },
                                        ) { idx ->
                                            val item = group.lessons[idx]
                                            val cardKey = "${group.semesterId}_${item.lessonId}"
                                            CourseGradeCard(
                                                item = item,
                                                expandable = item.subGrades.isNotEmpty(),
                                                expanded = expandedKey == cardKey,
                                                onToggle = { expandedKey = if (expandedKey == cardKey) "" else cardKey },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                            item(key = "bottom_spacer") { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SemesterFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalAppPalette.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) palette.accent else palette.bgSurface,
        border = BorderStroke(0.6.dp, if (selected) palette.accent else palette.borderSubtle),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) Color.White else palette.textSecondary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SemesterSectionHeader(group: SemesterGradeGroup) {
    val palette = LocalAppPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            group.semesterLabel,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            "绩点 ${group.semesterGp} · ${group.semesterCredits} 学分",
            fontSize = 11.sp,
            color = palette.textMuted,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CourseGradeCard(
    item: CourseGradeItem,
    expandable: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    Surface(
        onClick = onToggle,
        enabled = expandable,
        shape = RoundedCornerShape(12.dp),
        color = palette.bgSurface,
        border = BorderStroke(0.6.dp, palette.borderSubtle),
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        item.courseName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "学分 ${item.courseCredit}  ·  绩点 ${item.courseGp}" +
                            if (item.subGrades.isNotEmpty()) "  ·  点击看分项" else "",
                        fontSize = 11.sp,
                        color = palette.textMuted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (item.passed) palette.passBg else palette.dangerSoft,
                ) {
                    Text(
                        item.scoreText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (item.passed) palette.passText else palette.danger,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            AnimatedVisibility(visible = expanded && item.subGrades.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item.subGrades.forEach { sub ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.bgElevated,
                        ) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                Text("${sub.type}: ", fontSize = 11.sp, color = palette.textMuted)
                                Text(
                                    sub.scoreText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (sub.passed) palette.textPrimary else palette.danger,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
