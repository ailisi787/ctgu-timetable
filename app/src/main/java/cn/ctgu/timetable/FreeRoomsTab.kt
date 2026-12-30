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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.ctgu.timetable.school.BuildingOccupancyDay
import cn.ctgu.timetable.school.CampusItem
import cn.ctgu.timetable.school.ClassroomOccupancy
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 空教室：校区 → 教学楼 → 教室占用表。
 * 表格按学校的「教室占用报表」组织：上午 4 节 / 下午 4 节 / 晚上 4 节。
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
    onRelogin: (() -> Unit)? = null,
    bottomBarPadding: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val today = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")) }
    val campus = remember(campuses, selectedCampusId) {
        campuses.firstOrNull { it.id == selectedCampusId } ?: campuses.firstOrNull()
    }
    val buildings = campus?.buildings.orEmpty()
    val selectedBuilding = remember(buildings, selectedBuildingId) {
        buildings.firstOrNull { it.id == selectedBuildingId }
    }
    val viewingRooms = selectedBuilding != null
    val rooms = occupancy?.rooms.orEmpty()

    val dateLabel = when (selectedDate) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        today.plusDays(2) -> "后天"
        else -> "${selectedDate.format(DateTimeFormatter.ofPattern("M.d"))} 周${"一二三四五六日"[selectedDate.dayOfWeek.value - 1]}"
    }

    Column(modifier.fillMaxSize()) {
        // 标题
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                EditorialEyebrow("FREE ROOMS · 教室占用")
                EditorialTitle("空教室")
                Text(
                    if (viewingRooms) "橙格为已占用 · 灰格为空闲" else "选择校区与教学楼，查看当天教室占用",
                    fontSize = 12.sp,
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
                    if (loading) "查询中…" else "刷新",
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

        // 日期
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "‹",
                fontSize = 20.sp,
                color = palette.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onSelectDate(selectedDate.minusDays(1)) }
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            )
            Text(
                "$selectedDate  $dateLabel",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onSelectDate(today) }
                    .padding(vertical = 4.dp),
            )
            Text(
                "›",
                fontSize = 20.sp,
                color = palette.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onSelectDate(selectedDate.plusDays(1)) }
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            )
        }

        // 校区
        if (campuses.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                campuses.forEach { item ->
                    val selected = item.id == (campus?.id ?: "")
                    Surface(
                        onClick = { onSelectCampus(item.id) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) palette.textPrimary else Color.Transparent,
                        border = if (selected) null else BorderStroke(0.8.dp, palette.borderSubtle),
                    ) {
                        Text(
                            item.name,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) palette.bgPage else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (!error.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
            loading && campuses.isEmpty() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent, strokeWidth = 2.5.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("正在查询教室占用…", fontSize = 13.sp, color = palette.textSecondary)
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
                            colors = ButtonDefaults.buttonColors(containerColor = palette.textPrimary),
                        ) {
                            Text("加载空教室", color = palette.bgPage)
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
                    bottomBarPadding = bottomBarPadding,
                    modifier = Modifier.weight(1f),
                )
            }
            else -> {
                // 楼栋标题
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "‹ 楼栋",
                        fontSize = 13.sp,
                        color = palette.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onSelectBuilding("") }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        selectedBuilding?.name.orEmpty(),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(start = 8.dp).weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("${rooms.size} 间", fontSize = 11.sp, color = palette.textMuted)
                }

                // 表头
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(30.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("教室", fontSize = 11.sp, color = palette.textMuted, modifier = Modifier.width(112.dp))
                    Text("上午", fontSize = 11.sp, color = palette.textMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    // 与 RoomRow 的 GroupDivider（7dp 两侧 padding + 0.6dp 竖线 = 14.6dp）同宽，保证表头与格子对齐
                    Spacer(Modifier.width(14.6.dp))
                    Text("下午", fontSize = 11.sp, color = palette.textMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(14.6.dp))
                    Text("晚上", fontSize = 11.sp, color = palette.textMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                }
                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                if (loading && rooms.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent, strokeWidth = 2.5.dp)
                            Spacer(Modifier.height(10.dp))
                            Text("正在查询教室占用…", fontSize = 13.sp, color = palette.textSecondary)
                        }
                    }
                } else if (rooms.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("当天没有教室占用数据", fontSize = 13.sp, color = palette.textMuted)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomBarPadding),
                    ) {
                        items(rooms.size, key = { idx -> "${rooms[idx].roomName}_$idx" }) { idx ->
                            RoomRow(rooms[idx])
                            HorizontalDivider(thickness = 0.5.dp, color = palette.gridLine)
                        }
                        item(key = "legend") {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LegendDot(palette.occupiedBg, "已占用")
                                LegendDot(palette.freeBg, "空闲")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomRow(room: ClassroomOccupancy) {
    val palette = LocalAppPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            room.roomName,
            fontSize = 12.sp,
            color = palette.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(112.dp).padding(end = 6.dp),
        )
        SlotGroup(room, 0)
        GroupDivider()
        SlotGroup(room, 4)
        GroupDivider()
        SlotGroup(room, 8)
    }
}

@Composable
private fun GroupDivider() {
    val palette = LocalAppPalette.current
    Box(
        Modifier
            .padding(horizontal = 7.dp)
            .width(0.6.dp)
            .height(14.dp)
            .background(palette.borderSubtle),
    )
}

@Composable
private fun RowScope.SlotGroup(room: ClassroomOccupancy, start: Int) {
    val palette = LocalAppPalette.current
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in start until start + 4) {
            val occupied = i < room.occupyUnits.size && room.occupyUnits[i]
            Box(
                Modifier
                    .weight(1f)
                    .height(16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (occupied) palette.occupiedBg else palette.freeBg),
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val palette = LocalAppPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, fontSize = 11.sp, color = palette.textMuted, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun BuildingGrid(
    buildings: List<cn.ctgu.timetable.school.BuildingItem>,
    campusName: String,
    multCampus: Boolean,
    onSelectBuilding: (String) -> Unit,
    bottomBarPadding: Dp = 16.dp,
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
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = bottomBarPadding),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "hint") {
                    Text(
                        "共 ${buildings.size} 栋教学楼",
                        fontSize = 11.sp,
                        color = palette.textMuted,
                    )
                }
                items(buildings, key = { it.id }) { building ->
                    Surface(
                        onClick = { onSelectBuilding(building.id) },
                        shape = RoundedCornerShape(10.dp),
                        color = palette.bgSurface,
                        border = BorderStroke(0.8.dp, palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_building),
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                building.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                (if (multCampus) building.campusName else campusName).ifBlank { " " },
                                fontSize = 11.sp,
                                color = palette.textMuted,
                            )
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "bottom") {
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
