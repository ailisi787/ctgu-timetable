package cn.ctgu.timetable.school

import android.app.Application
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.room.Room
import androidx.work.ExistingWorkPolicy
import cn.ctgu.timetable.data.BackupCodec
import cn.ctgu.timetable.data.BackupSummary
import cn.ctgu.timetable.data.LocalTimetableStore
import cn.ctgu.timetable.data.StoredSemester
import cn.ctgu.timetable.data.SyncReview
import cn.ctgu.timetable.data.TimetableBackup
import cn.ctgu.timetable.data.TimetableDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

private val SHANGHAI: ZoneId = ZoneId.of("Asia/Shanghai")

/** 首次同步某个学期时，需要用户告诉 App 现在上到第几周，才能把周次换算成日期。 */
data class TermStartPrompt(
    val choice: SemesterChoice,
    val suggestedWeek: Int,
)

data class SchoolUiState(
    val initialized: Boolean = false,
    val busy: Boolean = true,
    val signedIn: Boolean = false,
    val vaultProblem: Boolean = false,
    val storageProblem: Boolean = false,
    val status: String = "正在读取本机课表与登录信息…",
    val error: String? = null,
    val syncNotice: Pair<Long, String?>? = null,
    val businesses: List<BusinessType> = emptyList(),
    val stored: StoredSemester? = null,
    val preview: WeekPreview? = null,
    val currentKey: String? = null,
    val currentSuccessfulAt: Long? = null,
    val semesters: List<SemesterChoice> = emptyList(),
    val notice: String? = null,
    val backupPreview: BackupSummary? = null,
    val syncReview: SyncReview? = null,
    val termPrompt: TermStartPrompt? = null,
    val warmupTick: Long = 0,
    val gradeReport: GradeReport? = null,
    val gradesLoading: Boolean = false,
    val gradesError: String? = null,
    val campuses: List<CampusItem> = emptyList(),
    val selectedCampusId: String = "",
    val selectedBuildingId: String = "",
    val freeRoomDate: LocalDate = LocalDate.now(SHANGHAI),
    val buildingOccupancy: BuildingOccupancyDay? = null,
    val freeRoomsLoading: Boolean = false,
    val freeRoomsError: String? = null,
    val examTasks: List<ExamTaskItem> = emptyList(),
    val examsLoaded: Boolean = false,
    val examsLoading: Boolean = false,
    val examsError: String? = null,
) {
    val viewingCurrent: Boolean get() = stored == null || currentKey == semesterKey(stored.download.business.id, stored.download.semester.id)
}

