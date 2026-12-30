package cn.ctgu.timetable

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import cn.ctgu.timetable.school.CTGU_COOKIE_URL
import cn.ctgu.timetable.school.CTGU_LOGIN_URL
import cn.ctgu.timetable.school.CTGU_WARMUP_URL
import cn.ctgu.timetable.school.SessionKeepAlive
import cn.ctgu.timetable.school.SilentRenewal
import cn.ctgu.timetable.school.isAllowedHost
import cn.ctgu.timetable.school.isAutoFillPage
import cn.ctgu.timetable.school.CtguProtocol
import cn.ctgu.timetable.liquid.GlassButtonMaterial
import cn.ctgu.timetable.liquid.GlassDialogSurface
import cn.ctgu.timetable.liquid.GlassPillButton
import cn.ctgu.timetable.liquid.LiquidBottomTab
import cn.ctgu.timetable.liquid.LiquidBottomTabs
import cn.ctgu.timetable.liquid.editorialGlassAura
import cn.ctgu.timetable.liquid.liquidGlassCard
import cn.ctgu.timetable.liquid.liquidGlassToolbar
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import cn.ctgu.timetable.school.SchoolCourse
import cn.ctgu.timetable.school.SchoolViewModel
import cn.ctgu.timetable.school.WeekPreview
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private enum class AppTab(val label: String, val icon: ImageVector) {
    TIMETABLE("课表", AppIcons.CalendarMonth),
    GRADES("成绩", AppIcons.School),
    FREE_ROOMS("空教室", AppIcons.MeetingRoom),
    EXAMS("考试", AppIcons.EventNote),
    HOMEWORK("作业", AppIcons.Assignment),
}

private val MIN_COMFORT_GRID_HEIGHT = 500.dp
private val SCROLL_COMFORT_GRID_HEIGHT = 540.dp
private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private val SHORT_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M.d")
private val BACKUP_FILE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
private val BACKUP_DISPLAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val HOUR_LABELS: List<String> = (0 until 15).map { "%02d:00".format(it + 8) }
private val SECTION_TOP_FRACS: FloatArray = FloatArray(CtguProtocol.PERIOD_COUNT) { idx ->
    timelineFraction(CtguProtocol.periodStart(idx + 1).toSecondOfDay() / 60 - 480)
}
private val SECTION_BOTTOM_FRACS: FloatArray = FloatArray(CtguProtocol.PERIOD_COUNT) { idx ->
    timelineFraction(CtguProtocol.periodEnd(idx + 1).toSecondOfDay() / 60 - 480)
}
private val HOUR_FRACS: FloatArray = FloatArray(15) { hour ->
    timelineFraction(hour * 60)
}

