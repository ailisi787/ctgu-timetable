package cn.ctgu.timetable

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.ctgu.timetable.school.BuildingOccupancyDay
import cn.ctgu.timetable.school.CampusItem
import cn.ctgu.timetable.school.ClassroomOccupancy
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class SlotFilterOption(
    val id: String,
    val label: String,
    val unitIndices: List<Int>,
)

private val SlotFilters = listOf(
    SlotFilterOption("ALL", "全部教室", emptyList()),
    SlotFilterOption("U12", "1-2节空闲", listOf(0, 1)),
    SlotFilterOption("U34", "3-4节空闲", listOf(2, 3)),
    SlotFilterOption("U56", "5-6节空闲", listOf(4, 5)),
    SlotFilterOption("U78", "7-8节空闲", listOf(6, 7)),
    SlotFilterOption("U910", "9-10节空闲", listOf(8, 9)),
)

/**
 * 空教室：先按校区选楼栋（和学校教务的「空闲教室」一致），
 * 点进某栋楼后再看 1—12 节的空闲/占用。
 */
@Composable
internal fun FreeRoomsTab(
    campuses: List<CampusItem>,
    selectedCampusId: String,
    selectedBuildingId: String,
    selectedDate: LocalDate,
    occupancy: BuildingOccupancyDay?,
    loading: Boolean,
    error: String?,
    onSelectCampus: (String) -> Unit,
    onSelectBuilding: (String) -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    var slotFilterId by remember { mutableStateOf("ALL") }
    var roomSearch by remember { mutableStateOf("") }

    val today = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")) }
    val campus = remember(campuses, selectedCampusId) {
        campuses.firstOrNull { it.id == selectedCampusId } ?: campuses.firstOrNull()
    }
    val buildings = campus?.buildings.orEmpty()
    val selectedBuilding = remember(buildings, selectedBuildingId) {
        buildings.firstOrNull { it.id == selectedBuildingId }
    }
    val viewingRooms = selectedBuilding != null

    val filteredRooms = remember(occupancy, slotFilterId, roomSearch) {
        val rooms = occupancy?.rooms ?: return@remember emptyList()
        val option = SlotFilters.firstOrNull { it.id == slotFilterId } ?: SlotFilters.first()
        val keyword = roomSearch.trim().lowercase()
        rooms.filter { room ->
            val nameOk = keyword.isEmpty() || room.roomName.lowercase().contains(keyword)
            val slotOk = option.unitIndices.all { idx -> idx >= room.occupyUnits.size || !room.occupyUnits[idx] }
            nameOk && slotOk
        }
    }

    val dateLabel = when (selectedDate) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        today.plusDays(2) -> "后天"
        else -> "${selectedDate.format(DateTimeFormatter.ofPattern("M.d"))} 周${"一二三四五六日"[selectedDate.dayOfWeek.value - 1]}"
    }

    Column(modifier.fillMaxSize().background(palette.bgPage)) {
        // 标题
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.bgSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("空教室查询", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Text(
                    if (viewingRooms) "绿格为空闲自习 · 蓝格为已占用（第 1—12 节）" else "选择校区与教学楼，查看当天 1—12 节的空闲教室",
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Surface(
                onClick = { if (!loading) onRefresh() },
                shape = RoundedCornerShape(9.dp),
                color = palette.accentSoft,
            ) {
                Text(
                    if (loading) "查询中…" else "刷新",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accent,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

        // 日期与校区
        Box(
            modifier = Modifier.fillMaxWidth().background(palette.bgSurface),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = { onSelectDate(selectedDate.minusDays(1)) },
                        shape = RoundedCornerShape(8.dp),
                        color = palette.bgElevated,
                    ) {
                        Text(
                            "‹ 前一天",
                            fontSize = 12.sp,
                            color = palette.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    Text(
                        "$selectedDate ($dateLabel)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectDate(today) }
                            .padding(vertical = 4.dp),
                    )
                    Surface(
                        onClick = { onSelectDate(selectedDate.plusDays(1)) },
                        shape = RoundedCornerShape(8.dp),
                        color = palette.bgElevated,
                    ) {
                        Text(
                            "后一天 ›",
                            fontSize = 12.sp,
                            color = palette.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                if (campuses.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        campuses.forEach { item ->
                            val selected = item.id == (campus?.id ?: "")
                            Surface(
                                onClick = { onSelectCampus(item.id) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) palette.accent else palette.bgElevated,
                            ) {
                                Text(
                                    item.name,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) Color.White else palette.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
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

        when {
            loading && campuses.isEmpty() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(34.dp), color = palette.accent, strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("正在查询空闲教室…", fontSize = 13.sp, color = palette.textSecondary)
                    }
                }
            }
            campuses.isEmpty() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("尚未加载教学楼列表", fontSize = 15.sp, color = palette.textPrimary)
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        ) {
                            Text("加载校区与空教室", color = Color.White)
                        }
                    }
                }
            }
            !viewingRooms -> {
                BuildingGrid(
                    buildings = buildings,
                    campusName = campus?.name.orEmpty(),
                    multCampus = campus?.id.isNullOrEmpty(),
                    onSelectBuilding = onSelectBuilding,
                    modifier = Modifier.weight(1f),
                )
            }
            else -> {
                // 楼栋内的教室占用
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.bgSurface)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { onSelectBuilding("") },
                        shape = RoundedCornerShape(8.dp),
                        color = palette.accentSoft,
                    ) {
                        Text(
                            "‹ 返回楼栋",
                            fontSize = 12.sp,
                            color = palette.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    Text(
                        selectedBuilding?.name.orEmpty(),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(start = 10.dp).weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!campus?.name.isNullOrBlank() && campus?.id?.isNotEmpty() == true) {
                        Text(campus.name, fontSize = 11.sp, color = palette.textMuted)
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                Column(Modifier.fillMaxWidth().background(palette.bgSurface).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SlotFilters.forEach { opt ->
                            val selected = slotFilterId == opt.id
                            Surface(
                                onClick = { slotFilterId = opt.id },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) (if (palette.isDark) Color(0xFF059669) else Color(0xFF10B981)) else palette.bgElevated,
                            ) {
                                Text(
                                    opt.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) Color.White else palette.textSecondary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = roomSearch,
                        onValueChange = { roomSearch = it },
                        placeholder = { Text("筛选教室号（例如 204、B301）", fontSize = 13.sp, color = palette.textMuted) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                if (filteredRooms.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("当前筛选条件下没有符合的教室", fontSize = 14.sp, color = palette.textMuted)
                            Spacer(Modifier.height(6.dp))
                            Text("可尝试切换节次条件或清空搜索词", fontSize = 12.sp, color = palette.textMuted)
                        }
                    }
                } else {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val useTwoColumns = maxWidth >= 720.dp
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            LazyColumn(
                                modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                item(key = "count") {
                                    Text("共匹配 ${filteredRooms.size} 间教室", fontSize = 12.sp, color = palette.textMuted)
                                }
                                if (useTwoColumns) {
                                    val pairs = filteredRooms.chunked(2)
                                    items(pairs.size, key = { idx -> "pair_$idx" }) { idx ->
                                        val pair = pairs[idx]
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            pair.forEach { room ->
                                                RoomOccupancyCard(room, occupancy?.maxUnit ?: 12, Modifier.weight(1f))
                                            }
                                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                } else {
                                    items(filteredRooms.size, key = { idx -> "${filteredRooms[idx].buildingName}_${filteredRooms[idx].roomName}_$idx" }) { idx ->
                                        RoomOccupancyCard(filteredRooms[idx], occupancy?.maxUnit ?: 12, Modifier.fillMaxWidth())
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
}

@Composable
private fun BuildingGrid(
    buildings: List<cn.ctgu.timetable.school.BuildingItem>,
    campusName: String,
    multCampus: Boolean,
    onSelectBuilding: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    if (buildings.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("这个校区暂无教学楼数据", fontSize = 14.sp, color = palette.textMuted)
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 900.dp) 4 else if (maxWidth >= 600.dp) 3 else 2
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }, key = "hint") {
                    Text(
                        "共 ${buildings.size} 栋教学楼 · 点击查看教室占用",
                        fontSize = 12.sp,
                        color = palette.textMuted,
                    )
                }
                items(buildings, key = { it.id }) { building ->
                    Surface(
                        onClick = { onSelectBuilding(building.id) },
                        shape = RoundedCornerShape(14.dp),
                        color = palette.bgSurface,
                        border = BorderStroke(0.6.dp, palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_building),
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(34.dp),
                            )
                            Text(
                                building.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                (if (multCampus) building.campusName else campusName).ifBlank { "点击查看教室" },
                                fontSize = 11.sp,
                                color = palette.textMuted,
                            )
                        }
                    }
                }
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }, key = "bottom") {
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun RoomOccupancyCard(room: ClassroomOccupancy, maxUnit: Int, modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    val unitLimit = maxOf(room.occupyUnits.size, maxUnit.coerceIn(1, 14)).coerceAtMost(14)
    val units = List(unitLimit) { idx -> if (idx < room.occupyUnits.size) room.occupyUnits[idx] else false }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.bgSurface,
        border = BorderStroke(0.6.dp, palette.borderSubtle),
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    room.roomName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val meta = buildString {
                    if (room.roomType.isNotBlank()) append("${room.roomType} · ")
                    append("容量 ${room.roomCapacity.ifBlank { "-" }}")
                }
                Text(meta, fontSize = 11.sp, color = palette.textMuted)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                units.forEachIndexed { idx, occupied ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(24.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (occupied) palette.occupiedBg else palette.freeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${idx + 1}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (occupied) palette.occupiedText else palette.freeText,
                        )
                    }
                }
            }
        }
    }
}