class SchoolViewModel(application: Application) : AndroidViewModel(application) {
    var state by mutableStateOf(SchoolUiState())
        private set
    private val worker = SchoolWorkQueue.executor
    private val main = Handler(Looper.getMainLooper())
    private val epoch = SessionEpoch()
    private val vault = LoginVault(application)
    private val store = LocalTimetableStore(TimetableDatabase.get(application).timetable())
    // Only the worker accesses the cookie. UI state never contains it.
    private var session: CtguSession? = null
    private var schoolTermId: String? = null
    private var allRooms: List<FreeRoom> = emptyList()
    private var matrixRooms: List<FreeRoom> = emptyList()
    private var pendingBackup: TimetableBackup? = null
    private val schedulePrefs = WeeklySync.prefs(application)
    private var observedResult = schedulePrefs.getLong("seen", 0)
    private val resultListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "result") main.post { refreshBackgroundResult() }
    }

    init {
        schedulePrefs.registerOnSharedPreferenceChangeListener(resultListener)
        worker.execute {
            var local: StoredSemester? = null
            var storageProblem = false
            var vaultProblem = false
            val errors = mutableListOf<String>()
            try { local = store.load() } catch (_: Exception) {
                storageProblem = true
                errors.add("本地课表读取失败，未清空或覆盖数据。")
            }
            try { session = vault.load() } catch (_: Exception) {
                vaultProblem = true
                errors.add("无法读取保存的登录信息，请重新登录。")
            }
            val signedIn = session != null
            val restored = local
            val choices = if (!storageProblem) buildTermChoices() else emptyList()
            val currentKey = if (!storageProblem) store.currentKey() else null
            if (signedIn && restored != null) WeeklySync.schedule(application, restored.successfulAt)
            publish(0) { it.copy(initialized = true, busy = false, signedIn = signedIn, stored = restored,
                storageProblem = storageProblem, vaultProblem = vaultProblem,
                semesters = choices, currentKey = currentKey, currentSuccessfulAt = restored?.successfulAt,
                preview = restored?.week(initialWeek(restored.download.semester)),
                error = errors.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                status = when {
                    restored != null -> "已打开本地课表，可离线切换周次。"
                    signedIn -> "已登录教务，点击同步本学期课表。"
                    else -> "登录三峡大学教务后可同步课表。"
                }) }
        }
    }

    // ---------------------------------------------------------------- 登录

    /** 内置网页登录成功后调用：只保存 Cookie，不接触密码。 */
    fun completeLogin(cookie: String) {
        if (state.busy || state.storageProblem) return
        val fresh = CtguSession(cookie, ACCOUNT_LABEL)
        val ticket = epoch.current()
        state = state.copy(busy = true, error = null, status = "登录成功，正在读取学期…")
        worker.execute {
            try {
                // 不再用探测请求决定是否登录：刚登录时 WAF Cookie 可能还没就绪，
                // 先保存会话进入主界面，同步失败会在主界面提示并自动重新预热。
                val probe = SchoolApi(fresh)
                schoolTermId = runCatching { probe.currentTermId() }.getOrNull()
                epoch.commit(ticket) {
                    vault.save(fresh)
                    session = fresh
                }
                val existing = runCatching { store.load() }.getOrNull()
                val rolledOver = existing != null && schoolTermId != null &&
                    existing.download.semester.id != schoolTermId
                if (existing == null || rolledOver) {
                    // 首次登录：还不知道校历，先让用户填写当前教学周，再同步。
                    val choice = currentTermChoice()
                    publish(ticket) {
                        it.copy(busy = false, signedIn = true, vaultProblem = false,
                            semesters = buildTermChoices(),
                            termPrompt = choice?.let { c -> TermStartPrompt(c, 1) },
                            status = "请填写当前教学周以完成首次同步。")
                    }
                } else {
                    publish(ticket) { it.copy(signedIn = true, vaultProblem = false, semesters = buildTermChoices()) }
                    syncCurrentTerm(ticket, fresh, automatic = false, promptIfUnknown = false)
                }
            } catch (e: Exception) {
                publish(ticket) { it.copy(busy = false, error = if (e is SchoolFailure) e.message else "登录后读取失败，请重试。") }
            }
        }
    }

    /** 会话失效后重新走网页登录。 */
    fun relogin() {
        logout()
    }

    fun logout() {
        pendingBackup = null
        WeeklySync.cancel(getApplication())
        val ticket = epoch.invalidate()
        state = state.copy(
            busy = true, signedIn = false, status = "正在退出登录…", error = null, syncNotice = null,
            businesses = emptyList(), backupPreview = null, syncReview = null, termPrompt = null,
            gradeReport = null, gradesLoading = false, gradesError = null,
            campuses = emptyList(), selectedCampusId = "", selectedBuildingId = "",
            buildingOccupancy = null, freeRoomsLoading = false, freeRoomsError = null,
            examTasks = emptyList(), examsLoaded = false, examsLoading = false, examsError = null,
        )
        worker.execute {
            session = null
            try {
                vault.clear()
                // 本地会话之外，网页登录态也要一起清掉，否则退出后打开登录页仍是已登录。
                runCatching {
                    android.webkit.CookieManager.getInstance().removeAllCookies(null)
                    android.webkit.CookieManager.getInstance().flush()
                }
                publish(ticket) { it.copy(busy = false, vaultProblem = false, status = "已退出登录，本地课表保留。") }
            } catch (_: Exception) {
                publish(ticket) { it.copy(busy = false, vaultProblem = true, error = "退出未完成，请再试一次。") }
            }
        }
    }

    // ---------------------------------------------------------------- 学期

    fun loadSemesters() {
        if (state.busy || state.storageProblem) return
        val choices = buildTermChoices()
        state = state.copy(semesters = choices, notice = if (choices.isEmpty()) "暂时无法确定学期列表。" else null)
    }

    fun selectSemester(choice: SemesterChoice) {
        if (state.busy || state.storageProblem) return
        val ticket = epoch.current()
        val local = runCatching { store.load(choice.key) }.getOrNull()
        if (local == null) {
            // 新学期的开始日期未知，先问用户现在第几周
            val guess = suggestedWeek()
            state = state.copy(termPrompt = TermStartPrompt(choice, guess))
            return
        }
        state = state.copy(busy = true, notice = null)
        worker.execute {
            val choices = store.semesters()
            publish(ticket) {
                val week = if (choice.key == it.currentKey) initialWeek(local.download.semester) else 1
                it.copy(stored = local, preview = local.week(week), semesters = mergeChoices(choices, it.semesters),
                    status = "已切换学期", busy = false)
            }
        }
    }

    /** 已同步过的学期也能重新校准：用新的「当前第几周」覆盖原来的开学日期并重新同步。 */
    fun recalibrateCurrentTerm() {
        if (state.busy || state.storageProblem) return
        val stored = state.stored ?: run {
            state = state.copy(notice = "请先同步一次课表。")
            return
        }
        val choice = SemesterChoice(
            stored.download.business,
            stored.download.semester,
            true,
        )
        val week = stored.download.semester.weekAt(LocalDate.now(SHANGHAI))?.coerceIn(1, 25) ?: 1
        state = state.copy(termPrompt = TermStartPrompt(choice, week))
    }

    fun cancelTermPrompt() {
        state = state.copy(termPrompt = null)
    }

    /** 用户填写「现在是第几教学周」，据此反推第 1 周周一。 */
    fun confirmTermStart(weekInTerm: Int) {
        val prompt = state.termPrompt ?: return
        state = state.copy(termPrompt = null)
        if (state.busy) return
        val today = LocalDate.now(SHANGHAI)
        val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val startMonday = thisMonday.minusWeeks((weekInTerm.coerceIn(1, 25) - 1).toLong())
        val term = CtguProtocol.semesterOf(prompt.choice.semester.id, startMonday)
        val choice = SemesterChoice(BusinessType(SchoolApi.BUSINESS_ID, SchoolApi.BUSINESS_NAME), term, false)

        val ticket = epoch.current()
        state = state.copy(busy = true, status = "正在同步课表…", error = null)
        worker.execute {
            try {
                val active = requireSession(ticket)
                val download = SchoolApi(active).semester(term)
                commitDownload(ticket, active, download, setCurrent = true)
            } catch (e: Exception) {
                handleFailure(ticket, e)
            }
        }
    }

    private fun syncCurrentTerm(ticket: Long, active: CtguSession, automatic: Boolean, promptIfUnknown: Boolean) {
        val current = runCatching { store.load() }.getOrNull()
        val term = current?.download?.semester ?: currentTermChoice()?.semester
        if (term == null) {
            publish(ticket) { it.copy(busy = false, status = "请选择要同步的学期。") }
            return
        }
        publish(ticket) { it.copy(status = "正在同步课表…") }
        val download = SchoolApi(active).semester(term)
        commitDownload(ticket, active, download, setCurrent = true)
    }

    private fun commitDownload(ticket: Long, active: CtguSession, download: SemesterDownload, setCurrent: Boolean) {
        val review = store.previewSync(active.account, download)
        if (review != null) {
            publish(ticket) { it.copy(syncReview = review, busy = false, status = "请核对调课安排") }
            return
        }
        val stored = epoch.commit(ticket) { store.save(active.account, download, System.currentTimeMillis()) }
        val choices = store.semesters()
        val currentKey = store.currentKey()
        WeeklySync.schedule(getApplication(), stored.successfulAt, ExistingWorkPolicy.REPLACE)
        publish(ticket) { current ->
            val week = if (current.preview?.semester == download.semester) current.preview.week
            else initialWeek(download.semester)
            current.copy(stored = stored, preview = stored.week(week), currentKey = currentKey,
                currentSuccessfulAt = stored.successfulAt, semesters = mergeChoices(choices, current.semesters),
                businesses = listOf(download.business), busy = false,
                status = "同步成功 · ${download.semester.weekCount} 周，共 ${stored.effectiveCourses.size} 次课。")
        }
    }

    // ---------------------------------------------------------------- 同步与浏览

    fun readCurrent(automatic: Boolean = false) {
        if (state.busy || !state.signedIn || state.storageProblem) return
        val ticket = epoch.current()
        state = state.copy(busy = true, error = null, status = "正在读取课表…")
        worker.execute {
            try {
                WeeklySync.attempt(getApplication())
                val active = requireSession(ticket)
                val stored = runCatching { store.load() }.getOrNull()
                val liveTerm = runCatching { SchoolApi(active).currentTermId() }.getOrNull()
                schoolTermId = liveTerm ?: schoolTermId
                if (stored != null && liveTerm != null && stored.download.semester.id != liveTerm) {
                    publish(ticket) {
                        it.copy(busy = false,
                            notice = "学校已切换到新学期（${CtguProtocol.termLabel(liveTerm)}），" +
                                "请在 设置 → 学期切换 里同步新学期。")
                    }
                    return@execute
                }
                syncCurrentTerm(ticket, active, automatic = automatic, promptIfUnknown = !automatic)
                approve(ticket, null)
            } catch (e: Exception) {
                handleFailure(ticket, e)
            }
        }
    }

    fun readWeek(week: Int) {
        val stored = state.stored ?: return
        if (week !in 1..stored.download.semester.weekCount) return
        state = state.copy(preview = stored.week(week))
    }

    fun editCourses(semester: Semester, courses: List<SchoolCourse>, original: SchoolCourse?,
        delete: Boolean = false, done: (String?) -> Unit) {
        if (state.busy || state.storageProblem || !state.viewingCurrent) { done("请稍候再试。"); return }
        val ticket = epoch.current()
        state = state.copy(busy = true, error = null, status = "保存中…")
        worker.execute {
            try {
                val result = epoch.commit(ticket) {
                    store.edit(semester, courses, original, delete)
                }
                main.post {
                    if (epoch.current() == ticket) {
                        state = state.copy(busy = false, stored = result,
                            preview = result.week(state.preview?.week ?: 1), status = "已保存")
                        done(null)
                    }
                }
            } catch (e: Exception) {
                main.post {
                    if (epoch.current() == ticket) {
                        state = state.copy(busy = false)
                        done(if (e is SchoolFailure) e.message else "保存失败，请重试。")
                    }
                }
            }
        }
    }

    fun checkAutomaticSync() {
        if (state.backupPreview != null || state.syncReview != null || state.termPrompt != null) return
        refreshBackgroundResult()
        if (!state.busy && state.signedIn && !state.storageProblem && !state.vaultProblem && SchoolWorkQueue.backgroundTasks.get() == 0) {
            val successfulAt = state.currentSuccessfulAt ?: return
            if (SyncTiming.due(successfulAt, schedulePrefs.getLong("attempt", 0), System.currentTimeMillis())) {
                readCurrent(automatic = true)
            }
        }
    }

    fun dismissSyncNotice() {
        state.syncNotice?.let { schedulePrefs.edit().putLong("seen", it.first).apply() }
        state = state.copy(syncNotice = null)
    }

    fun dismissNotice() { state = state.copy(notice = null) }

    fun cancelSyncReview() {
        if (!state.busy) state = state.copy(syncReview = null, status = "已保留原有课表")
    }

    fun confirmSyncReview(useSchool: Set<String>) {
        if (state.busy || !state.signedIn) return
        val review = state.syncReview ?: return
        val ticket = epoch.current()
        state = state.copy(busy = true, notice = null)
        worker.execute {
            try {
                val active = session ?: throw SchoolFailure("请先登录。")
                val stored = epoch.commit(ticket) { store.resolveSync(active.account, review, useSchool, System.currentTimeMillis()) }
                val choices = store.semesters()
                WeeklySync.schedule(getApplication(), stored.successfulAt, ExistingWorkPolicy.REPLACE)
                publish(ticket) { ui ->
                    val week = if (ui.preview?.semester == stored.download.semester) ui.preview.week else initialWeek(stored.download.semester)
                    ui.copy(syncReview = null, stored = stored, preview = stored.week(week), busy = false,
                        semesters = mergeChoices(choices, ui.semesters),
                        currentKey = semesterKey(stored.download.business.id, stored.download.semester.id),
                        currentSuccessfulAt = stored.successfulAt, notice = "同步成功", status = "同步成功")
                }
            } catch (e: Exception) {
                handleFailure(ticket, e)
            }
        }
    }

    // ---------------------------------------------------------------- 成绩 / 考试 / 空教室

    fun loadGrades(force: Boolean = false) {
        if (!state.signedIn || state.gradesLoading) return
        if (!force && state.gradeReport != null) return
        val ticket = epoch.current()
        state = state.copy(gradesLoading = true, gradesError = null)
        worker.execute {
            try {
                val active = requireSession(ticket)
                val report = SchoolApi(active).grades()
                publish(ticket) { it.copy(gradeReport = report, gradesLoading = false, gradesError = null) }
            } catch (e: Exception) {
                val message = if (e is SchoolFailure) e.message ?: "成绩查询失败。"
                    else "暂时无法获取成绩，请稍后重试。"
                publish(ticket) { it.copy(gradesLoading = false, gradesError = message) }
            }
        }
    }

    fun loadCampusAndRooms(force: Boolean = false) {
        if (!state.signedIn || state.freeRoomsLoading) return
        if (!force && allRooms.isNotEmpty()) return
        val ticket = epoch.current()
        val date = state.freeRoomDate
        val keepBuilding = state.selectedBuildingId
        state = state.copy(freeRoomsLoading = true, freeRoomsError = null)
        worker.execute {
            try {
                val active = requireSession(ticket)
                // 只拉一次全量教室清单，用于构建校区/教学楼；具体节次占用按楼栋再查
                allRooms = SchoolApi(active).roomCatalog(date.toString())
                matrixRooms = emptyList()
                publish(ticket) { ui ->
                    applyRoomSelection(ui.copy(freeRoomsLoading = false, freeRoomsError = null), date)
                }
                if (keepBuilding.isNotBlank()) {
                    loadMatrix(ticket, active, date, keepBuilding)
                }
            } catch (e: Exception) {
                val message = if (e is SchoolFailure) e.message ?: "空教室查询失败。"
                    else "暂时无法获取空教室，请稍后重试。"
                publish(ticket) { it.copy(freeRoomsLoading = false, freeRoomsError = message) }
            }
        }
    }

    fun selectCampus(campusId: String) {
        matrixRooms = emptyList()
        state = applyRoomSelection(
            state.copy(selectedCampusId = campusId, selectedBuildingId = ""),
            state.freeRoomDate,
        )
    }

    fun selectBuilding(buildingId: String) {
        val date = state.freeRoomDate
        if (buildingId.isBlank()) {
            matrixRooms = emptyList()
            state = applyRoomSelection(state.copy(selectedBuildingId = ""), date)
            return
        }
        state = applyRoomSelection(state.copy(selectedBuildingId = buildingId), date)
        val ticket = epoch.current()
        state = state.copy(freeRoomsLoading = true, freeRoomsError = null)
        worker.execute {
            try {
                val active = requireSession(ticket)
                loadMatrix(ticket, active, date, buildingId)
            } catch (e: Exception) {
                val message = if (e is SchoolFailure) e.message ?: "空教室查询失败。"
                    else "暂时无法获取空教室，请稍后重试。"
                publish(ticket) { it.copy(freeRoomsLoading = false, freeRoomsError = message) }
            }
        }
    }

    fun selectFreeRoomDate(date: LocalDate) {
        matrixRooms = emptyList()
        state = state.copy(freeRoomDate = date)
        loadCampusAndRooms(force = true)
    }

    /** 查询某栋楼当天 1—12 节的占用（逐节查询后合并）。 */
    private fun loadMatrix(ticket: Long, active: CtguSession, date: LocalDate, buildingId: String) {
        val parts = buildingId.split("|", limit = 2)
        val campusId = parts.getOrNull(0).orEmpty()
        val roomBuildingId = parts.getOrNull(1).orEmpty()
        try {
            matrixRooms = SchoolApi(active).roomMatrix(date.toString(), campusId, roomBuildingId)
            publish(ticket) { applyRoomSelection(it.copy(freeRoomsLoading = false, freeRoomsError = null), date) }
        } catch (e: Exception) {
            val message = if (e is SchoolFailure) e.message ?: "教室占用查询失败。"
                else "暂时无法获取教室占用，请稍后重试。"
            publish(ticket) { it.copy(freeRoomsLoading = false, freeRoomsError = message) }
        }
    }

    /** 依据教室清单与当前楼栋的占用数据，重算校区/教学楼选项与占用表。 */
    private fun applyRoomSelection(ui: SchoolUiState, date: LocalDate): SchoolUiState {
        if (allRooms.isEmpty()) {
            return ui.copy(
                campuses = emptyList(),
                buildingOccupancy = BuildingOccupancyDay(date.toString(), 12, emptyList()),
            )
        }

        fun buildingId(campusId: String, roomBuildingId: String) = "$campusId|$roomBuildingId"

        val campusIds = allRooms.map { it.campusId to it.campusName }.distinctBy { it.first }
            .sortedBy { it.second }
        val campuses = buildList {
            add(
                CampusItem(
                    id = "",
                    name = "全部校区",
                    buildings = allRooms
                        .map { BuildingItem(buildingId(it.campusId, it.buildingId), it.buildingName, it.campusName) }
                        .distinctBy { it.id }
                        .sortedWith(compareBy({ b -> b.name }, { b -> b.id })),
                )
            )
            campusIds.forEach { (id, name) ->
                add(
                    CampusItem(
                        id = id,
                        name = name,
                        buildings = allRooms.filter { it.campusId == id }
                            .map { BuildingItem(buildingId(it.campusId, it.buildingId), it.buildingName, it.campusName) }
                            .distinctBy { it.id }
                            .sortedBy { it.name },
                    )
                )
            }
        }

        val campus = campuses.firstOrNull { it.id == ui.selectedCampusId } ?: campuses.first()
        val selected = campus.buildings.firstOrNull { it.id == ui.selectedBuildingId }
        val rooms = if (selected == null) emptyList() else {
            val parts = selected.id.split("|", limit = 2)
            val campusId = parts.getOrNull(0).orEmpty()
            val roomBuildingId = parts.getOrNull(1).orEmpty()
            matrixRooms.filter { it.campusId == campusId && it.buildingId == roomBuildingId }
                .map { room ->
                    ClassroomOccupancy(
                        roomName = room.roomName,
                        campusName = room.campusName,
                        buildingName = room.buildingName,
                        floor = "",
                        roomCapacity = room.capacity,
                        roomType = room.type,
                        // occupyUnits: true = 有课；空闲节次为 false
                        occupyUnits = (1..12).map { section -> section !in room.freeSections },
                    )
                }
                .sortedBy { it.roomName }
        }

        return ui.copy(
            campuses = campuses,
            selectedCampusId = campus.id,
            selectedBuildingId = selected?.id ?: "",
            buildingOccupancy = if (selected == null) null else
                BuildingOccupancyDay(date.toString(), 12, rooms),
        )
    }

    fun loadExamTasks(force: Boolean = false) {
        if (!state.signedIn || state.examsLoading) return
        if (!force && state.examsLoaded) return
        val ticket = epoch.current()
        val term = state.stored?.download?.semester ?: currentTermChoice()?.semester
        if (term == null) {
            state = state.copy(examsError = "请先同步课表，确定学期后再查考试。")
            return
        }
        state = state.copy(examsLoading = true, examsError = null)
        worker.execute {
            try {
                val active = requireSession(ticket)
                val tasks = SchoolApi(active).exams(term)
                publish(ticket) { it.copy(examTasks = tasks, examsLoaded = true, examsLoading = false, examsError = null) }
            } catch (e: Exception) {
                val message = if (e is SchoolFailure) e.message ?: "考试安排查询失败。"
                    else "暂时无法获取考试安排，请稍后重试。"
                publish(ticket) { it.copy(examsLoading = false, examsError = message) }
            }
        }
    }

    // ---------------------------------------------------------------- 备份

    private fun backupTask(status: String, action: (Long, String) -> Unit) {
        if (state.busy || !state.signedIn) return
        val ticket = epoch.current()
        state = state.copy(busy = true, notice = null, status = status)
        worker.execute {
            try {
                epoch.check(ticket)
                val active = session ?: throw SchoolFailure("请先登录。")
                action(ticket, active.account)
            } catch (e: Exception) {
                publish(ticket) { it.copy(notice = if (e is SchoolFailure) e.message else
                    "无法完成文件操作，请检查文件位置和剩余空间后重试。原有课表已保留。") }
            } finally { publish(ticket) { it.copy(busy = false) } }
        }
    }

    fun exportBackup(uri: Uri) = backupTask("备份中…") { ticket, account ->
        val bytes = BackupCodec.encode(store.backup(account))
        epoch.check(ticket)
        val resolver = getApplication<Application>().contentResolver
        (resolver.openOutputStream(uri, "wt") ?: throw SchoolFailure("无法写入所选位置，请换一个位置重试。"))
            .use { it.write(bytes); it.flush() }
        publish(ticket) { it.copy(notice = "备份已保存。") }
    }

    fun previewBackup(uri: Uri) {
        if (state.busy) return
        pendingBackup = null
        state = state.copy(backupPreview = null)
        backupTask("正在读取备份…") { ticket, account ->
            val resolver = getApplication<Application>().contentResolver
            val backup = (resolver.openInputStream(uri) ?: throw SchoolFailure("无法打开这份文件，请重新选择。"))
                .use(BackupCodec::decode)
            val staging = Room.inMemoryDatabaseBuilder(getApplication(), TimetableDatabase::class.java).build()
            val summary = try {
                LocalTimetableStore(staging.timetable()).restore(account, backup)
            } finally { staging.close() }
            main.post {
                if (epoch.current() == ticket) {
                    pendingBackup = backup
                    state = state.copy(backupPreview = summary)
                }
            }
        }
    }

    fun cancelRestore() {
        if (state.busy) return
        pendingBackup = null
        state = state.copy(backupPreview = null)
    }

    fun restoreBackup() {
        if (state.busy) return
        val backup = pendingBackup ?: return
        pendingBackup = null
        state = state.copy(backupPreview = null)
        backupTask("恢复中…") { ticket, account ->
            epoch.commit(ticket) { store.restore(account, backup) }
            val current = store.load()!!
            val choices = store.semesters()
            val key = store.currentKey()
            WeeklySync.attempt(getApplication())
            WeeklySync.schedule(getApplication(), current.successfulAt, ExistingWorkPolicy.REPLACE)
            publish(ticket) { it.copy(stored = current, preview = current.week(initialWeek(current.download.semester)),
                semesters = mergeChoices(choices, it.semesters), currentKey = key,
                currentSuccessfulAt = current.successfulAt, storageProblem = false,
                notice = "课表已恢复。", status = "已恢复") }
        }
    }

    // ---------------------------------------------------------------- 内部

    private fun requireSession(ticket: Long): CtguSession {
        epoch.check(ticket)
        val stored = session ?: vault.load() ?: throw SchoolFailure("请先登录教务。")
        // Cookie 会随网页浏览不断增补（例如 WAF 的 _WEU），每次请求前都以 WebView 里的最新值为准。
        val liveCookie = runCatching {
            android.webkit.CookieManager.getInstance().getCookie(CTGU_COOKIE_URL)
        }.getOrNull()
        return if (!liveCookie.isNullOrBlank() && liveCookie.contains("JSESSIONID")) {
            CtguSession(liveCookie, stored.account)
        } else {
            stored
        }
    }

    private fun approve(ticket: Long, failure: String?) {
        publish(ticket) { it.copy(busy = false) }
        if (epoch.current() == ticket) {
            main.post { if (epoch.current() == ticket) WeeklySync.result(getApplication(), failure) }
        }
    }

    private fun handleFailure(ticket: Long, e: Exception) {
        android.util.Log.w("CTGU", "failure ${e.javaClass.simpleName}: ${e.message}")
        if (e is SchoolSessionExpired) {
            session = null
            runCatching { vault.clear() }
            publish(ticket) { it.copy(busy = false, signedIn = false, vaultProblem = false,
                status = "登录已失效，请重新登录教务。", error = "登录已失效，请重新登录。") }
            return
        }
        val message = if (e is SchoolFailure) e.message ?: "操作失败，请重试。"
            else "本次操作未完成，请重试。原有课表已保留。"
        approve(ticket, message)
        val needsWarmup = message.contains("403")
        publish(ticket) {
            it.copy(busy = false, error = message, status = "本次操作失败，本地课表保留。",
                warmupTick = if (needsWarmup) it.warmupTick + 1 else it.warmupTick)
        }
    }

    private fun buildTermChoices(): List<SemesterChoice> {
        val saved = runCatching { store.semesters() }.getOrDefault(emptyList())
        val savedByKey = saved.associateBy { it.key }
        val now = LocalDate.now(SHANGHAI)
        val startYear = if (now.monthValue >= 8) now.year else now.year - 1
        val result = mutableListOf<SemesterChoice>()
        for (year in startYear downTo startYear - 2) {
            for (term in intArrayOf(1, 2)) {
                val id = "$year-${year + 1}-$term"
                val key = semesterKey(SchoolApi.BUSINESS_ID, id)
                result.add(savedByKey[key] ?: SemesterChoice(
                    BusinessType(SchoolApi.BUSINESS_ID, SchoolApi.BUSINESS_NAME),
                    CtguProtocol.semesterOf(id, CtguProtocol.defaultTermStart(id)),
                    false,
                ))
            }
        }
        return result
    }

    private fun currentTermChoice(): SemesterChoice? {
        val now = LocalDate.now(SHANGHAI)
        val guessed = if (now.monthValue >= 8) "${now.year}-${now.year + 1}-1" else "${now.year - 1}-${now.year}-2"
        val id = schoolTermId ?: guessed
        return buildTermChoices().firstOrNull { it.semester.id == id }
            ?: SemesterChoice(
                BusinessType(SchoolApi.BUSINESS_ID, SchoolApi.BUSINESS_NAME),
                CtguProtocol.semesterOf(id, CtguProtocol.defaultTermStart(id)),
                false,
            )
    }

    private fun suggestedWeek(): Int {
        val stored = state.stored ?: return 1
        return stored.download.semester.weekAt(LocalDate.now(SHANGHAI))?.coerceIn(1, stored.download.semester.weekCount) ?: 1
    }

    private fun initialWeek(semester: Semester): Int =
        semester.weekAt(LocalDate.now(SHANGHAI)) ?: if (LocalDate.now(SHANGHAI) < semester.start) 1 else semester.weekCount

    private fun mergeChoices(remote: List<SemesterChoice>, local: List<SemesterChoice>) =
        (remote + local).associateBy { it.key }.values.sortedByDescending { it.semester.start }

    private fun publish(ticket: Long, update: (SchoolUiState) -> SchoolUiState) {
        main.post { if (epoch.current() == ticket) state = update(state) }
    }

    private fun refreshBackgroundResult() {
        if (state.busy || state.syncReview != null) return
        val result = schedulePrefs.getLong("result", 0)
        if (result <= observedResult) return
        observedResult = result
        val error = schedulePrefs.getString("error", null)
        val ticket = epoch.current()
        val viewed = state.stored?.takeIf { !state.viewingCurrent }?.download
        worker.execute {
            try {
                val current = store.load()
                val local = viewed?.let { store.load(semesterKey(it.business.id, it.semester.id)) } ?: current
                val choices = store.semesters()
                val currentKey = store.currentKey()
                session = vault.load()
                val signedIn = session != null
                publish(ticket) { ui ->
                    val week = if (ui.preview?.semester == local?.download?.semester)
                        ui.preview?.week ?: 1 else local?.let { initialWeek(it.download.semester) } ?: 1
                    ui.copy(stored = local, preview = local?.week(week), signedIn = signedIn,
                        currentKey = currentKey, currentSuccessfulAt = current?.successfulAt,
                        semesters = mergeChoices(ui.semesters, choices), syncNotice = result to error)
                }
            } catch (_: Exception) {
                publish(ticket) { it.copy(syncNotice = result to "本地课表读取失败，请重新打开应用。") }
            }
        }
    }

    override fun onCleared() {
        schedulePrefs.unregisterOnSharedPreferenceChangeListener(resultListener)
        epoch.invalidate()
    }

    companion object {
        // 单账号应用：账号标签只用于本机数据归属，不参与网络请求。
        const val ACCOUNT_LABEL = "三峡大学"
    }
}