@Composable
fun TimetableHome(model: SchoolViewModel) {
    var standaloneHomework by rememberSaveable { mutableStateOf(false) }
    var offlineViewing by rememberSaveable { mutableStateOf(false) }
    if (standaloneHomework) {
        TimetableTheme("system") {
            androidx.compose.material3.Surface(
                Modifier.fillMaxSize(),
                color = LocalAppPalette.current.bgPage,
            ) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.TextButton(onClick = { standaloneHomework = false }) {
                            Text("返回登录")
                        }
                        Text("雨课堂作业", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    HomeworkTab(modifier = Modifier.weight(1f))
                }
            }
        }
        return
    }
    val prefs = LocalContext.current.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var mode by rememberSaveable { mutableStateOf(prefs.getString("mode", "system") ?: "system") }
    val state = model.state
    LaunchedEffect(state.signedIn, state.stored != null) {
        if (state.signedIn || state.stored == null) offlineViewing = false
    }
    val updateController = rememberAppUpdateController()
    TimetableTheme(mode) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                if (!state.initialized) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else AnimatedContent(
                    targetState = state.signedIn || (offlineViewing && state.stored != null),
                    transitionSpec = {
                        val direction = if (targetState) AnimatedContentTransitionScope.SlideDirection.Left else AnimatedContentTransitionScope.SlideDirection.Right
                        slideIntoContainer(direction, tween(300)) togetherWith slideOutOfContainer(direction, tween(300))
                    },
                    label = "accountNavigation",
                ) { showingWorkspace ->
                    if (showingWorkspace) SignedInWorkspace(
                        model = model,
                        mode = mode,
                        updateController = updateController,
                        offlineMode = !state.signedIn,
                        onExitOffline = { offlineViewing = false },
                    ) { value ->
                        mode = value
                        prefs.edit().putString("mode", value).apply()
                    } else LoginPage(
                        model = model,
                        updateController = updateController,
                        onOpenHomework = { standaloneHomework = true },
                        onOpenOffline = if (state.stored != null) { { offlineViewing = true } } else null,
                    )
                }
                AppUpdateOverlays(updateController)
                if (state.signedIn) {
                    // 单实例隐藏预热 WebView：随 generation 变化直接复用并加载目标 URL，
                    // 不再销毁重建 Chromium 内核而打断正在进行的 CAS 回跳。
                    SessionWarmer(
                        url = state.warmupUrl ?: CTGU_WARMUP_URL,
                        generation = state.warmupTick,
                        autoLogin = state.autoLogin,
                        onAutoFill = { cb -> model.autoFillLogin(silent = true, onScript = cb) },
                        onPageStarted = model::onWarmupPageStarted,
                        onPageFinished = model::onWarmupPageFinished,
                        onPageFailed = model::onWarmupPageFailed,
                    )
                    AnimatedVisibility(
                        visible = state.openRefreshLogin,
                        enter = slideInHorizontally { it },
                        exit = slideOutHorizontally { it },
                    ) {
                        WebLoginScreen(
                            model = model,
                            onBack = model::dismissRefreshLogin,
                            title = "更新教务登录",
                            subtitle = "本地课表与已加载页面已保留，登录后将自动继续操作",
                            submitLabel = "我已完成登录，继续加载",
                            busyLabel = "正在更新登录…",
                            onCompleteCookie = model::completeRefreshLogin,
                            // 提交后由 completeRefreshLogin 自己收起面板；不能走 dismissRefreshLogin，
                            // 它会清空待重试任务，导致登录完成后不再自动重试之前失败的操作。
                            onSubmitted = {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SignedInWorkspace(
    model: SchoolViewModel,
    mode: String,
    updateController: AppUpdateController,
    offlineMode: Boolean = false,
    onExitOffline: () -> Unit = {},
    changeMode: (String) -> Unit,
) {
    val palette = LocalAppPalette.current
    val context = LocalContext.current
    var activeTabName by rememberSaveable { mutableStateOf(AppTab.TIMETABLE.name) }
    val activeTab = remember(activeTabName) { AppTab.entries.firstOrNull { it.name == activeTabName } ?: AppTab.TIMETABLE }

    var settings by rememberSaveable { mutableStateOf(false) }
    var chooseWeek by remember { mutableStateOf(false) }
    var chooseSemester by remember { mutableStateOf(false) }
    var syncResult by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var editing by remember { mutableStateOf(false) }
    var editCourse by remember { mutableStateOf<SchoolCourse?>(null) }
    var initialCourse by remember { mutableStateOf<SchoolCourse?>(null) }
    var detail by remember { mutableStateOf<SchoolCourse?>(null) }
    var homeworkWebOpen by remember { mutableStateOf(false) }
    var adjustError by remember { mutableStateOf<String?>(null) }

    val state = model.state
    val semester = state.stored?.download?.semester
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(model::exportBackup)
    }
    val restoreBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::previewBackup)
    }
    val pager = rememberPagerState(
        initialPage = (state.preview?.week ?: 1) - 1,
        pageCount = { semester?.weekCount ?: 1 },
    )
    val scope = rememberCoroutineScope()

    // Lazy load campus tabs when selected
    LaunchedEffect(activeTab, state.signedIn) {
        if (!state.signedIn) return@LaunchedEffect
        when (activeTab) {
            AppTab.GRADES -> model.loadGrades(force = false)
            AppTab.FREE_ROOMS -> model.loadCampusAndRooms(force = false)
            AppTab.EXAMS -> model.loadExamTasks(force = false)
            AppTab.HOMEWORK -> Unit
            AppTab.TIMETABLE -> Unit
        }
    }

    LaunchedEffect(semester?.id) {
        if (semester != null) pager.scrollToPage(((state.preview?.week ?: 1) - 1).coerceIn(0, semester.weekCount - 1))
    }
    LaunchedEffect(pager, semester?.id) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { model.readWeek(it + 1) }
    }
    LaunchedEffect(state.syncNotice) {
        state.syncNotice?.let { (_, error) ->
            syncResult = (if (error == null) "同步成功" else "同步失败") to error
        }
    }
    LaunchedEffect(state.busy, state.signedIn, state.backupPreview, state.syncReview) {
        if (!state.busy && state.signedIn) model.checkAutomaticSync()
    }

    val goToWeek: (Int) -> Unit = { week ->
        scope.launch { pager.animateScrollToPage(week - 1, animationSpec = tween(380)) }
    }

    val openPortal: () -> Unit = {
        // 学校门户在 WebView 里点不动，直接用系统浏览器打开
        context.startActivity(
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(cn.ctgu.timetable.school.CTGU_PORTAL_URL))
        )
    }

    Box(Modifier.fillMaxSize()) {
        BackHandler(settings) { settings = false }
        BackHandler(!settings && !editing && activeTab != AppTab.TIMETABLE) {
            activeTabName = AppTab.TIMETABLE.name
        }
        BackHandler(offlineMode && !settings && !editing && activeTab == AppTab.TIMETABLE) {
            onExitOffline()
        }

        AnimatedContent(
            targetState = editing,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val direction = if (targetState) AnimatedContentTransitionScope.SlideDirection.Left else AnimatedContentTransitionScope.SlideDirection.Right
                slideIntoContainer(direction, tween(300)) togetherWith slideOutOfContainer(direction, tween(300))
            },
            label = "editorNavigation",
        ) { showingEditor ->
            if (showingEditor && semester != null) {
                CourseEditor(
                    semester = semester,
                    original = editCourse,
                    busy = state.busy,
                    initial = initialCourse,
                    onDismiss = { editing = false },
                    onSave = { courses, delete, done -> model.editCourses(semester, courses, editCourse, delete, done) },
                )
            } else {
                BoxWithConstraints(Modifier.fillMaxSize().background(palette.bgPage)) {
                    val isTabletLayout = maxWidth >= 600.dp
                    val tabBottomPadding = if (isTabletLayout) 16.dp else 96.dp

                    val mainContent: @Composable (Modifier) -> Unit = { contentModifier ->
                        AnimatedContent(
                            targetState = settings,
                            modifier = contentModifier,
                            transitionSpec = {
                                val direction = if (targetState) AnimatedContentTransitionScope.SlideDirection.Left else AnimatedContentTransitionScope.SlideDirection.Right
                                slideIntoContainer(direction, tween(300)) togetherWith slideOutOfContainer(direction, tween(300))
                            },
                            label = "settingsNavigation",
                        ) { showingSettings ->
                            if (showingSettings) {
                                SettingsPage(
                                    model = model,
                                    state = state,
                                    semesterLabel = semester?.label,
                                    mode = mode,
                                    updateController = updateController,
                                    onBack = { settings = false },
                                    onChooseSemester = { chooseSemester = true },
                                    onRecalibrate = { settings = false; model.recalibrateCurrentTerm() },
                                    onChangeMode = changeMode,
                                    onExportBackup = {
                                        exportBackup.launch("三大课表备份-${ZonedDateTime.now().format(BACKUP_FILE_FMT)}.json")
                                    },
                                    onRestoreBackup = {
                                        restoreBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                                    },
                                    onOpenPortal = openPortal,
                                    onLogin = if (offlineMode) onExitOffline else null,
                                    onLogout = { model.logout(); settings = false },
                                )
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    if (offlineMode) {
                                        Surface(
                                            color = palette.accentSoft,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    "离线浏览 · 仅显示本机保存的课表",
                                                    fontSize = 11.5.sp,
                                                    color = palette.textSecondary,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    "登录教务",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = palette.accent,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable { onExitOffline() }
                                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)
                                    } else if (state.signedIn && state.sessionNeedsRelogin) {
                                        Surface(
                                            color = palette.dangerSoft,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    "教务登录已过期，本地课表可继续浏览",
                                                    fontSize = 11.5.sp,
                                                    color = palette.danger,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    "更新登录",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = palette.accent,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable { model.relogin() }
                                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)
                                    }
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                    when (activeTab) {
                                        AppTab.TIMETABLE -> {
                                            TimetableTabContent(
                                                model = model,
                                                pager = pager,
                                                hasAvailableUpdate = updateController.availableUpdate != null,
                                                onChooseWeek = { chooseWeek = true },
                                                onGoToWeek = goToWeek,
                                                onSyncClick = { if (state.signedIn) model.readCurrent() else onExitOffline() },
                                                onAddCourse = { editCourse = null; initialCourse = null; editing = true },
                                                onOpenSettings = { settings = true },
                                                onAdjust = { course, date, start, end ->
                                                    val sem = state.stored?.download?.semester
                                                    if (sem != null && !state.busy && state.viewingCurrent) {
                                                        model.editCourses(
                                                            sem,
                                                            listOf(course.copy(date = date, start = start, end = end)),
                                                            course,
                                                            false,
                                                        ) { failure -> if (failure != null) adjustError = failure }
                                                    }
                                                },
                                                onAddAt = { date, start, end ->
                                                    if (!state.busy && state.viewingCurrent) {
                                                        initialCourse = SchoolCourse(
                                                            "", "", date, start, end, emptyList(), emptyList())
                                                        editCourse = null
                                                        editing = true
                                                    }
                                                },
                                                onCourseClick = { detail = it },
                                                onCourseLongClick = {
                                                    if (!state.busy && state.viewingCurrent) {
                                                        editCourse = it
                                                        editing = true
                                                    }
                                                },
                                                bottomBarPadding = if (isTabletLayout) 0.dp else 86.dp,
                                                modifier = Modifier.fillMaxSize().zIndex(2f),
                                            )
                                        }
                                        AppTab.GRADES -> {
                                            GradesTab(
                                                report = state.gradeReport,
                                                loading = state.gradesLoading,
                                                error = state.gradesError,
                                                onRefresh = { if (state.signedIn) model.loadGrades(force = true) else onExitOffline() },
                                                onRelogin = { if (state.signedIn) model.relogin() else onExitOffline() },
                                                bottomBarPadding = tabBottomPadding,
                                                modifier = Modifier.fillMaxSize().zIndex(2f),
                                            )
                                        }
                                        AppTab.FREE_ROOMS -> {
                                            FreeRoomsTab(
                                                campuses = state.campuses,
                                                selectedCampusId = state.selectedCampusId,
                                                selectedBuildingId = state.selectedBuildingId,
                                                selectedDate = state.freeRoomDate,
                                                occupancy = state.buildingOccupancy,
                                                loading = state.freeRoomsLoading,
                                                error = state.freeRoomsError,
                                                onSelectCampus = model::selectCampus,
                                                onSelectBuilding = model::selectBuilding,
                                                onSelectDate = model::selectFreeRoomDate,
                                                onRefresh = { if (state.signedIn) model.loadCampusAndRooms(force = true) else onExitOffline() },
                                                onRelogin = { if (state.signedIn) model.relogin() else onExitOffline() },
                                                bottomBarPadding = tabBottomPadding,
                                                modifier = Modifier.fillMaxSize().zIndex(2f),
                                            )
                                        }
                                        AppTab.EXAMS -> {
                                            ExamsTab(
                                                tasks = state.examTasks,
                                                loaded = state.examsLoaded,
                                                loading = state.examsLoading,
                                                error = state.examsError,
                                                semesterLabel = semester?.label.orEmpty(),
                                                onRefresh = { if (state.signedIn) model.loadExamTasks(force = true) else onExitOffline() },
                                                onRelogin = { if (state.signedIn) model.relogin() else onExitOffline() },
                                                bottomBarPadding = tabBottomPadding,
                                                modifier = Modifier.fillMaxSize().zIndex(2f),
                                            )
                                        }
                                        AppTab.HOMEWORK -> {
                                            HomeworkTab(
                                                bottomBarPadding = tabBottomPadding,
                                                onWebVisibleChanged = { homeworkWebOpen = it },
                                                modifier = Modifier.fillMaxSize().zIndex(2f),
                                            )
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }

                    if (isTabletLayout) {
                        // Tablet & Foldables Unfolded: Left NavigationRail + Main Content
                        Row(Modifier.fillMaxSize()) {
                            if (!settings) {
                                NavigationRail(
                                    containerColor = palette.bgSurface,
                                    modifier = Modifier.fillMaxHeight(),
                                    windowInsets = WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Start,
                                    ),
                                    header = {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White)
                                                    .border(0.6.dp, palette.borderSubtle, CircleShape)
                                                    .padding(3.dp),
                                            ) {
                                                Image(
                                                    painter = painterResource(R.drawable.ic_app_logo),
                                                    contentDescription = "三大课表",
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                "三大课表",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.textPrimary,
                                            )
                                        }
                                    },
                                ) {
                                    AppTab.entries.forEach { tab ->
                                        val selected = activeTab == tab
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { activeTabName = tab.name },
                                            icon = { Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(22.dp)) },
                                            label = { Text(tab.label, fontSize = 11.sp, maxLines = 1) },
                                            colors = NavigationRailItemDefaults.colors(
                                                selectedIconColor = palette.accent,
                                                selectedTextColor = palette.accent,
                                                indicatorColor = palette.accentSoft,
                                                unselectedIconColor = palette.textMuted,
                                                unselectedTextColor = palette.textMuted,
                                            ),
                                        )
                                    }
                                }
                                VerticalDivider(thickness = 0.6.dp, color = palette.borderSubtle)
                            }
                            mainContent(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .windowInsetsPadding(
                                        WindowInsets.safeDrawing.only(
                                            WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End +
                                                if (settings) WindowInsetsSides.Start else WindowInsetsSides.End,
                                        ),
                                    ),
                            )
                        }
                    } else {
                        // Phone Portrait: 液态玻璃底部导航（底层内容流经底栏后方供玻璃折射采样）
                        val glassBackdrop = rememberLayerBackdrop()
                        Box(Modifier.fillMaxSize().editorialGlassAura(palette)) {
                            mainContent(
                                Modifier
                                    .fillMaxSize()
                                    .then(
                                        // 仅在雨课堂内嵌 WebView 展开时跳过录制，清单态仍参与底栏折射
                                        if (activeTab == AppTab.HOMEWORK && homeworkWebOpen) Modifier
                                        else Modifier.layerBackdrop(glassBackdrop)
                                    )
                                    .statusBarsPadding()
                            )
                            if (!settings) {
                                // 对应 bilalgursen/liquid-glass GlassTabs + GlassLens：双层染色液滴随手势折射滑动
                                LiquidBottomTabs(
                                    selectedTabIndex = { AppTab.entries.indexOfFirst { it.name == activeTabName }.coerceAtLeast(0) },
                                    onTabSelected = { activeTabName = AppTab.entries[it].name },
                                    backdrop = glassBackdrop,
                                    tabsCount = AppTab.entries.size,
                                    // 跟随 App 内选择的主题，而不是系统深浅色
                                    isLightTheme = !palette.isDark,
                                    accentColor = palette.accent,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                        .fillMaxWidth(),
                                ) {
                                    for (i in AppTab.entries.indices) {
                                        val tab = AppTab.entries[i]
                                        val isSelected = activeTab == tab
                                        LiquidBottomTab(
                                            onClick = { activeTabName = tab.name },
                                        ) {
                                            Icon(
                                                tab.icon,
                                                contentDescription = tab.label,
                                                tint = palette.textMuted,
                                                modifier = Modifier.size(21.dp),
                                            )
                                            Text(
                                                tab.label,
                                                fontSize = 11.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                color = palette.textMuted,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Dialogs & Overlays
        if (chooseSemester) {
            AlertDialog(
                onDismissRequest = { chooseSemester = false },
                title = { Text("切换学期") },
                text = {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.semesters.forEach { choice ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (choice.semester == semester) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().clickable(enabled = !state.busy) {
                                    model.selectSemester(choice)
                                    chooseSemester = false
                                    settings = false
                                },
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(choice.semester.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        listOfNotNull(
                                            if (choice.key == state.currentKey) "当前学期" else null,
                                            if (choice.saved) "已保存" else "首次查看需联网",
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { chooseSemester = false }) { Text("关闭") } },
                dismissButton = { TextButton(onClick = model::loadSemesters, enabled = !state.busy) { Text("获取学校学期") } },
            )
        }

        var displayedReview by remember { mutableStateOf(state.syncReview) }
        if (state.syncReview != null) displayedReview = state.syncReview
        AnimatedVisibility(
            visible = state.syncReview != null,
            enter = slideInHorizontally(tween(300)) { it },
            exit = slideOutHorizontally(tween(300)) { it },
        ) {
            displayedReview?.let { review ->
                SyncReviewPage(review, state.busy, model::cancelSyncReview, model::confirmSyncReview)
            }
        }

        state.termPrompt?.let { prompt ->
            var weekText by remember(prompt) { mutableStateOf(prompt.suggestedWeek.toString()) }
            val weekValue = weekText.toIntOrNull()
            AlertDialog(
                onDismissRequest = model::cancelTermPrompt,
                title = { Text("确定教学周") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(prompt.choice.semester.label)
                        Text(
                            "第一次同步这个学期时，需要知道现在上到第几教学周，" +
                                "才能把学校的「周次」换算成具体日期。",
                            fontSize = 13.sp,
                        )
                        OutlinedTextField(
                            value = weekText,
                            onValueChange = { weekText = it.filter { ch -> ch.isDigit() }.take(2) },
                            label = { Text("当前是第几教学周") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        Text("填写错误会导致整学期课表日期整体偏移，可在设置里重新同步修正。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { weekValue?.let { model.confirmTermStart(it) } },
                        enabled = weekValue != null && weekValue in 1..25 && !state.busy,
                    ) { Text("开始同步") }
                },
                dismissButton = { TextButton(onClick = model::cancelTermPrompt) { Text("取消") } },
            )
        }

        state.notice?.let { message ->
            AlertDialog(
                onDismissRequest = model::dismissNotice,
                containerColor = MaterialTheme.colorScheme.surface,
                title = { Text("提示") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = model::dismissNotice) { Text("确认") } },
            )
        }

        adjustError?.let { message ->
            AlertDialog(
                onDismissRequest = { adjustError = null },
                containerColor = MaterialTheme.colorScheme.surface,
                title = { Text("调整未保存") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { adjustError = null }) { Text("确认") } },
            )
        }

        state.backupPreview?.let { backup ->
            AlertDialog(
                onDismissRequest = model::cancelRestore,
                containerColor = MaterialTheme.colorScheme.surface,
                title = { Text("恢复这份备份？") },
                text = {
                    Column(
                        Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "备份时间：${
                                Instant.ofEpochMilli(backup.createdAt)
                                    .atZone(SHANGHAI_ZONE)
                                    .format(BACKUP_DISPLAY_FMT)
                            }",
                        )
                        Text("${backup.semesters.size} 个学期 · ${backup.courses} 次上课")
                        Text(backup.semesters.joinToString("\n"))
                        Text("将覆盖全部学期的课表和备注，备份后的修改将丢失。")
                    }
                },
                confirmButton = { TextButton(onClick = model::restoreBackup, enabled = !state.busy) { Text("确认恢复") } },
                dismissButton = { TextButton(onClick = model::cancelRestore, enabled = !state.busy) { Text("取消") } },
            )
        }

        if (chooseWeek && semester != null) {
            AlertDialog(
                onDismissRequest = { chooseWeek = false },
                title = { Text("选择周次") },
                text = {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        (1..semester.weekCount).chunked(4).forEach { weeks ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                weeks.forEach { week ->
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        WeekNumberButton(week, week == pager.currentPage + 1) {
                                            goToWeek(week)
                                            chooseWeek = false
                                        }
                                    }
                                }
                                repeat(4 - weeks.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            semester?.weekAt(LocalDate.now(SHANGHAI_ZONE))?.let(goToWeek)
                            chooseWeek = false
                        }) { Text("回到本周") }
                        FilledTonalButton(onClick = { chooseWeek = false }) { Text("关闭") }
                    }
                },
            )
        }

        syncResult?.let { (title, reason) ->
            Dialog(onDismissRequest = { syncResult = null; model.dismissSyncNotice() }) {
                GlassDialogSurface(palette = palette) {
                    Column(
                        Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        reason?.let {
                            Text(
                                it,
                                Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                                textAlign = TextAlign.Center,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (reason?.contains("重新登录") == true) {
                                TextButton(
                                    onClick = {
                                        syncResult = null
                                        model.dismissSyncNotice()
                                        model.relogin()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("重新登录", color = palette.accent) }
                            }
                            GlassPillButton(
                                onClick = { syncResult = null; model.dismissSyncNotice() },
                                material = GlassButtonMaterial.Tinted,
                                tintColor = palette.accent,
                                isLightTheme = !palette.isDark,
                                modifier = Modifier.weight(1f),
                            ) { Text("确认", color = Color.White, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }

        detail?.let { course ->
            AlertDialog(
                onDismissRequest = { detail = null },
                containerColor = palette.bgSurface,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Text(
                        course.name,
                        fontFamily = FontFamily.Serif,
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                        letterSpacing = (-0.3).sp,
                        fontWeight = FontWeight.Normal,
                        color = palette.textPrimary,
                    )
                },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        DetailRow("日期", "${course.date}  周${"一二三四五六日"[course.date.dayOfWeek.value - 1]}")
                        DetailRow("时间", "${course.start}—${course.end}")
                        DetailRow("教师", course.teachers.joinToString("、").ifBlank { "—" })
                        DetailRow("地点", course.rooms.joinToString("、").ifBlank { "待定" })
                        DetailRow("备注", course.notes.ifBlank { "暂无" })
                        Text(
                            if (course.manual) "手动添加" else if (course.localId != null) "学校教务 · 已单独修改" else "学校教务",
                            fontSize = 10.sp,
                            letterSpacing = 1.sp,
                            color = palette.textMuted,
                        )
                    }
                },
                dismissButton = if (state.viewingCurrent && !state.busy) {
                    {
                        TextButton(onClick = {
                            val target = course
                            detail = null
                            editCourse = target
                            editing = true
                        }) { Text("编辑/调课", color = palette.accent, fontWeight = FontWeight.Medium) }
                    }
                } else null,
                confirmButton = {
                    OutlinedButton(
                        onClick = { detail = null },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, palette.borderSubtle),
                    ) { Text("关闭", color = palette.textSecondary) }
                },
            )
        }
    }
}

@Composable
private fun TimetableTabContent(
    model: SchoolViewModel,
    pager: androidx.compose.foundation.pager.PagerState,
    hasAvailableUpdate: Boolean,
    onChooseWeek: () -> Unit,
    onGoToWeek: (Int) -> Unit,
    onSyncClick: () -> Unit,
    onAddCourse: () -> Unit,
    onAddAt: (LocalDate, LocalTime, LocalTime) -> Unit,
    onAdjust: (SchoolCourse, LocalDate, LocalTime, LocalTime) -> Unit,
    onOpenSettings: () -> Unit,
    onCourseClick: (SchoolCourse) -> Unit,
    onCourseLongClick: (SchoolCourse) -> Unit,
    bottomBarPadding: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val state = model.state
    val semester = state.stored?.download?.semester
    val preview = state.stored?.week((pager.settledPage + 1).coerceAtMost(semester?.weekCount ?: 1))
    var now by remember { mutableStateOf(ZonedDateTime.now(SHANGHAI_ZONE)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = ZonedDateTime.now(SHANGHAI_ZONE)
        }
    }

    Column(modifier.padding(bottom = bottomBarPadding)) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(palette.bgSurface)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(enabled = preview != null, onClick = onChooseWeek)
                        .padding(vertical = 2.dp, horizontal = 4.dp),
                ) {
                    EditorialEyebrow(semester?.label ?: "TIMETABLE")
                    Text(
                        preview?.let { "第 ${it.week} 周 ▾" } ?: "三大课表",
                        fontFamily = FontFamily.Serif,
                        fontSize = 26.sp,
                        lineHeight = 30.sp,
                        letterSpacing = (-0.4).sp,
                        fontWeight = FontWeight.Normal,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.viewingCurrent) {
                        HeaderAddButton(enabled = semester != null && !state.busy) { onAddCourse() }
                    }
                    if (state.viewingCurrent) {
                        if (state.busy) {
                            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    Modifier.size(18.dp),
                                    color = palette.accent,
                                    strokeWidth = 2.dp,
                                )
                            }
                        } else {
                            HeaderIconAction(
                                icon = AppIcons.Sync,
                                contentDescription = if (state.signedIn) "同步课表" else "登录教务",
                                enabled = !state.storageProblem,
                                onClick = onSyncClick,
                            )
                        }
                    }
                    Box {
                        HeaderIconAction(
                            icon = AppIcons.Settings,
                            contentDescription = "设置",
                            onClick = onOpenSettings,
                        )
                        if (hasAvailableUpdate) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 6.dp, end = 6.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(palette.danger),
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!state.viewingCurrent) {
                    Text(
                        semester?.label.orEmpty(),
                        fontSize = 11.sp,
                        color = palette.accent,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                preview?.let {
                    val range = it.semester.range(it.week)
                    Text(
                        "${range.start.format(SHORT_DATE_FMT)}—${range.end.format(SHORT_DATE_FMT)}",
                        fontSize = 11.sp,
                        color = palette.textMuted,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

        if (state.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = palette.accent)
            Text(
                if (state.status == "登录中…") "登录中…" else state.status,
                Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                fontSize = 11.sp,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (preview == null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(state.status, color = palette.textSecondary)
                    if (state.signedIn && !state.busy) {
                        Button(onClick = { model.readCurrent() }) { Text("同步整学期课表") }
                    }
                }
            }
        } else {
            HorizontalPager(state = pager, modifier = Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
                // 切到周数更少的学期时 Pager 可能短暂停在越界页，兜底避免 week() 的 require 抛异常
                val stored = state.stored ?: return@HorizontalPager
                val weekNumber = page + 1
                if (weekNumber <= stored.download.semester.weekCount) {
                    WeekTimeline(
                        preview = stored.week(weekNumber),
                        now = now,
                        onCourse = onCourseClick,
                        onEdit = onCourseLongClick,
                        onAddAt = onAddAt,
                        onAdjust = onAdjust,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (state.signedIn && state.viewingCurrent && state.businesses.size > 1) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.businesses.forEach { business ->
                    FilledTonalButton(onClick = { model.readCurrent() }, enabled = !state.busy) {
                        Text(business.name)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    model: SchoolViewModel,
    state: cn.ctgu.timetable.school.SchoolUiState,
    semesterLabel: String?,
    mode: String,
    updateController: AppUpdateController,
    onBack: () -> Unit,
    onChooseSemester: () -> Unit,
    onRecalibrate: () -> Unit,
    onChangeMode: (String) -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onOpenPortal: () -> Unit,
    onLogin: (() -> Unit)? = null,
    onLogout: () -> Unit,
) {
    val palette = LocalAppPalette.current
    val remoteUpdate = updateController.availableUpdate
    Box(
        Modifier.fillMaxSize().background(palette.bgPage),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
                // 手机端主内容只处理了状态栏；设置页隐藏了底部导航，需要自己让出系统导航栏
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FilledTonalButton(onClick = onBack) { Text("‹ 返回课表") }
            EditorialEyebrow("SETTINGS · 三大课表")
            EditorialTitle("设置")

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.bgSurface,
                border = BorderStroke(0.6.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("学期切换", style = MaterialTheme.typography.titleMedium)
                    FilledTonalButton(
                        onClick = onChooseSemester,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(semesterLabel ?: "选择学期", textAlign = TextAlign.Center)
                    }
                    FilledTonalButton(
                        onClick = onRecalibrate,
                        enabled = !state.busy && state.stored != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("重新设置教学周（课表日期整体偏移时用）", textAlign = TextAlign.Center)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.bgSurface,
                border = BorderStroke(0.6.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("外观主题", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
                    listOf("light" to "浅色模式", "dark" to "深色模式", "system" to "跟随系统").forEach { (value, label) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .selectable(selected = mode == value, role = Role.RadioButton, onClick = { onChangeMode(value) })
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = mode == value, onClick = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.bgSurface,
                border = BorderStroke(0.6.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("备份与恢复（JSON）", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilledTonalButton(
                            onClick = onExportBackup,
                            enabled = !state.busy && state.stored != null && !state.storageProblem,
                            modifier = Modifier.weight(1f),
                        ) { Text("导出备份") }
                        FilledTonalButton(
                            onClick = onRestoreBackup,
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("恢复备份") }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.bgSurface,
                border = BorderStroke(0.6.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("版本与更新", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (remoteUpdate != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = palette.dangerSoft,
                            ) {
                                Text(
                                    "有新版 v${remoteUpdate.versionName}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.danger,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        } else {
                            Text(
                                "当前 v${updateController.localVersionName}",
                                fontSize = 12.sp,
                                color = palette.textMuted,
                            )
                        }
                    }
                    Text(
                        "发布到 GitHub 后可开启自动检测新版，覆盖安装会保留全部课表数据。",
                        fontSize = 12.sp,
                        color = palette.textMuted,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilledTonalButton(
                            onClick = { updateController.triggerCheck(manual = true) },
                            enabled = !updateController.checking,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                when {
                                    updateController.checking -> "正在检查…"
                                    remoteUpdate != null -> "查看新版 v${remoteUpdate.versionName}"
                                    else -> "检查更新"
                                },
                            )
                        }
                        if (AppUpdateChecker.CONFIGURED) {
                            FilledTonalButton(
                                onClick = { updateController.openUrl(AppUpdateChecker.GITHUB_RELEASES_LATEST_PAGE) },
                                modifier = Modifier.weight(1f),
                            ) { Text("GitHub 发布页") }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onOpenPortal,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("在浏览器打开教务网页") }

            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            AutoLoginCard(model)

            if (onLogin != null) {
                Button(
                    onClick = onLogin,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("登录教务", color = Color.White) }
            }

            OutlinedButton(
                onClick = onLogout,
                enabled = state.signedIn || state.vaultProblem,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.danger),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("退出当前账号") }
        }
    }
}

@Composable
private fun LoginPage(
    model: SchoolViewModel,
    updateController: AppUpdateController,
    onOpenHomework: () -> Unit,
    onOpenOffline: (() -> Unit)? = null,
) {
    val palette = LocalAppPalette.current
    val state = model.state
    var webOpen by rememberSaveable { mutableStateOf(false) }
    var autoOpenAttempted by rememberSaveable { mutableStateOf(false) }

    // 从「重新登录」进来时直接打开教务网页；开了自动登录的话，登录页一出现就自动打开。
    // autoOpenAttempted 会跨 Activity 重建保存，用户手动返回后不会又被强行打开。
    LaunchedEffect(state.openLoginWeb, state.autoLogin, state.credentialsSaved) {
        val explicit = state.openLoginWeb
        if (explicit || (!autoOpenAttempted && state.autoLogin && state.credentialsSaved)) {
            autoOpenAttempted = true
            webOpen = true
            if (explicit) model.consumeOpenLoginWeb()
        }
    }

    if (webOpen) {
        WebLoginScreen(model, onBack = { webOpen = false })
        return
    }

    val loginBackdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .layerBackdrop(loginBackdrop)
                .editorialGlassAura(palette)
        )
        Box(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 20.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .liquidGlassCard(loginBackdrop, palette),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 28.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier
                            .size(84.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(0.8.dp, palette.borderSubtle, CircleShape)
                            .padding(4.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_app_logo),
                            contentDescription = "三大课表",
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Text("三大课表", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    Text(
                        "三峡大学课表 · 第三方开源工具（非官方）",
                        fontSize = 12.sp,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "登录在三峡大学教务网页里完成。默认不保存密码；" +
                            "开启下方「自动登录」后，学号密码会用 Android Keystore 加密保存在本机，" +
                            "仅用于自动填充学校登录页。",
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                    state.error?.let {
                        Text(it, color = palette.danger, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    }
                    GlassPillButton(
                        onClick = { webOpen = true },
                        enabled = !state.busy && !state.storageProblem,
                        material = GlassButtonMaterial.Tinted,
                        backdrop = loginBackdrop,
                        tintColor = palette.accent,
                        isLightTheme = !palette.isDark,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.busy) "正在同步…" else "打开教务登录", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    if (onOpenOffline != null) {
                        GlassPillButton(
                            onClick = onOpenOffline,
                            material = GlassButtonMaterial.Clear,
                            backdrop = loginBackdrop,
                            contentColor = palette.textPrimary,
                            isLightTheme = !palette.isDark,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("离线查看已保存课表", color = palette.textPrimary, fontWeight = FontWeight.Medium)
                        }
                    }
                    AutoLoginCard(model)
                    Text(
                        "校外访问可能需要先连校园网或学校 WebVPN。",
                        fontSize = 11.sp,
                        color = palette.textMuted,
                    )
                    TextButton(onClick = onOpenHomework) {
                        Text("只看雨课堂作业（不用登录教务）", fontSize = 12.sp, color = palette.textSecondary)
                    }
                    TextButton(
                        onClick = { updateController.triggerCheck(manual = true) },
                        enabled = !updateController.checking,
                    ) {
                        val remote = updateController.availableUpdate
                        Text(
                            when {
                                updateController.checking -> "正在检查新版本…"
                                remote != null -> "发现新版本 v${remote.versionName} · 点击下载更新"
                                else -> "当前版本 v${updateController.localVersionName} · 检查更新"
                            },
                            fontSize = 12.sp,
                            color = if (remote != null) palette.accent else palette.textMuted,
                        )
                    }
                    if (state.vaultProblem) {
                        TextButton(onClick = model::logout, enabled = !state.busy) { Text("重置登录") }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.bgElevated,
                        border = BorderStroke(0.6.dp, palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "非官方第三方开源客户端说明",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                            )
                            Text(
                                "• 本软件为个人学习开源工具，非三峡大学官方应用。\n" +
                                    "• 零中转服务器：课表直接从学校教务系统读取，Cookie 经 Android Keystore 加密存于本机。\n" +
                                    "• 课表、成绩及考场安排最终请以学校官方教务系统为准。",
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = palette.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoLoginCard(model: SchoolViewModel) {
    val palette = LocalAppPalette.current
    val state = model.state
    var editing by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.bgElevated,
        border = BorderStroke(0.6.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自动登录", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    Text(
                        when {
                            state.autoLogin -> "已开启，掉线后会在后台自动续登"
                            state.credentialsSaved -> "已保存密码，自动登录已关闭"
                            else -> "本机加密保存密码，自动填充学校登录页"
                        },
                        fontSize = 11.sp,
                        color = palette.textMuted,
                    )
                }
                Switch(
                    checked = state.autoLogin,
                    onCheckedChange = { on ->
                        if (on && !state.credentialsSaved) {
                            editing = true
                        } else {
                            model.setAutoLogin(on)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = palette.accent,
                        uncheckedThumbColor = palette.textMuted,
                        uncheckedTrackColor = palette.bgSurface,
                        uncheckedBorderColor = palette.borderSubtle,
                    ),
                )
            }

            if (editing || (!state.credentialsSaved && state.autoLogin)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("学号") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = palette.danger, fontSize = 11.sp) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "取消",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { editing = false; error = null }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            saving = true
                            error = null
                            model.saveCredentials(username, password) { err ->
                                saving = false
                                if (err == null) {
                                    editing = false
                                    password = ""
                                } else {
                                    error = err
                                }
                            }
                        },
                        enabled = !saving,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    ) {
                        Text(if (saving) "保存中…" else "保存并开启", color = Color.White, fontSize = 12.sp)
                    }
                }
                Text(
                    "密码用 Android Keystore 加密保存在本机，仅用于自动填充学校登录页，不会上传。" +
                        "退出登录会删除保存的密码。",
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = palette.textMuted,
                )
            } else if (state.credentialsSaved) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.autoLogin) "下次登录会自动填充学号密码" else "自动登录已关闭",
                        fontSize = 11.sp,
                        color = palette.textMuted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "更新",
                        fontSize = 11.5.sp,
                        color = palette.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { editing = true; error = null }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    Text(
                        "删除",
                        fontSize = 11.5.sp,
                        color = palette.danger,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { model.clearCredentials() }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
            if (state.signedIn && !state.vaultProblem && !state.storageProblem) {
                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.sessionNeedsRelogin) "教务会话已过期，建议重新验证登录态"
                        else "已开启前后台保活与 CAS 静默续签",
                        fontSize = 11.sp,
                        color = if (state.sessionNeedsRelogin) palette.danger else palette.textMuted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "更新登录",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { model.relogin() }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * 单实例预热 WebView 的加载代次跟踪（只在主线程访问）。
 * WebView 复用后，上一页被 stopLoading/loadUrl 打断时可能还会迟到 onPageFinished /
 * onReceivedError；这些回调必须被忽略，不能记到新发起的 generation 上，
 * 否则 WarmupTracker 的 generation 过滤形同虚设，会把被打断的旧页当成新页的结果。
 */
private class WarmupLoadState {
    private var generation: Long = 0L
    private var awaitingStart = false
    private var staleCallbacksPossible = false
    private var inFlight = false

    /** 发起一次新的 loadUrl。 */
    fun beginLoad(nextGeneration: Long) {
        staleCallbacksPossible = inFlight
        generation = nextGeneration
        awaitingStart = true
        inFlight = false
    }

    /** 返回 onPageStarted 应归属的 generation。 */
    fun onStarted(): Long {
        awaitingStart = false
        inFlight = true
        return generation
    }

    /** 返回 onPageFinished 应归属的 generation；null 表示是被打断旧页的迟到回调，应忽略。 */
    fun onFinished(): Long? {
        if (awaitingStart) return null
        inFlight = false
        return generation
    }

    /** 返回 onReceivedError 应归属的 generation；null 表示是被打断旧页的迟到回调，应忽略。 */
    fun onFailed(): Long? {
        if (awaitingStart && staleCallbacksPossible) return null
        awaitingStart = false
        inFlight = false
        return generation
    }
}

/**
 * 隐藏的会话预热 WebView：学校 WAF 的 _WEU Cookie 由课表页 JS 生成，
 * 每次启动或回到前台后悄悄加载一次课表页，保证后续接口调用不被 403。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SessionWarmer(
    url: String,
    generation: Long,
    autoLogin: Boolean,
    onAutoFill: ((String) -> Unit) -> Unit,
    onPageStarted: (Long, String?) -> Unit,
    onPageFinished: (Long, String?) -> Unit,
    onPageFailed: (Long, String?) -> Unit,
) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var loadedGeneration by remember { mutableLongStateOf(-1L) }
    var silentFillAttempts by remember { mutableIntStateOf(0) }
    var lastFillUrl by remember { mutableStateOf("") }
    val loadState = remember { WarmupLoadState() }
    val currentGeneration by rememberUpdatedState(generation)
    val currentAutoLogin by rememberUpdatedState(autoLogin)
    LaunchedEffect(generation, url) {
        if (generation != loadedGeneration) {
            loadedGeneration = generation
            silentFillAttempts = 0
            lastFillUrl = ""
            web?.let { view ->
                loadState.beginLoad(generation)
                view.stopLoading()
                view.loadUrl(url)
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            web?.apply { stopLoading(); destroy() }
            web = null
        }
    }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                // 用 alpha 而不是 INVISIBLE：不可见的 WebView 可能被判定为后台页面而暂停 JS
                alpha = 0.01f
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                // 续期不能拿缓存页冒充「已经回到教务站」
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        onPageStarted(loadState.onStarted(), url)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        CookieManager.getInstance().flush()
                        // 被打断的旧页面迟到的 onPageFinished 直接忽略
                        val gen = loadState.onFinished() ?: return
                        val finishedUrl = url.orEmpty()
                        val isLogin = SilentRenewal.isLoginPage(finishedUrl)
                        if (isLogin && web === view) {
                            runCatching { view.evaluateJavascript(REMEMBER_ME_SCRIPT, null) }
                            view.postDelayed({
                                if (web === view && SilentRenewal.isLoginPage(view.url.orEmpty())) {
                                    runCatching { view.evaluateJavascript(REMEMBER_ME_SCRIPT, null) }
                                }
                            }, 650)
                            if (currentAutoLogin && isAutoFillPage(finishedUrl) &&
                                silentFillAttempts < 3 && finishedUrl != lastFillUrl
                            ) {
                                lastFillUrl = finishedUrl
                                silentFillAttempts++
                                val dispatchAutoFill: () -> Unit = {
                                    onAutoFill { script ->
                                        if (web === view && isAutoFillPage(view.url)) {
                                            runCatching { view.evaluateJavascript(script, null) }
                                        }
                                    }
                                }
                                dispatchAutoFill()
                                view.postDelayed({
                                    if (web === view && isAutoFillPage(view.url)) {
                                        dispatchAutoFill()
                                    }
                                }, 750)
                            }
                        }
                        onPageFinished(gen, url)
                        if (!isLogin && SilentRenewal.isJwappPage(finishedUrl) && web === view) {
                            val liveNow = SessionKeepAlive.readLiveJwxtCookie(CookieManager.getInstance()).orEmpty()
                            if (!liveNow.contains("_WEU=")) {
                                view.postDelayed({
                                    if (web === view) {
                                        CookieManager.getInstance().flush()
                                        onPageFinished(gen, url)
                                    }
                                }, 700)
                            }
                        }
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: android.webkit.WebResourceRequest,
                        error: android.webkit.WebResourceError,
                    ) {
                        // 主文档加载失败要单独通知：这是网络问题，不是登录失效
                        if (request.isForMainFrame) {
                            loadState.onFailed()?.let { onPageFailed(it, request.url.toString()) }
                        }
                    }
                }
                loadedGeneration = currentGeneration
                loadState.beginLoad(currentGeneration)
                loadUrl(url)
                web = this
            }
        },
        modifier = Modifier.size(1.dp),
    )
}

/**
 * 学校统一身份认证登录页上的「记住我 / 免登录」选项：自动勾选。
 * 这样下次登录时 CAS 会下发更长期的登录 Cookie，静默续期能维持更久。
 * 找不到对应复选框时什么也不做，不影响正常登录。
 */
private const val REMEMBER_ME_SCRIPT = """(function(){try{
var bs=document.querySelectorAll('input[type="checkbox"]');
for(var i=0;i<bs.length;i++){
  var b=bs[i],id=b.id||'',name=b.name||'';
  var lab=id?document.querySelector('label[for="'+id+'"]'):null;
  var txt=((lab&&lab.innerText)||(b.parentElement&&b.parentElement.innerText)||'');
  if(/remember|记住|免登录|自动登录|一周|7天/i.test((id+' '+name+' '+txt))){
    if(!b.checked){b.click();if(!b.checked){b.checked=true;b.dispatchEvent(new Event('change',{bubbles:true}));b.dispatchEvent(new Event('input',{bubbles:true}));}}
  }
}
}catch(e){}})();"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebLoginScreen(
    model: SchoolViewModel,
    onBack: () -> Unit,
    title: String = "三峡大学教务登录",
    subtitle: String? = null,
    submitLabel: String = "我已完成登录，同步课表",
    busyLabel: String = "正在同步…",
    onCompleteCookie: (String) -> Unit = model::completeLogin,
    /** 提交登录成功后关闭登录页；默认与返回一致，轻登录场景由 ViewModel 自己收起面板。 */
    onSubmitted: () -> Unit = onBack,
) {
    val state = model.state
    var web by remember { mutableStateOf<WebView?>(null) }
    var cookieReady by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var submitted by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var warmingUp by remember { mutableStateOf(false) }
    var lastAutoFillUrl by remember { mutableStateOf("") }
    var lastAutoFillAt by remember { mutableStateOf(0L) }
    var autoFillAttempts by remember { mutableStateOf(0) }
    val onLoginPage = SilentRenewal.isLoginPage(currentUrl)

    fun readMergedCookie(): String? {
        val manager = CookieManager.getInstance()
        manager.flush()
        return SessionKeepAlive.readLiveJwxtCookie(manager) ?: manager.getCookie(CTGU_COOKIE_URL)
    }

    fun submitCookie(cookie: String) {
        if (submitted || cookie.isBlank()) return
        submitted = true
        onCompleteCookie(cookie)
        onSubmitted()
    }

    fun evaluateCookieReady(view: WebView, url: String) {
        val cookie = readMergedCookie()
        val loginPage = SilentRenewal.isLoginPage(url)
        val hasSession = !cookie.isNullOrBlank() && cookie.contains("JSESSIONID=")
        val hasWafCookie = !cookie.isNullOrBlank() && cookie.contains("_WEU=")
        cookieReady = !loginPage && hasSession && hasWafCookie
        if (loginPage || hasWafCookie) warmingUp = false
        if (cookieReady && model.state.autoLogin && !submitted && !model.state.storageProblem) {
            if (model.state.busy) {
                view.postDelayed({
                    if (web === view && cookieReady && !submitted &&
                        !model.state.busy && !model.state.storageProblem
                    ) {
                        readMergedCookie()?.let(::submitCookie)
                    }
                }, 1_200)
            } else if (!cookie.isNullOrBlank()) {
                submitCookie(cookie)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            web?.apply { stopLoading(); destroy() }
            web = null
        }
    }

    BackHandler {
        if (web?.canGoBack() == true) web?.goBack() else onBack()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(title, Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            TextButton(
                onClick = {
                    readMergedCookie()?.let(::submitCookie)
                },
                enabled = cookieReady && !state.busy && !submitted,
            ) { Text(if (state.busy) "处理中" else "完成", fontWeight = FontWeight.SemiBold) }
        }
        if (!subtitle.isNullOrBlank()) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
                Text(
                    subtitle,
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: android.webkit.WebResourceRequest,
                        ): Boolean {
                            // 只允许校内域名，避免登录页被带到外部站点
                            return !isAllowedHost(request.url.host, "ctgu.edu.cn")
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            if (web !== view) return
                            loading = true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            if (web !== view) return
                            loading = false
                            currentUrl = url ?: ""
                            val loginPage = SilentRenewal.isLoginPage(currentUrl)
                            if (loginPage) {
                                // 自动勾选「记住我」，延长统一认证会话的寿命
                                runCatching { view.evaluateJavascript(REMEMBER_ME_SCRIPT, null) }
                                view.postDelayed({
                                    if (web === view && SilentRenewal.isLoginPage(view.url.orEmpty())) {
                                        runCatching { view.evaluateJavascript(REMEMBER_ME_SCRIPT, null) }
                                    }
                                }, 800)
                                // 开启了自动登录：只在学校 HTTPS 统一认证登录页填充
                                if (model.state.autoLogin && isAutoFillPage(currentUrl) && autoFillAttempts < 3) {
                                    val now = System.currentTimeMillis()
                                    if (currentUrl != lastAutoFillUrl || now - lastAutoFillAt > 5_000) {
                                        lastAutoFillUrl = currentUrl
                                        lastAutoFillAt = now
                                        autoFillAttempts++
                                        val runFill: () -> Unit = {
                                            model.autoFillLogin { script ->
                                                if (web === view && isAutoFillPage(view.url)) {
                                                    runCatching { view.evaluateJavascript(script, null) }
                                                }
                                            }
                                        }
                                        runFill()
                                        view.postDelayed({
                                            if (web === view && isAutoFillPage(view.url)) {
                                                // 若页面脚本晚于 onload 渲染输入框，短暂延迟后再补一次
                                                runCatching {
                                                    view.evaluateJavascript(
                                                        "(function(){var p=document.querySelector('input[type=\"password\"],#password');return (p&&p.value)?'1':'0';})();",
                                                    ) { result ->
                                                        if (result != "\"1\"" && web === view && isAutoFillPage(view.url)) {
                                                            runFill()
                                                        }
                                                    }
                                                }
                                            }
                                        }, 650)
                                    }
                                }
                            }
                            evaluateCookieReady(view, currentUrl)
                            if (!loginPage) {
                                val snapshotCookie = readMergedCookie()
                                val hasSession = !snapshotCookie.isNullOrBlank() && snapshotCookie.contains("JSESSIONID=")
                                val hasWafCookie = !snapshotCookie.isNullOrBlank() && snapshotCookie.contains("_WEU=")
                                if (hasSession && !hasWafCookie) {
                                    view.postDelayed({
                                        if (web === view) evaluateCookieReady(view, view.url ?: currentUrl)
                                    }, 600)
                                    view.postDelayed({
                                        if (web === view) {
                                            evaluateCookieReady(view, view.url ?: currentUrl)
                                            if (!cookieReady && !warmingUp) {
                                                warmingUp = true
                                                view.loadUrl(CTGU_WARMUP_URL)
                                            }
                                        }
                                    }, 1_400)
                                }
                            }
                        }
                    }
                    loadUrl(CTGU_LOGIN_URL)
                    web = this
                }
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        cookieReady -> "已检测到教务登录态，可以继续同步课表。"
                        onLoginPage -> "请先在上方网页完成登录（统一身份认证 / 本地登录）。"
                        else -> "正在等待教务校验脚本完成…"
                    },
                    fontSize = 12.5.sp,
                    color = if (cookieReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        val cookie = readMergedCookie()
                        android.util.Log.i("CTGU", "bottom login submit click, cookie=" + (cookie?.length ?: -1))
                        if (!cookie.isNullOrBlank()) {
                            submitCookie(cookie)
                        }
                    },
                    enabled = cookieReady && !state.busy && !submitted,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(if (state.busy) busyLabel else submitLabel, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val palette = LocalAppPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            Modifier.width(44.dp),
            fontSize = 10.sp,
            lineHeight = 20.sp,
            letterSpacing = 1.sp,
            color = palette.textMuted,
        )
        Text(
            value,
            Modifier.weight(1f),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = palette.textPrimary,
        )
    }
}

private enum class AdjustMode { Move, Resize }

private data class AdjustState(
    val course: SchoolCourse,
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val mode: AdjustMode = AdjustMode.Move,
)

private fun sameManualCourse(a: SchoolCourse, b: SchoolCourse): Boolean {
    val idA = a.localId
    val idB = b.localId
    if (idA != null && idB != null) return idA == idB
    // localId 可能为空（旧数据或特殊来源），退化为课程+日期+时间匹配，
    // 避免调整时原块没有被隐藏而出现两个块。
    return a.lessonId == b.lessonId && a.date == b.date &&
        a.start == b.start && a.end == b.end
}

private fun snapTime(minutes: Int): LocalTime {
    val snapped = ((minutes + 2) / 5) * 5
    val hour = (snapped / 60).coerceIn(8, 22)
    val minute = if (hour >= 22) 0 else snapped % 60
    return LocalTime.of(hour, minute)
}

@Composable
private fun WeekTimeline(
    preview: WeekPreview,
    now: ZonedDateTime,
    onCourse: (SchoolCourse) -> Unit,
    onEdit: (SchoolCourse) -> Unit,
    onAddAt: (LocalDate, LocalTime, LocalTime) -> Unit,
    onAdjust: (SchoolCourse, LocalDate, LocalTime, LocalTime) -> Unit,
    modifier: Modifier,
) {
    val palette = LocalAppPalette.current
    var pendingSlot by remember { mutableStateOf<Triple<LocalDate, LocalTime, LocalTime>?>(null) }
    var adjusting by remember { mutableStateOf<AdjustState?>(null) }
    var dragAccum by remember { mutableStateOf(Offset.Zero) }
    val first = preview.semester.start
        .with(TemporalAdjusters.previousOrSame(preview.semester.weekStart))
        .plusWeeks((preview.week - 1).toLong())
    val today = now.toLocalDate()
    val nowMinutes = now.hour * 60 + now.minute
    val showNowLine = nowMinutes in 480..1320
    val nowFraction = if (showNowLine) timelineFraction(nowMinutes - 480) else -1f

    // Clamp fontScale slightly inside the dense 7-column timetable grid so large system fonts don't burst narrow cells.
    val baseDensity = LocalDensity.current
    val gridDensity = remember(baseDensity) {
        Density(baseDensity.density, fontScale = baseDensity.fontScale.coerceAtMost(1.08f))
    }

    CompositionLocalProvider(LocalDensity provides gridDensity) {
        Column(modifier.fillMaxWidth().background(palette.bgPage)) {
            // 点击空白格后先确认位置：显示日期、第几节、时间与周次
            pendingSlot?.let { (date, start, end) ->
                val week = preview.semester.weekAt(date)
                val dayText = "一二三四五六日"[date.dayOfWeek.value - 1]
                val section = CtguProtocol.sectionFor(start)
                AlertDialog(
                    onDismissRequest = { pendingSlot = null },
                    containerColor = palette.bgSurface,
                    title = { Text("在这里添加安排？", fontFamily = FontFamily.Serif) },
                    text = {
                        Text(
                            buildString {
                                append("${date.monthValue}月${date.dayOfMonth}日 · 周$dayText\n")
                                if (section != null) append("第 $section 节 · ")
                                append("$start — $end")
                                if (week != null) append("\n第 $week 周")
                            },
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            color = palette.textPrimary,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingSlot = null
                            onAddAt(date, start, end)
                        }) { Text("添加安排", color = palette.accent, fontWeight = FontWeight.SemiBold) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingSlot = null }) {
                            Text("取消", color = palette.textSecondary)
                        }
                    },
                )
            }
            // Day-of-week header bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(palette.bgSurface)
                    .padding(top = 4.dp, bottom = 5.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
                    Text("时间", fontSize = 9.sp, color = palette.textMuted)
                }
                repeat(7) { day ->
                    val date = first.plusDays(day.toLong())
                    val isToday = date == today
                    Column(
                        Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "周${"一二三四五六日"[date.dayOfWeek.value - 1]}",
                            fontSize = 10.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                            color = if (isToday) palette.accent else palette.textSecondary,
                        )
                        Box(
                            Modifier
                                .padding(top = 2.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isToday) palette.todayBg else Color.Transparent)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${date.monthValue}/${date.dayOfMonth}",
                                fontSize = 10.sp,
                                lineHeight = 11.sp,
                                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                                style = TextStyle(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeightStyle = LineHeightStyle(
                                        alignment = LineHeightStyle.Alignment.Center,
                                        trim = LineHeightStyle.Trim.Both,
                                    ),
                                ),
                                color = if (isToday) palette.todayText else palette.textMuted,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

            // Adaptive 08:00-22:00 full-day grid:
            // - >= 500.dp height (phone portrait / tablet portrait): single-screen zero-scroll fit
            // - < 500.dp height (tablet landscape / split-screen): auto verticalScroll with 540.dp comfort height
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val needsScroll = maxHeight < MIN_COMFORT_GRID_HEIGHT
                val gridCanvasHeight = if (needsScroll) SCROLL_COMFORT_GRID_HEIGHT else maxHeight
                val scrollModifier = if (needsScroll) {
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxSize()
                }
                val isWideCols = maxWidth >= 600.dp
                val dayColWidth = ((maxWidth - 44.dp) / 7f).coerceAtLeast(1.dp)
                val labelHeight = with(LocalDensity.current) { 18.sp.toDp() }
                val topPad = 4.dp
                val bottomPad = 8.dp
                val totalHeight = (gridCanvasHeight - labelHeight - topPad - bottomPad).coerceAtLeast(120.dp)
                val origin = topPad + labelHeight / 2
                // 按需挂载：仅在拖动调课显示悬浮工具条时录制下方课表供玻璃采样
                val gridBackdrop = rememberLayerBackdrop()

                // 调整模式：顶部一条玻璃悬浮工具条
                adjusting?.let { a ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp)
                            .zIndex(3f)
                            .liquidGlassToolbar(gridBackdrop, palette),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.padding(end = 6.dp)) {
                                Text(
                                    "拖动调整「${a.course.name.take(8)}」",
                                    fontSize = 11.5.sp,
                                    color = palette.textSecondary,
                                )
                                Text(
                                    "周${"一二三四五六日"[a.date.dayOfWeek.value - 1]} ${a.start}—${a.end}",
                                    fontSize = 10.sp,
                                    color = palette.accent,
                                )
                            }
                            TextButton(onClick = { adjusting = null }) {
                                Text("取消", fontSize = 12.sp, color = palette.textMuted)
                            }
                            TextButton(onClick = { val c = a.course; adjusting = null; onEdit(c) }) {
                                Text("编辑", fontSize = 12.sp, color = palette.textSecondary)
                            }
                            TextButton(onClick = {
                                val c = a.course
                                val d = a.date
                                val s = a.start
                                val e = a.end
                                adjusting = null
                                onAdjust(c, d, s, e)
                            }) {
                                Text("完成", fontSize = 12.sp, color = palette.accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // 调整模式：浮在课表上的预览块，拖动它移动日期/时间，拖底部拉长时长
                adjusting?.let { a ->
                    val dayIndex = ChronoUnit.DAYS.between(first, a.date).toInt().coerceIn(0, 6)
                    val startFraction = timelineFraction(a.start.toSecondOfDay() / 60 - 480)
                    val endFraction = timelineFraction(a.end.toSecondOfDay() / 60 - 480)
                    val overlayTop = origin + totalHeight * startFraction
                    val overlayHeight = (totalHeight * (endFraction - startFraction)).coerceAtLeast(24.dp)
                    Box(
                        Modifier
                            .zIndex(2f)
                            .offset(x = 40.dp + dayColWidth * dayIndex, y = overlayTop)
                            .width(dayColWidth)
                            .height(overlayHeight)
                            .padding(1.5.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(palette.accent.copy(alpha = 0.18f))
                            .border(1.5.dp, palette.accent, RoundedCornerShape(7.dp))
                            .pointerInput(a.course) {
                                val totalPx = totalHeight.toPx()
                                val dayPx = dayColWidth.toPx()
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        dragAccum = Offset.Zero
                                        val inGrip = offset.y >= size.height - 18.dp.toPx()
                                        adjusting = adjusting?.copy(
                                            mode = if (inGrip) AdjustMode.Resize else AdjustMode.Move
                                        )
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragAccum += amount
                                        val cur = adjusting ?: return@detectDragGestures
                                        val dayDelta = (dragAccum.x / dayPx).roundToInt()
                                        val newDate = cur.course.date.plusDays(dayDelta.toLong())
                                            .coerceIn(first, first.plusDays(6))
                                        val originalStartFraction = timelineFraction(
                                            cur.course.start.toSecondOfDay() / 60 - 480
                                        )
                                        val originalEndFraction = timelineFraction(
                                            cur.course.end.toSecondOfDay() / 60 - 480
                                        )
                                        if (cur.mode == AdjustMode.Move) {
                                            val fraction = (originalStartFraction + dragAccum.y / totalPx)
                                                .coerceIn(0f, 1f)
                                            val duration = ChronoUnit.MINUTES.between(cur.course.start, cur.course.end)
                                            val latestStart = LocalTime.of(22, 0).minusMinutes(duration)
                                            var newStart = snapTime(480 + minutesForTimelineFraction(fraction))
                                            if (latestStart >= LocalTime.of(8, 0) && newStart > latestStart) {
                                                newStart = latestStart
                                            }
                                            val newEnd = newStart.plusMinutes(duration)
                                            adjusting = cur.copy(date = newDate, start = newStart, end = newEnd)
                                        } else {
                                            val fraction = (originalEndFraction + dragAccum.y / totalPx)
                                                .coerceIn(0f, 1f)
                                            val candidate = snapTime(480 + minutesForTimelineFraction(fraction))
                                                .coerceAtMost(LocalTime.of(22, 0))
                                            val newEnd = if (candidate >= cur.start.plusMinutes(40)) candidate else cur.end
                                            adjusting = cur.copy(date = newDate, end = newEnd)
                                        }
                                    },
                                )
                            },
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(start = 3.dp, end = 3.dp, top = 2.dp, bottom = 7.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                a.course.name,
                                fontSize = 9.5.sp,
                                lineHeight = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                // 格子比较窄，只显示开始时间；完整的起止时间在顶部工具条里
                                a.start.toString(),
                                fontSize = 8.5.sp,
                                lineHeight = 10.sp,
                                color = palette.accent,
                                maxLines = 1,
                            )
                        }
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 2.dp)
                                .width(22.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(palette.accent.copy(alpha = 0.7f)),
                        )
                    }
                }

                val adjustedCourse = adjusting?.course
                val placedByDay = remember(preview, first, adjustedCourse) {
                    val byDate = preview.courses.filter {
                        !(adjustedCourse != null && sameManualCourse(adjustedCourse, it))
                    }.groupBy { it.date }
                    List(7) { day ->
                        layoutDayCourses(byDate[first.plusDays(day.toLong())].orEmpty())
                    }
                }

                Box(if (adjusting != null) scrollModifier.layerBackdrop(gridBackdrop) else scrollModifier) {

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(gridCanvasHeight)
                            .padding(end = 4.dp),
                    ) {
                        // Left time axis
                        Box(Modifier.width(40.dp).fillMaxHeight()) {
                            repeat(15) { hour ->
                                if (hour != 5) {
                                    Box(
                                        Modifier
                                            .offset(y = topPad + totalHeight * HOUR_FRACS[hour])
                                            .fillMaxWidth()
                                            .height(labelHeight),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            HOUR_LABELS[hour],
                                            fontSize = 9.sp,
                                            lineHeight = 11.sp,
                                            color = palette.textMuted,
                                        )
                                    }
                                }
                            }
                        }

                        // 7 day columns sharing a single background grid Canvas
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            Canvas(Modifier.fillMaxWidth().offset(y = origin).height(totalHeight)) {
                                // 像纸质课表一样：隔节淡淡铺一层底色 + 节次分隔线，
                                // 不用白卡片和大圆角，避免塑料感。
                                val wash = palette.textPrimary.copy(alpha = if (palette.isDark) 0.05f else 0.032f)
                                val rule = palette.gridLine.copy(alpha = 0.7f)
                                val hourRule = palette.gridLine.copy(alpha = 0.22f)
                                for (index in 0 until CtguProtocol.PERIOD_COUNT) {
                                    val top = size.height * SECTION_TOP_FRACS[index]
                                    val bottom = size.height * SECTION_BOTTOM_FRACS[index]
                                    if ((index + 1) % 2 == 0) {
                                        drawRect(wash, topLeft = Offset(0f, top), size = Size(size.width, bottom - top))
                                    }
                                    drawLine(rule, Offset(0f, top), Offset(size.width, top), strokeWidth = 1f)
                                }
                                val lastEnd = size.height * SECTION_BOTTOM_FRACS[CtguProtocol.PERIOD_COUNT - 1]
                                drawLine(rule, Offset(0f, lastEnd), Offset(size.width, lastEnd), strokeWidth = 1f)
                                for (hour in 0 until 15) {
                                    if (hour != 5) {
                                        val y = size.height * HOUR_FRACS[hour]
                                        drawLine(hourRule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                                    }
                                }
                                val colW = size.width / 7f
                                for (day in 0 until 7) {
                                    val x = colW * day
                                    drawLine(palette.gridLine, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                                }
                            }

                            Row(Modifier.fillMaxSize()) {
                                repeat(7) { day ->
                                    val date = first.plusDays(day.toLong())
                                    val isToday = date == today
                                    Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {

                                // 点击空白处：按点到的节次新建一个自定义安排
                                Box(
                                    Modifier
                                        .matchParentSize()
                                        .pointerInput(date) {
                                            detectTapGestures { offset ->
                                                if (adjusting != null) return@detectTapGestures
                                                val originPx = origin.toPx()
                                                val totalPx = totalHeight.toPx()
                                                if (totalPx <= 0f || offset.y < originPx) {
                                                    return@detectTapGestures
                                                }
                                                val fraction = ((offset.y - originPx) / totalPx).coerceIn(0f, 1f)
                                                val minutes = minutesForTimelineFraction(fraction)
                                                val time = LocalTime.of(8, 0).plusMinutes(minutes.toLong())
                                                val (start, end) = CtguProtocol.periodFor(time)
                                                pendingSlot = Triple(date, start, end)
                                            }
                                        }
                                )

                                // 待确认的格子高亮，明确告诉用户点到的是哪一节
                                pendingSlot?.takeIf { it.first == date }?.let { (_, start, end) ->
                                    val startFraction = timelineFraction(start.toSecondOfDay() / 60 - 480)
                                    val endFraction = timelineFraction(end.toSecondOfDay() / 60 - 480)
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .offset(y = origin + totalHeight * startFraction)
                                            .height((totalHeight * (endFraction - startFraction)).coerceAtLeast(24.dp))
                                            .padding(horizontal = 1.5.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(palette.accent.copy(alpha = 0.14f))
                                            .border(
                                                1.dp,
                                                palette.accent.copy(alpha = 0.55f),
                                                RoundedCornerShape(7.dp),
                                            ),
                                    )
                                }

                                placedByDay[day].forEach { placed ->
                                    val course = placed.course
                                    val startFrac = timelineFraction(course.start.toSecondOfDay() / 60 - 480)
                                    val endFrac = timelineFraction(course.end.toSecondOfDay() / 60 - 480)
                                    val token = courseColorFor(course.name, palette.isDark)
                                    val blockH = (totalHeight * (endFrac - startFrac)).coerceAtLeast(24.dp)
                                    val roomLabel = course.rooms.firstOrNull().orEmpty()
                                    val isSplit = placed.columnCount > 1
                                    val positionModifier = if (isSplit) {
                                        val laneW = dayColWidth / placed.columnCount
                                        Modifier
                                            .offset(x = laneW * placed.column, y = origin + totalHeight * startFrac)
                                            .width(laneW)
                                    } else {
                                        Modifier
                                            .offset(y = origin + totalHeight * startFrac)
                                            .fillMaxWidth()
                                    }

                                    Box(
                                        positionModifier
                                            .height(blockH)
                                            .padding(
                                                horizontal = if (isSplit) 0.75.dp else if (isWideCols) 3.dp else 1.5.dp,
                                                vertical = 1.5.dp,
                                            )
                                            .clip(RoundedCornerShape(if (isSplit) 5.dp else 7.dp))
                                            .background(token.bg)
                                            .border(0.75.dp, token.border, RoundedCornerShape(if (isSplit) 5.dp else 7.dp))
                                            .combinedClickable(
                                                onClick = { onCourse(course) },
                                                onLongClickLabel = if (course.manual) "拖动调整" else "编辑这次上课",
                                                onLongClick = {
                                                    if (course.manual) {
                                                        dragAccum = Offset.Zero
                                                        adjusting = AdjustState(
                                                            course, course.date, course.start, course.end
                                                        )
                                                    } else {
                                                        onEdit(course)
                                                    }
                                                },
                                            )
                                            .padding(
                                                horizontal = if (isSplit) 2.dp else if (isWideCols) 5.dp else 3.dp,
                                                vertical = 3.dp,
                                            ),
                                    ) {
                                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Top) {
                                            Text(
                                                course.name,
                                                fontSize = when {
                                                    isSplit && !isWideCols -> 8.2.sp
                                                    isSplit -> 10.sp
                                                    isWideCols -> 11.5.sp
                                                    else -> 9.8.sp
                                                },
                                                lineHeight = when {
                                                    isSplit && !isWideCols -> 9.8.sp
                                                    isSplit -> 12.sp
                                                    isWideCols -> 14.sp
                                                    else -> 12.sp
                                                },
                                                fontWeight = FontWeight.SemiBold,
                                                color = token.title,
                                                maxLines = if (isSplit && !isWideCols) 4 else 3,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            if (roomLabel.isNotBlank()) {
                                                Text(
                                                    "@$roomLabel",
                                                    fontSize = when {
                                                        isSplit && !isWideCols -> 7.2.sp
                                                        isSplit -> 8.8.sp
                                                        isWideCols -> 10.sp
                                                        else -> 8.4.sp
                                                    },
                                                    lineHeight = when {
                                                        isSplit && !isWideCols -> 8.8.sp
                                                        isSplit -> 10.5.sp
                                                        isWideCols -> 12.sp
                                                        else -> 10.5.sp
                                                    },
                                                    color = token.meta,
                                                    maxLines = if (isSplit && !isWideCols) 1 else 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(top = 1.5.dp),
                                                )
                                            }
                                        }

                                        if (course.manual || course.localId != null) {
                                            Box(
                                                Modifier
                                                    .align(Alignment.TopEnd)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(token.border)
                                                    .padding(horizontal = 3.dp, vertical = 0.5.dp),
                                            ) {
                                                Text(
                                                    if (course.manual) "自" else "调",
                                                    fontSize = 7.5.sp,
                                                    lineHeight = 8.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = token.title,
                                                )
                                            }
                                        }
                                    }
                                }

                                // Real-time red dot + horizontal current-time pointer (#EF4444)
                                if (isToday && showNowLine) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .offset(y = origin + totalHeight * nowFraction - 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(palette.nowLine),
                                        )
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .height(1.6.dp)
                                                .background(palette.nowLine),
                                        )
                                    }
                                }
                            }
                        }
                            }
                        }
                    }
                }
            }
        }
    }
}
