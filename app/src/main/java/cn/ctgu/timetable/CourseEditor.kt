package cn.ctgu.timetable

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.ctgu.timetable.school.*
import java.time.DayOfWeek
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseEditor(semester: Semester, original: SchoolCourse?, busy: Boolean,
    initial: SchoolCourse? = null,
    onDismiss: () -> Unit,
    onSave: (List<SchoolCourse>, Boolean, (String?) -> Unit) -> Unit) {
    val palette = LocalAppPalette.current
    val initialSlot = remember(original, initial) {
        when {
            original != null -> ScheduleSlot(
                semester.weekAt(original.date)?.let(::setOf) ?: emptySet(),
                original.date.dayOfWeek, original.start, original.end,
                original.rooms.joinToString("、"))
            initial != null -> ScheduleSlot(
                semester.weekAt(initial.date)?.let(::setOf) ?: emptySet(),
                initial.date.dayOfWeek, initial.start, initial.end, "")
            else -> ScheduleSlot(emptySet(), DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(10, 0), "")
        }
    }
    var name by remember { mutableStateOf(original?.name ?: "") }
    var teacher by remember { mutableStateOf(original?.teachers?.joinToString("、") ?: "") }
    var notes by remember { mutableStateOf(original?.notes ?: "") }
    var slots by remember { mutableStateOf(listOf(initialSlot)) }
    var remind by remember { mutableStateOf(original?.remind ?: false) }
    var remindMinutes by remember { mutableStateOf(original?.remindMinutes ?: 15) }
    var weekPicker by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    var timePicker by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        remind = granted
        if (!granted) {
            error = "未授予通知权限，无法开启课前提醒。可在系统设置中开启通知权限。"
        }
    }
    fun setRemind(on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            remind = on
        }
    }
    val dirty = name != (original?.name ?: "") || teacher != (original?.teachers?.joinToString("、") ?: "") ||
        notes != (original?.notes ?: "") || remind != (original?.remind ?: false) ||
        remindMinutes != (original?.remindMinutes ?: 15) || slots != listOf(initialSlot)
    val close = { if (!busy) { if (dirty) discard = true else onDismiss() } }
    fun submit(delete: Boolean = false) {
        error = null
        try {
            val expanded = if (delete) emptyList() else ManualSchedule.expand(
                semester, name, teacher, notes, slots, remind, remindMinutes)
            val courses = if (original != null && expanded.isNotEmpty()) listOf(expanded.single().copy(
                lessonId = original.lessonId, localId = original.localId, manual = original.manual,
                teachers = if (teacher == original.teachers.joinToString("、")) original.teachers else expanded.single().teachers,
                rooms = if (slots.single().location == original.rooms.joinToString("、")) original.rooms else expanded.single().rooms,
                remind = remind, remindMinutes = remindMinutes)) else expanded
            onSave(courses, delete) { failure -> if (failure == null) onDismiss() else error = failure }
        } catch (e: SchoolFailure) { error = e.message }
    }

    val summary = remember(slots) {
        slots.firstOrNull()?.let { slot ->
            buildString {
                append("周").append("一二三四五六日"[slot.day.value - 1])
                append("  ").append(slot.start).append("—").append(slot.end)
                if (slots.size > 1) {
                    append("  ·  共 ").append(slots.size).append(" 组安排")
                } else if (slot.weeks.isNotEmpty()) {
                    append("  ·  第 ").append(slot.weeks.sorted().joinToString("、")).append(" 周")
                } else {
                    append("  ·  还没选周次")
                }
            }
        }.orEmpty()
    }

    Box(Modifier.fillMaxSize()) {
        BackHandler { close() }
        Surface(Modifier.fillMaxSize(), color = palette.bgPage) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                // 顶栏
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = close, enabled = !busy) {
                        Text("返回", color = palette.textSecondary, fontSize = 14.sp)
                    }
                    Text(
                        if (original == null) "新建安排" else "编辑安排",
                        Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        color = palette.textPrimary,
                    )
                    TextButton(onClick = { submit() }, enabled = !busy) {
                        Text(if (busy) "保存中" else "保存", color = palette.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 位置摘要：让用户清楚这个安排落在哪一天、哪一节
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.bgSurface,
                        border = BorderStroke(0.8.dp, palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (original == null) "新的安排" else "正在编辑",
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 18.sp,
                                color = palette.textPrimary,
                            )
                            Text(
                                summary.ifBlank { "选择时间后自动生成" },
                                fontSize = 13.sp,
                                color = palette.accent,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "在课表空白处点一下也能直接新建；保存后显示在课表里。",
                                fontSize = 11.5.sp,
                                color = palette.textMuted,
                            )
                        }
                    }

                    SectionLabel("事件", palette)
                    OutlinedTextField(
                        name, { name = it }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("名称（课程或事件）") }, singleLine = true,
                    )
                    OutlinedTextField(
                        notes, { notes = it }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("备注（选填）") }, minLines = 2, maxLines = 4,
                    )

                    SectionLabel("时间与地点", palette)
                    slots.forEachIndexed { index, slot ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.bgSurface,
                            border = BorderStroke(0.8.dp, palette.borderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "安排 ${index + 1}",
                                        Modifier.weight(1f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textSecondary,
                                    )
                                    if (original == null && slots.size > 1) {
                                        TextButton(
                                            onClick = { slots = slots.filterIndexed { i, _ -> i != index } },
                                            enabled = !busy,
                                        ) { Text("移除", color = palette.textMuted, fontSize = 12.sp) }
                                    }
                                }
                                OutlinedButton(
                                    onClick = { weekPicker = index }, enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        if (slot.weeks.isEmpty()) "选择周次"
                                        else "第 ${slot.weeks.sorted().joinToString("、")} 周",
                                        fontSize = 13.sp,
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    DayOfWeek.entries.forEach { day ->
                                        val selected = slot.day == day
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (selected) palette.accent else palette.bgElevated,
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    slots = slots.toMutableList()
                                                        .also { it[index] = slot.copy(day = day) }
                                                },
                                                enabled = !busy,
                                                contentPadding = PaddingValues(0.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    "一二三四五六日"[day.value - 1].toString(),
                                                    fontSize = 13.sp,
                                                    color = if (selected) androidx.compose.ui.graphics.Color.White
                                                    else palette.textSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    slot.location, { value ->
                                        slots = slots.toMutableList().also { it[index] = slot.copy(location = value) }
                                    },
                                    Modifier.fillMaxWidth(), enabled = !busy,
                                    label = { Text("地点（选填）") }, singleLine = true,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(true, false).forEach { start ->
                                        val time = if (start) slot.start else slot.end
                                        OutlinedButton(
                                            onClick = { timePicker = index to start }, enabled = !busy,
                                            modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp),
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text("${if (start) "开始" else "结束"} $time", fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (original == null) {
                        OutlinedButton(
                            onClick = { slots = slots + slots.last().copy(weeks = emptySet(), location = "") },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("＋ 再加一组时间", fontSize = 13.sp) }
                    }

                    SectionLabel("更多", palette)
                    OutlinedTextField(
                        teacher, { teacher = it }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("教师（选填）") }, singleLine = true,
                    )
                    // 课前提醒只对「自己添加的安排」生效（学校课程的本地修改不会触发提醒，
                    // 见 CourseReminders 的 manual 过滤）；编辑学校课程时不再展示一个开了也没用的开关。
                    if (original == null || original.manual) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.bgSurface,
                            border = BorderStroke(0.8.dp, palette.borderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = !busy) { setRemind(!remind) },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            "课前提醒",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.textPrimary,
                                        )
                                        Text(
                                            if (remind) "开始前 $remindMinutes 分钟发一条本地通知"
                                            else "点这里打开课前提醒",
                                            fontSize = 11.5.sp,
                                            color = if (remind) palette.accent else palette.textMuted,
                                        )
                                    }
                                    Switch(
                                        checked = remind,
                                        enabled = !busy,
                                        onCheckedChange = { setRemind(it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = palette.accent,
                                            checkedBorderColor = palette.accent,
                                            uncheckedThumbColor = palette.textMuted,
                                            uncheckedTrackColor = palette.bgElevated,
                                            uncheckedBorderColor = palette.textMuted.copy(alpha = 0.55f),
                                        ),
                                    )
                                }
                                if (remind) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(5, 10, 15, 30, 60).forEach { minutes ->
                                            val selected = remindMinutes == minutes
                                            Surface(
                                                shape = RoundedCornerShape(9.dp),
                                                color = if (selected) palette.accent else palette.bgElevated,
                                                border = if (selected) null else BorderStroke(0.7.dp, palette.borderSubtle),
                                                modifier = Modifier.weight(1f).clickable(enabled = !busy) {
                                                    remindMinutes = minutes
                                                },
                                            ) {
                                                Text(
                                                    "$minutes 分钟",
                                                    Modifier.padding(vertical = 7.dp),
                                                    textAlign = TextAlign.Center,
                                                    fontSize = 11.sp,
                                                    color = if (selected) Color.White else palette.textSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (original != null) {
                        OutlinedButton(
                            onClick = { confirmation = "delete" },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.8.dp, palette.danger.copy(alpha = 0.5f)),
                        ) {
                            Text("删除这次安排", color = palette.danger, fontSize = 14.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }

        timePicker?.let { (index, start) ->
            val time = if (start) slots[index].start else slots[index].end
            val picker = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute, is24Hour = true)
            AlertDialog(onDismissRequest = { timePicker = null }, containerColor = palette.bgSurface,
                title = { Text(if (start) "开始时间" else "结束时间") }, text = { TimeInput(picker) },
                confirmButton = { FilledTonalButton(onClick = {
                    val value = LocalTime.of(picker.hour, picker.minute)
                    slots = slots.toMutableList().also { it[index] = if (start) it[index].copy(start = value) else it[index].copy(end = value) }
                    timePicker = null
                }) { Text("确认") } }, dismissButton = { FilledTonalButton(onClick = { timePicker = null }) { Text("取消") } })
        }
        weekPicker?.let { index ->
            var selected by remember(index) { mutableStateOf(slots[index].weeks) }
            AlertDialog(onDismissRequest = { weekPicker = null }, title = { Text(if (original == null) "选择上课周次" else "选择周次") }, text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    (1..semester.weekCount).chunked(4).forEach { weeks ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { weeks.forEach { week ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                WeekNumberButton(week, week in selected) {
                                    selected = if (original != null) setOf(week) else if (week in selected) selected - week else selected + week
                                }
                            }
                        }; repeat(4 - weeks.size) { Spacer(Modifier.weight(1f)) } }
                    }
                }
            }, confirmButton = { FilledTonalButton(onClick = { slots = slots.toMutableList().also { it[index] = it[index].copy(weeks = selected) }; weekPicker = null }, enabled = selected.isNotEmpty()) { Text("确认") } },
                dismissButton = { FilledTonalButton(onClick = { weekPicker = null }) { Text("取消") } })
        }
        confirmation?.let {
            AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("删除这次安排？") },
                text = { Text("仅从本机课表里删除这次安排，不会改动学校课表。") },
                confirmButton = { FilledTonalButton(onClick = { confirmation = null; submit(delete = true) }) { Text("确认删除") } },
                dismissButton = { FilledTonalButton(onClick = { confirmation = null }) { Text("取消") } })
        }
        if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("放弃未保存的修改？") },
            confirmButton = { FilledTonalButton(onClick = onDismiss) { Text("放弃") } }, dismissButton = { FilledTonalButton(onClick = { discard = false }) { Text("继续编辑") } })
        error?.let { reason -> AlertDialog(onDismissRequest = { error = null },
            containerColor = palette.bgSurface,
            title = { Text("暂时无法保存") }, text = { Text(reason) },
            confirmButton = { FilledTonalButton(onClick = { error = null }) { Text("确认") } }) }
    }
}

@Composable
private fun SectionLabel(text: String, palette: AppPalette) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            letterSpacing = 1.2.sp,
            fontWeight = FontWeight.Medium,
            color = palette.textMuted,
        )
        HorizontalDivider(
            Modifier.padding(top = 5.dp),
            thickness = 0.5.dp,
            color = palette.borderSubtle,
        )
    }
}
