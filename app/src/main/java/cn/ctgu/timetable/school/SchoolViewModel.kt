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
    val warmupUrl: String? = null,
    /** 用户点「重新登录」后，登录页自动打开教务网页，省一步点击。 */
    val openLoginWeb: Boolean = false,
    /** 已登录态下的原地轻登录弹窗：保留课表、成绩、考试和空教室页面状态，不退出当前页。 */
    val openRefreshLogin: Boolean = false,
    /** 静默续期失败、需要用户手动重新登录时置位，便于在首页或工具页直接展示入口。 */
    val sessionNeedsRelogin: Boolean = false,
    /** 可选：本机加密保存密码，自动填充学校登录页。 */
    val autoLogin: Boolean = false,
    val credentialsSaved: Boolean = false,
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
    // 凭据的保存/删除用独立的 epoch：relogin 不能取消排队中的「删除保存的密码」
    private val credentialEpoch = SessionEpoch()
    private val vault = LoginVault(application)
    private val credentials = CredentialVault(application)
    private val autoLoginPrefs = application.getSharedPreferences("auto_login", Application.MODE_PRIVATE)
    private val store = LocalTimetableStore(TimetableDatabase.get(application).timetable())
    // Only the worker accesses the cookie. UI state never contains it.
    @Volatile private var session: CtguSession? = null
    // 隐藏预热 WebView 状态（generation 与页面 URL/错误原子更新）
    private val warmup = WarmupTracker()
    // 静默续期 / 模块预热重试进行中：外部（onResume / 10 分钟保活）不要重建 WebView
    @Volatile private var renewing = false
    @Volatile private var warmingUp = false
    private var schoolTermId: String? = null
    private var allRooms: List<FreeRoom> = emptyList()
    private var matrixRooms: List<FreeRoom> = emptyList()
    // 空教室查询的请求序号：快速切日期/楼栋时只应用最后一次查询的结果
    private var roomRequestSeq = 0
    private var pendingBackup: TimetableBackup? = null
    private enum class RetryTarget { SYNC, GRADES, EXAMS, ROOMS }
    private val pendingRetryTargets = java.util.Collections.synchronizedSet(linkedSetOf<RetryTarget>())
    private val schedulePrefs = WeeklySync.prefs(application)
    private var observedResult = schedulePrefs.getLong("seen", 0)
    private val resultListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "result") main.post { refreshBackgroundResult() }
    }
    // 后台任务结束时不会改变 UI 状态，用它过几秒再检查一次自动同步
    private val autoSyncRetry = Runnable { checkAutomaticSync() }

    init {
        schedulePrefs.registerOnSharedPreferenceChangeListener(resultListener)
        worker.execute {
            // 上次「退出登录」如果在清理中途被系统杀掉，这里补完
            if (autoLoginPrefs.getBoolean("logout_pending", false)) {
                val credentialsCleared = runCatching { credentials.clear() }.isSuccess
                val vaultCleared = runCatching { vault.clear() }.isSuccess
                runCatching { clearCtguCookies(clearSso = true) }
                autoLoginPrefs.edit().putBoolean("enabled", false).apply()
                if (credentialsCleared && vaultCleared) {
                    autoLoginPrefs.edit().putBoolean("logout_pending", false).commit()
                }
            }
            var local: StoredSemester? = null
            var storageProblem = false
            var vaultProblem = false
            val errors = mutableListOf<String>()
            try { local = store.load() } catch (_: Exception) {
                storageProblem = true
                errors.add("本地课表读取失败，未清空或覆盖数据。")
            }
            local?.let {
                runCatching { cn.ctgu.timetable.CourseReminders.scheduleAll(getApplication(), it.effectiveCourses) }
            }
            try { session = vault.load() } catch (_: Exception) {
                vaultProblem = true
                errors.add("无法读取保存的登录信息，请重新登录。")
            }
            val signedIn = session != null
            val savedCredentials = runCatching { credentials.load() }.getOrNull()
            val autoLoginEnabled = autoLoginPrefs.getBoolean("enabled", false) && savedCredentials != null
            val restored = local
            val choices = if (!storageProblem) buildTermChoices() else emptyList()
            val currentKey = if (!storageProblem) store.currentKey() else null
            if (signedIn && restored != null) WeeklySync.schedule(application, restored.successfulAt)
            publish(0) { it.copy(initialized = true, busy = false, signedIn = signedIn, stored = restored,
                storageProblem = storageProblem, vaultProblem = vaultProblem,
                autoLogin = autoLoginEnabled, credentialsSaved = savedCredentials != null,
                semesters = choices, currentKey = currentKey, currentSuccessfulAt = restored?.successfulAt,
                preview = restored?.week(initialWeek(restored.download.semester)),
                error = errors.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                status = when {
                    restored != null -> "已打开本地课表，可离线切换周次。"
                    signedIn -> "已登录教务，点击同步本学期课表。"
                    else -> "登录三峡大学教务后可同步课表。"
                }) }
            // 冷启动时 MainActivity.onResume 先于异步初始化触发，signedIn 尚未就绪；
            // 读取完成并确认已登录后补一次静默预热，及时刷新 WAF 与 CAS 会话。
            if (signedIn && !storageProblem) {
                main.post { if (epoch.current() == 0L) warmupSession() }
            }
        }
    }

    // ---------------------------------------------------------------- 登录

    /** 内置网页登录成功后调用：只保存 Cookie，不接触密码。 */
    fun completeLogin(cookie: String) {
        if (state.busy || state.storageProblem) return
        val manager = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull()
        val combined = mergeCookieStrings(cookie, SessionKeepAlive.readLiveJwxtCookie(manager))
            .ifBlank { cookie }
        val fresh = CtguSession(combined, ACCOUNT_LABEL)
        val ticket = epoch.current()
        state = state.copy(busy = true, error = null, sessionNeedsRelogin = false, openRefreshLogin = false, status = "登录成功，正在读取学期…")
        worker.execute {
            try {
                // 不再用探测请求决定是否登录：刚登录时 WAF Cookie 可能还没就绪，
                // 先保存会话进入主界面，同步失败会在主界面提示并自动重新预热。
                val probe = api(ticket, fresh)
                schoolTermId = runCatching { probe.currentTermId() }.getOrNull()
                val committed = session?.takeIf { it.account == fresh.account } ?: fresh
                epoch.commit(ticket) {
                    vault.save(committed)
                    session = committed
                }
                val existing = runCatching { store.load() }.getOrNull()
                val rolledOver = existing != null && schoolTermId != null &&
                    existing.download.semester.id != schoolTermId
                if (existing == null || rolledOver) {
                    // 首次登录：还不知道校历，先让用户填写当前教学周，再同步。
                    val choice = currentTermChoice()
                    publish(ticket) {
                        it.copy(busy = false, signedIn = true, vaultProblem = false, sessionNeedsRelogin = false,
                            semesters = buildTermChoices(),
                            termPrompt = choice?.let { c -> TermStartPrompt(c, suggestedWeek(c.semester)) },
                            status = "请填写当前教学周以完成首次同步。")
                    }
                } else {
                    publish(ticket) { it.copy(signedIn = true, vaultProblem = false, sessionNeedsRelogin = false, semesters = buildTermChoices()) }
                    syncCurrentTerm(ticket, committed, automatic = false, promptIfUnknown = false)
                }
                // 重新登录后让预热页换一个与当前代号一致的新实例，
                // 避免退出登录时被丢弃的 tick 让新 WebView 的回调一直被忽略。
                main.post {
                    if (epoch.current() == ticket) {
                        SessionKeepAlive.schedule(getApplication())
                        warmupSession()
                    }
                }
            } catch (e: Exception) {
                publish(ticket) { it.copy(busy = false, error = if (e is SchoolFailure) e.message else "登录后读取失败，请重试。") }
            }
        }
    }

    /**
     * 已登录状态下完成页内轻登录：更新本地会话凭证并自动重试先前因过期中断的加载/同步，
     * 全程不清除已打开的课表、成绩或空教室页面状态。
     */
    fun completeRefreshLogin(cookie: String) {
        if (!state.signedIn || state.storageProblem) {
            completeLogin(cookie)
            return
        }
        val manager = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull()
        val combined = mergeCookieStrings(cookie, SessionKeepAlive.readLiveJwxtCookie(manager))
            .ifBlank { cookie }
        val ticket = epoch.current()
        state = state.copy(openRefreshLogin = false, sessionNeedsRelogin = false, error = null, status = "正在更新登录状态…")
        worker.execute {
            try {
                val account = session?.account ?: runCatching { vault.load()?.account }.getOrNull() ?: ACCOUNT_LABEL
                val fresh = CtguSession(combined, account)
                epoch.commit(ticket) {
                    vault.save(fresh)
                    session = fresh
                }
                val term = runCatching { api(ticket, fresh).currentTermId() }.getOrNull()
                if (term != null) schoolTermId = term
                val retries = synchronized(pendingRetryTargets) {
                    pendingRetryTargets.toList().also { pendingRetryTargets.clear() }
                }
                publish(ticket) { ui ->
                    ui.copy(
                        openRefreshLogin = false,
                        sessionNeedsRelogin = false,
                        error = null,
                        gradesError = null,
                        examsError = null,
                        freeRoomsError = null,
                        status = "教务登录已更新。",
                    )
                }
                main.post {
                    if (epoch.current() == ticket) {
                        SessionKeepAlive.schedule(getApplication())
                        warmupSession()
                        if (RetryTarget.SYNC in retries) readCurrent(automatic = false)
                        if (RetryTarget.GRADES in retries) loadGrades(force = true)
                        if (RetryTarget.EXAMS in retries) loadExamTasks(force = true)
                        if (RetryTarget.ROOMS in retries) loadCampusAndRooms(force = true)
                    }
                }
            } catch (e: Exception) {
                val message = if (e is SchoolFailure) e.message else "登录状态更新失败，请重试。"
                publish(ticket) {
                    it.copy(
                        openRefreshLogin = false,
                        error = message,
                        // 工作区没有 error 横幅，用提示弹窗把失败原因告诉用户
                        notice = message,
                    )
                }
            }
        }
    }

    fun dismissRefreshLogin() {
        pendingRetryTargets.clear()
        if (state.openRefreshLogin) state = state.copy(openRefreshLogin = false)
    }

    /**
     * 会话失效后重新登录：
     * 已进入主界面且本地账本正常时，仅清理过期 jwxt Cookie 并在原地弹出轻登录窗口
     * （保留 CAS SSO 以便免密/自动填充回跳，也不清本地课表与已加载页签）；
     * 未登录或本地凭证异常时才回退到登录页。
     */
    fun relogin() {
        if (state.signedIn && !state.vaultProblem && !state.storageProblem) {
            if (state.openRefreshLogin) return
            val ticket = epoch.current()
            worker.execute {
                runCatching { clearCtguCookies(clearSso = false) }
                publish(ticket) {
                    if (!it.signedIn || it.vaultProblem || it.storageProblem) it
                    else it.copy(openRefreshLogin = true, error = null)
                }
            }
            return
        }
        logoutInternal(clearCredentials = false, openWebAfter = true)
    }

    fun consumeOpenLoginWeb() {
        if (state.openLoginWeb) state = state.copy(openLoginWeb = false)
    }

    /** 用户主动退出：同时删除本机保存的自动登录密码。 */
    fun logout() {
        logoutInternal(clearCredentials = true)
    }

    /**
     * 保存自动登录凭据（学号 + 密码），用 Android Keystore 加密后写在本机。
     * 密码不会进入 UI 状态、不会写日志、不会上传。
     */
    fun saveCredentials(username: String, password: String, done: (String?) -> Unit) {
        val user = username.trim()
        if (user.isBlank() || password.isBlank()) {
            done("学号和密码都不能为空。")
            return
        }
        val ticket = epoch.current()
        val credTicket = credentialEpoch.current()
        worker.execute {
            try {
                // 和「退出当前账号」串行化：退出后不会再被排队中的保存写回来
                credentialEpoch.commit(credTicket) {
                    credentials.save(user, password)
                    autoLoginPrefs.edit().putBoolean("enabled", true).apply()
                }
                publish(ticket) { it.copy(autoLogin = true, credentialsSaved = true) }
                main.post { done(null) }
            } catch (_: Exception) {
                main.post { done("保存失败，请重试。") }
            }
        }
    }

    fun setAutoLogin(enabled: Boolean) {
        if (enabled && !state.credentialsSaved) {
            state = state.copy(notice = "请先保存学号和密码。")
            return
        }
        autoLoginPrefs.edit().putBoolean("enabled", enabled).apply()
        state = state.copy(autoLogin = enabled)
    }

    fun clearCredentials() {
        val ticket = epoch.current()
        val credTicket = credentialEpoch.current()
        worker.execute {
            runCatching {
                credentialEpoch.commit(credTicket) {
                    credentials.clear()
                    autoLoginPrefs.edit().putBoolean("enabled", false).apply()
                }
            }
            publish(ticket) { it.copy(autoLogin = false, credentialsSaved = false, notice = "已删除保存的密码。") }
        }
    }

    /** 把保存的学号密码填进学校登录页；密码只在内存里短暂经过，不写日志。 */
    fun autoFillLogin(silent: Boolean = false, onScript: (String) -> Unit) {
        if (!state.autoLogin) return
        worker.execute {
            val saved = runCatching { credentials.load() }.getOrNull() ?: return@execute
            val script = if (silent) {
                buildSilentAutoFillScript(saved.first, saved.second)
            } else {
                buildAutoFillScript(saved.first, saved.second)
            }
            main.post { onScript(script) }
        }
    }

    private fun logoutInternal(clearCredentials: Boolean, openWebAfter: Boolean = false) {
        pendingBackup = null
        pendingRetryTargets.clear()
        WeeklySync.cancel(getApplication())
        if (clearCredentials) SessionKeepAlive.cancel(getApplication())
        val ticket = epoch.invalidate()
        // 先在主线程清掉内存会话和加密 Cookie：清理若排在长网络任务后面，
        // 进程被杀时会把登录态留在本机。
        session = null
        if (clearCredentials) {
            // 两阶段退出：先落一个标记，进程在清理中途被杀时，下次启动会把凭据补清
            credentialEpoch.invalidate()
            autoLoginPrefs.edit().putBoolean("logout_pending", true).commit()
            runCatching { credentials.clear() }
            autoLoginPrefs.edit().putBoolean("enabled", false).apply()
        }
        val firstClear = runCatching { vault.clear() }.isSuccess
        state = state.copy(
            busy = true, signedIn = false,
            status = if (openWebAfter) "正在准备登录…" else "正在退出登录…",
            error = null, syncNotice = null, sessionNeedsRelogin = false, openRefreshLogin = false,
            businesses = emptyList(), backupPreview = null, syncReview = null, termPrompt = null,
            gradeReport = null, gradesLoading = false, gradesError = null,
            campuses = emptyList(), selectedCampusId = "", selectedBuildingId = "",
            buildingOccupancy = null, freeRoomsLoading = false, freeRoomsError = null,
            examTasks = emptyList(), examsLoaded = false, examsLoading = false, examsError = null,
            autoLogin = if (clearCredentials) false else state.autoLogin,
            credentialsSaved = if (clearCredentials) false else state.credentialsSaved,
            openLoginWeb = false,
        )
        worker.execute {
            try {
                if (!firstClear) vault.clear()
                // 只清教务站的 Cookie，保留雨课堂等其他站点的登录态；
                // 主动退出时连 SSO 一起清，relogin 时保留 SSO 以便自动回填
                clearCtguCookies(clearSso = clearCredentials)
                if (clearCredentials) {
                    autoLoginPrefs.edit().putBoolean("logout_pending", false).commit()
                }
                allRooms = emptyList()
                matrixRooms = emptyList()
                publish(ticket) {
                    it.copy(
                        busy = false,
                        vaultProblem = false,
                        openLoginWeb = openWebAfter && !clearCredentials,
                        status = if (openWebAfter) "请完成教务登录。" else "已退出登录，本地课表保留。",
                    )
                }
            } catch (_: Exception) {
                publish(ticket) {
                    it.copy(
                        busy = false,
                        vaultProblem = true,
                        openLoginWeb = openWebAfter && !clearCredentials,
                        error = if (openWebAfter) null else "退出未完成，请再试一次。",
                    )
                }
            }
        }
    }

    /**
     * 清教务 Cookie。clearSso=true 时连学校统一认证（ids.ctgu.edu.cn）的
     * TGC 一起清掉，用于「退出当前账号」；relogin 时保留 SSO，才能自动回填。
     * 同时覆盖 /jwapp、/jwapp/、/authserver、/authserver/ 等不同 Path。
     */
    private fun clearCtguCookies(clearSso: Boolean) {
        val manager = android.webkit.CookieManager.getInstance()
        fun expire(url: String, paths: List<String>) {
            val cookie = runCatching { manager.getCookie(url) }.getOrNull().orEmpty()
            cookie.split(";").map { it.trim().substringBefore("=") }.filter { it.isNotBlank() }
                .forEach { name ->
                    paths.forEach { path ->
                        manager.setCookie(url, "$name=; Max-Age=0; Path=$path")
                    }
                }
        }
        listOf("http://jwxt.ctgu.edu.cn/jwapp/", "http://jwxt.ctgu.edu.cn/").forEach { url ->
            expire(url, listOf("/", "/jwapp", "/jwapp/"))
        }
        if (clearSso) {
            listOf("https://ids.ctgu.edu.cn/", "https://ids.ctgu.edu.cn/authserver/").forEach { url ->
                expire(url, listOf("/", "/authserver", "/authserver/"))
            }
        }
        manager.flush()
    }

    // ---------------------------------------------------------------- 学期

    fun loadSemesters() {
        if (state.busy || state.storageProblem) return
        val ticket = epoch.current()
        // buildTermChoices 会查询 Room，必须在工作线程执行，否则主线程异常会被 runCatching 吞掉，
        // 导致已保存学期全部被当成「未保存」重建。
        worker.execute {
            val choices = buildTermChoices()
            publish(ticket) {
                it.copy(semesters = choices, notice = if (choices.isEmpty()) "暂时无法确定学期列表。" else null)
            }
        }
    }

    fun selectSemester(choice: SemesterChoice) {
        if (state.busy || state.storageProblem) return
        val ticket = epoch.current()
        state = state.copy(busy = true, notice = null)
        worker.execute {
            // Room 不允许主线程查询，已保存学期的读取放到工作线程
            val local = runCatching { store.load(choice.key) }.getOrNull()
            if (local == null) {
                // 新学期的开始日期未知，先问用户现在第几周
                val guess = suggestedWeek(choice.semester)
                publish(ticket) {
                    it.copy(busy = false, termPrompt = TermStartPrompt(choice, guess))
                }
                return@execute
            }
            val choices = runCatching { store.semesters() }.getOrDefault(emptyList())
            publish(ticket) {
                val week = if (choice.key == it.currentKey) initialWeek(local.download.semester) else 1
                it.copy(stored = local, preview = local.week(week), semesters = mergeChoices(choices, it.semesters),
                    status = "已切换学期", busy = false,
                    examTasks = emptyList(), examsLoaded = false, examsLoading = false, examsError = null)
            }
        }
    }

    /** 已同步过的学期也能重新校准：用新的「当前第几周」覆盖原来的开学日期并重新同步。 */
    fun recalibrateCurrentTerm() {
        if (state.busy || state.storageProblem) return
        val displayed = state.stored ?: run {
            state = state.copy(notice = "请先同步一次课表。")
            return
        }
        val ticket = epoch.current()
        state = state.copy(busy = true)
        worker.execute {
            // 重新校准应该作用在数据库里的当前学期，而不是用户正在浏览的旧学期
            val key = store.currentKey()
            val current = key?.let { runCatching { store.load(it) }.getOrNull() } ?: displayed
            publish(ticket) {
                val week = current.download.semester.weekAt(LocalDate.now(SHANGHAI))?.coerceIn(1, 25) ?: 1
                it.copy(busy = false, termPrompt = TermStartPrompt(
                    SemesterChoice(current.download.business, current.download.semester, true), week))
            }
        }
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
                val download = retryAfterWarmup(ticket, CTGU_WARMUP_URL) { api(ticket, it).semester(term) }
                commitDownload(ticket, active, download, setCurrent = true)
            } catch (e: Exception) {
                handleFailure(ticket, e, RetryTarget.SYNC)
            }
        }
    }

    /** 返回是否真的完成了一次同步；只弹出「确定教学周」等提示时返回 false。 */
    private fun syncCurrentTerm(ticket: Long, active: CtguSession, automatic: Boolean, promptIfUnknown: Boolean): Boolean {
        val current = runCatching { store.load() }.getOrNull()
        if (current == null && promptIfUnknown) {
            // 没有本地课表时不能瞎猜开学日，先让用户填写当前教学周
            val choice = currentTermChoice()
            if (choice == null) {
                publish(ticket) { it.copy(busy = false, status = "请选择要同步的学期。") }
                return false
            }
            publish(ticket) {
                it.copy(busy = false, termPrompt = TermStartPrompt(choice, suggestedWeek(choice.semester)),
                    status = "请填写当前教学周以完成首次同步。")
            }
            return false
        }
        val term = current?.download?.semester ?: currentTermChoice()?.semester
        if (term == null) {
            publish(ticket) { it.copy(busy = false, status = "请选择要同步的学期。") }
            return false
        }
        publish(ticket) { it.copy(status = "正在同步课表…") }
        val download = retryAfterWarmup(ticket, CTGU_WARMUP_URL) { api(ticket, it).semester(term) }
        return commitDownload(ticket, active, download, setCurrent = true, preserveViewed = automatic)
    }

    /** 返回是否已经写入本地课表；需要用户核对调课时返回 false。 */
    private fun commitDownload(
        ticket: Long,
        active: CtguSession,
        download: SemesterDownload,
        setCurrent: Boolean,
        preserveViewed: Boolean = false,
    ): Boolean {
        val review = store.previewSync(active.account, download)
        if (review != null) {
            publish(ticket) { it.copy(syncReview = review, busy = false, status = "请核对调课安排") }
            return false
        }
        val stored = epoch.commit(ticket) {
            store.save(active.account, download, System.currentTimeMillis(), current = setCurrent)
        }
        val choices = store.semesters()
        val currentKey = store.currentKey()
        WeeklySync.schedule(getApplication(), stored.successfulAt, ExistingWorkPolicy.REPLACE)
        publish(ticket) { current ->
            // 自动同步当前学期时，如果用户正在浏览旧学期，不要把视图强行拉回当前学期
            val keepViewed = preserveViewed && current.stored != null && !current.viewingCurrent
            val week = if (current.preview?.semester == download.semester) current.preview.week
            else initialWeek(download.semester)
            current.copy(
                stored = if (keepViewed) current.stored else stored,
                preview = if (keepViewed) current.preview else stored.week(week),
                currentKey = currentKey,
                currentSuccessfulAt = stored.successfulAt, semesters = mergeChoices(choices, current.semesters),
                businesses = listOf(download.business), busy = false,
                examTasks = if (keepViewed) current.examTasks else emptyList(),
                examsLoaded = if (keepViewed) current.examsLoaded else false,
                examsLoading = false,
                examsError = if (keepViewed) current.examsError else null,
                status = "同步成功 · ${download.semester.weekCount} 周，共 ${stored.effectiveCourses.size} 次课。")
        }
        return true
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
                // 学期探测也走静默续期：否则换学期当天会话过期时，会把旧学期当成当前学期同步
                val liveTerm = try {
                    retryAfterWarmup(ticket, CTGU_WARMUP_URL) { api(ticket, it).currentTermIdStrict() }
                } catch (e: SchoolSessionExpired) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                schoolTermId = liveTerm ?: schoolTermId
                if (stored != null && liveTerm != null && stored.download.semester.id != liveTerm) {
                    publish(ticket) {
                        it.copy(busy = false,
                            notice = "学校已切换到新学期（${CtguProtocol.termLabel(liveTerm)}），" +
                                "请在 设置 → 学期切换 里同步新学期。")
                    }
                    return@execute
                }
                val synced = syncCurrentTerm(ticket, active, automatic = automatic, promptIfUnknown = !automatic)
                // 只弹出了「确定教学周」或调课核对页时还没有真正同步，不能写成功结果
                if (synced) approve(ticket, null)
            } catch (e: Exception) {
                handleFailure(ticket, e, RetryTarget.SYNC)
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
                runCatching { cn.ctgu.timetable.CourseReminders.scheduleAll(getApplication(), result.effectiveCourses) }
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

    /** 重新加载隐藏的教务模块页，刷新 WAF 的 _WEU Cookie；会话过期时也会借机静默重登。 */
    fun warmupSession(url: String = CTGU_WARMUP_URL) {
        // 续期或模块重试正在等待 WebView，这时重建会打断 CAS 回跳或切走目标模块页
        if (renewing || warmingUp) return
        if (state.signedIn && !state.storageProblem) {
            val generation = warmup.begin()
            state = state.copy(warmupTick = generation, warmupUrl = url)
        }
    }

    /**
     * 隐藏的预热 WebView 每加载完一页就回调一次（主线程）。
     * 教务在 CAS 静默重登后会换发新的 JSESSIONID，这里把最新 Cookie 收进保险箱，
     * 让后台同步和下次启动都用上有效会话。
     */
    fun onWarmupPageStarted(generation: Long, url: String?) {
        warmup.onStarted(generation, url)
    }

    fun onWarmupPageFinished(generation: Long, url: String?) {
        if (!warmup.onFinished(generation, url)) return
        // 加载失败的页面也会回调 onPageFinished，这时 Cookie 可能是残缺的，不要覆盖保险箱。
        // 普通预热没有接口验证兜底，要求同时具备 JSESSIONID 与 _WEU 才保存。
        val snap = warmup.snapshot()
        if (url != null && snap.error == null && SilentRenewal.isJwappPage(url)) {
            val ticket = epoch.current()
            worker.execute { adoptLiveCookie(ticket, requireWaf = true) }
        }
    }

    /** 预热页主文档加载失败：多半是断网，不能据此判定登录失效。 */
    fun onWarmupPageFailed(generation: Long, url: String?) {
        warmup.onFailed(generation, url)
    }

    fun checkAutomaticSync() {
        if (state.backupPreview != null || state.syncReview != null || state.termPrompt != null) return
        refreshBackgroundResult()
        if (SchoolWorkQueue.backgroundTasks.get() != 0) {
            // 后台任务结束不会触发任何 UI 状态变化，过几秒再检查一次，
            // 否则后台同步刚失败（例如会话过期）时，前台会一直停在旧课表。
            main.removeCallbacks(autoSyncRetry)
            main.postDelayed(autoSyncRetry, 4_000)
            return
        }
        if (!state.busy && state.signedIn && !state.storageProblem && !state.vaultProblem) {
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
                        currentSuccessfulAt = stored.successfulAt, notice = "同步成功", status = "同步成功",
                        examTasks = emptyList(), examsLoaded = false, examsLoading = false, examsError = null)
                }
            } catch (e: Exception) {
                handleFailure(ticket, e)
            }
        }
    }

    // ---------------------------------------------------------------- 成绩 / 考试 / 空教室

    /** 401/403 多半是 WAF 的 _WEU Cookie 过期，可以通过重新加载课表页刷新。 */
    private fun isSecurityFailure(e: Exception): Boolean {
        val message = (e as? SchoolFailure)?.message.orEmpty()
        return message.contains("安全校验") || message.contains("401") || message.contains("403")
    }

    private fun liveCookie(): String? {
        val manager = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull()
        return SessionKeepAlive.readLiveJwxtCookie(manager)
    }

    private fun api(ticket: Long, s: CtguSession): SchoolApi = SchoolApi(
        s,
        HttpSchoolTransport(s.cookie) { headers ->
            persistServerCookies(ticket, s, headers)
        },
    )

    private fun persistServerCookies(ticket: Long, base: CtguSession, setCookieHeaders: List<String>) {
        if (setCookieHeaders.isEmpty()) return
        val manager = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull()
        val current = session ?: base
        val merged = SessionKeepAlive.applyServerCookies(manager, current.cookie, setCookieHeaders)
        if (!merged.contains("JSESSIONID=") || merged == current.cookie) return
        runCatching {
            epoch.commit(ticket) {
                val fresh = CtguSession(merged, current.account)
                session = fresh
                vault.save(fresh)
            }
        }
    }

    private fun saveSessionCookie(ticket: Long, account: String, cookie: String): CtguSession? {
        if (!cookie.contains("JSESSIONID=")) return null
        val merged = mergeCookieStrings(session?.cookie, cookie)
        val current = session ?: runCatching { vault.load() }.getOrNull()
        if (current != null && merged == current.cookie) {
            publish(ticket) { if (it.sessionNeedsRelogin) it.copy(sessionNeedsRelogin = false) else it }
            return current
        }
        return try {
            // 用 epoch.commit 和「退出登录」串行化：退出后绝不会再把会话写回来
            epoch.commit(ticket) {
                val fresh = CtguSession(merged, account)
                session = fresh
                runCatching { vault.save(fresh) }
                android.util.Log.i("CTGU", "adopted refreshed session (cookieLen=${merged.length})")
                publish(ticket) { if (it.sessionNeedsRelogin) it.copy(sessionNeedsRelogin = false) else it }
                fresh
            }
        } catch (_: SchoolFailure) {
            null
        }
    }

    /**
     * 把 WebView 里最新的会话 Cookie 收进保险箱（静默重登后 JSESSIONID 会变化）。
     * ticket 必须是发起这次操作时拿到的 epoch 票，不能用执行时的当前值 ——
     * 否则「退出登录」发生在排队期间时，会把会话又写回去。
     */
    private fun adoptLiveCookie(ticket: Long, requireWaf: Boolean = false): CtguSession? {
        val current = session ?: runCatching { vault.load() }.getOrNull() ?: return null
        val live = liveCookie()
            ?.takeIf { it.contains("JSESSIONID=") && (!requireWaf || it.contains("_WEU=")) }
            ?: return null
        return saveSessionCookie(ticket, current.account, live)
    }

    /** 用候选 Cookie 真正请求一次需要登录的接口，确认会话是否可用。 */
    private fun verifySession(cookie: String): VerifyOutcome = try {
        val api = SchoolApi(CtguSession(cookie, session?.account ?: ACCOUNT_LABEL))
        if (api.verifySession()) VerifyOutcome.OK else VerifyOutcome.EXPIRED
    } catch (_: SchoolSessionExpired) {
        VerifyOutcome.EXPIRED
    } catch (_: Exception) {
        VerifyOutcome.UNREACHABLE
    }

    /**
     * 会话过期时的无感续期：
     * 1. 先尝试纯 HTTP CAS 静默回跳续签（毫秒级，不用唤醒 WebView，避免页面抖动）；
     * 2. 若 CAS 需要页面脚本或自动填充凭据，再由隐藏 WebView 打开教务模块页 / dbLogin 完成续签。
     * 只有确认既无法通过 SSO 回跳、也无法自动登录时才提示用户重新登录，绝不清空本地数据。
     */
    private fun renewSessionSilently(ticket: Long, warmupUrl: String, timeoutMs: Long = 35_000): Boolean {
        renewing = true
        return try {
            val manager = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull()
            val baseCookie = session?.cookie ?: runCatching { vault.load()?.cookie }.getOrNull()
            val account = session?.account ?: ACCOUNT_LABEL
            val ssoCookie = SessionKeepAlive.tryRefreshFromSso(
                manager = manager,
                startUrl = warmupUrl,
                existingJwxtCookie = baseCookie,
            ) ?: if (warmupUrl != CTGU_WARMUP_URL) {
                SessionKeepAlive.tryRefreshFromSso(
                    manager = manager,
                    startUrl = CTGU_WARMUP_URL,
                    existingJwxtCookie = baseCookie,
                )
            } else null

            if (!ssoCookie.isNullOrBlank() && verifySession(ssoCookie) == VerifyOutcome.OK) {
                saveSessionCookie(ticket, account, ssoCookie)
                android.util.Log.i("CTGU", "silent HTTP SSO re-login ok")
                return true
            }

            var outcome = runRenewal(ticket, warmupUrl, timeoutMs)
            if (outcome == RenewOutcome.NETWORK_ERROR) {
                // 页面根本没加载出来（断网等），保留登录态，按网络错误处理
                throw SchoolFailure("连接学校失败，请检查网络后重试。登录状态已保留。")
            }
            // 模块页不一定是 CAS 登记的回跳地址；用户点「打开教务登录」时用的是
            // dbLogin 入口，实测能自动登录。模块页没成功时用同一个入口再试一次。
            if (outcome != RenewOutcome.RENEWED && warmupUrl != CTGU_LOGIN_URL) {
                android.util.Log.i("CTGU", "retry silent re-login via login entry")
                outcome = runRenewal(ticket, CTGU_LOGIN_URL, timeoutMs)
                if (outcome == RenewOutcome.NETWORK_ERROR) {
                    throw SchoolFailure("连接学校失败，请检查网络后重试。登录状态已保留。")
                }
            }
            when (outcome) {
                RenewOutcome.RENEWED -> {
                    android.util.Log.i("CTGU", "silent re-login ok")
                    true
                }
                RenewOutcome.NEEDS_PASSWORD -> {
                    // 只有真的渲染出登录表单，才说明统一身份认证也过期了
                    android.util.Log.w("CTGU", "silent re-login needs password")
                    false
                }
                RenewOutcome.NETWORK_ERROR -> false // 上面已经抛出，不会到这里
                RenewOutcome.TIMEOUT -> {
                    // 超时没有「会话已失效」的证据，不能因此把用户登出
                    android.util.Log.w("CTGU", "silent re-login timed out")
                    throw SchoolFailure("网络较慢，暂时无法确认登录状态，请稍后重试。登录状态已保留。")
                }
            }
        } finally {
            renewing = false
        }
    }

    private fun runRenewal(ticket: Long, warmupUrl: String, timeoutMs: Long): RenewOutcome {
        val renewal = SilentRenewal(
            load = {
                val generation = warmup.begin()
                publish(ticket) { ui ->
                    // 期间如果又挂载了更新的预热页，不要用旧代号把它顶回去
                    if (generation < ui.warmupTick) ui
                    else ui.copy(warmupTick = generation, warmupUrl = warmupUrl, status = "正在恢复登录状态…")
                }
            },
            currentCookie = ::liveCookie,
            loadedPage = { warmup.snapshot().startedUrl },
            loadError = { warmup.snapshot().error },
            verifySession = ::verifySession,
            adoptCookie = { adoptLiveCookie(ticket) != null },
            checkAlive = { epoch.check(ticket) },
        )
        return renewal.run(timeoutMs)
    }

    /**
     * 等待隐藏预热页真正加载完成，而不是盲等固定秒数。
     * 之前固定 sleep 4 秒，校园网慢时页面还没跑完 WAF 脚本就去重试，
     * 会一直 401/403，最后被误报成「登录已过期」。
     */
    private fun waitForWarmup(ticket: Long, expectedGeneration: Long, timeoutMs: Long = 12_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            epoch.check(ticket)
            val snap = warmup.snapshot()
            if (snap.generation != expectedGeneration) return false
            if (snap.error != null) return false
            val page = snap.finishedUrl
            if (page != null && SilentRenewal.isJwappPage(page)) {
                // 页面刚 finish，WAF 的 _WEU 可能还要等页面脚本跑一下
                Thread.sleep(1_200)
                return true
            }
            Thread.sleep(250)
        }
        return false
    }

    /** 遇到安全校验失败时：重挂对应模块的隐藏网页预热，最多重试三次。 */
    private fun <T> retryAfterWarmup(ticket: Long, warmupUrl: String, block: (CtguSession) -> T): T {
        // 一次请求最多触发一次静默重登，避免登录态真的失效时反复等待
        var renewed = false
        fun attempt(): T = try {
            block(requireSession(ticket))
        } catch (e: SchoolSessionExpired) {
            if (renewed) throw e
            renewed = true
            if (!renewSessionSilently(ticket, warmupUrl)) throw e
            block(requireSession(ticket))
        }
        try {
            return attempt()
        } catch (e: Exception) {
            if (e is SchoolSessionExpired) throw e
            if (!isSecurityFailure(e)) throw e
            warmingUp = true
            try {
                for (attemptIndex in 0 until 3) {
                    val generation = warmup.begin()
                    publish(ticket) { ui ->
                        if (generation < ui.warmupTick) ui else ui.copy(warmupTick = generation, warmupUrl = warmupUrl)
                    }
                    waitForWarmup(ticket, generation)
                    epoch.check(ticket)
                    try {
                        return attempt()
                    } catch (retry: Exception) {
                        if (!isSecurityFailure(retry)) throw retry
                        if (attemptIndex == 2) {
                            // 仍然失败也不要清登录态：保留会话让用户稍后重试。
                            // 这不一定是登录过期，更多是 WAF / 校外网络问题，提示清楚一点。
                            throw SchoolFailure(
                                "教务系统拒绝了本次访问（安全校验未通过）。" +
                                    "校外请先连校园网或学校 WebVPN；校内可以重试或重新登录。登录状态已保留。"
                            )
                        }
                    }
                }
            } finally {
                warmingUp = false
            }
            error("unreachable")
        }
    }

    fun loadGrades(force: Boolean = false) {
        if (!state.signedIn || state.gradesLoading) return
        if (!force && state.gradeReport != null) return
        val ticket = epoch.current()
        state = state.copy(gradesLoading = true, gradesError = null)
        worker.execute {
            try {
                val report = retryAfterWarmup(ticket, CTGU_GRADE_WARMUP_URL) { api(ticket, it).grades() }
                publish(ticket) { it.copy(gradeReport = report, gradesLoading = false, gradesError = null, sessionNeedsRelogin = false) }
            } catch (e: Exception) {
                if (e is SchoolSessionExpired) { handleFailure(ticket, e, RetryTarget.GRADES); return@execute }
                val message = if (e is SchoolFailure) e.message ?: "成绩查询失败。"
                    else "暂时无法获取成绩，请稍后重试。"
                publish(ticket) { it.copy(gradesLoading = false, gradesError = message) }
            }
        }
    }

    fun loadCampusAndRooms(force: Boolean = false) {
        if (!state.signedIn) return
        if (!force && (state.freeRoomsLoading || allRooms.isNotEmpty())) return
        val seq = ++roomRequestSeq
        val ticket = epoch.current()
        val date = state.freeRoomDate
        val keepBuilding = state.selectedBuildingId
        state = state.copy(freeRoomsLoading = true, freeRoomsError = null)
        worker.execute {
            try {
                val active = requireSession(ticket)
                // 只拉一次全量教室清单，用于构建校区/教学楼；具体节次占用按楼栋再查
                allRooms = retryAfterWarmup(ticket, CTGU_ROOM_WARMUP_URL) { api(ticket, it).roomCatalog(date.toString()) }
                matrixRooms = emptyList()
                val hasBuilding = keepBuilding.isNotBlank() && seq == roomRequestSeq
                publish(ticket) { ui ->
                    // 快速切日期时，旧的查询结果直接丢弃，只应用最后一次
                    if (seq != roomRequestSeq) ui
                    else applyRoomSelection(
                        ui.copy(freeRoomsLoading = hasBuilding, freeRoomsError = null, sessionNeedsRelogin = false),
                        date,
                    )
                }
                if (hasBuilding) {
                    loadMatrix(ticket, active, date, keepBuilding, seq)
                }
            } catch (e: Exception) {
                if (e is SchoolSessionExpired) { handleFailure(ticket, e, RetryTarget.ROOMS); return@execute }
                val message = if (e is SchoolFailure) e.message ?: "空教室查询失败。"
                    else "暂时无法获取空教室，请稍后重试。"
                publish(ticket) { ui ->
                    if (seq != roomRequestSeq) ui else ui.copy(freeRoomsLoading = false, freeRoomsError = message)
                }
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
        val seq = ++roomRequestSeq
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
                loadMatrix(ticket, active, date, buildingId, seq)
            } catch (e: Exception) {
                if (e is SchoolSessionExpired) { handleFailure(ticket, e, RetryTarget.ROOMS); return@execute }
                val message = if (e is SchoolFailure) e.message ?: "空教室查询失败。"
                    else "暂时无法获取空教室，请稍后重试。"
                publish(ticket) { ui ->
                    if (seq != roomRequestSeq) ui else ui.copy(freeRoomsLoading = false, freeRoomsError = message)
                }
            }
        }
    }

    fun selectFreeRoomDate(date: LocalDate) {
        matrixRooms = emptyList()
        state = state.copy(freeRoomDate = date)
        loadCampusAndRooms(force = true)
    }

    /** 查询某栋楼当天 1—12 节的占用（逐节查询后合并）。 */
    private fun loadMatrix(ticket: Long, active: CtguSession, date: LocalDate, buildingId: String, seq: Int) {
        val parts = buildingId.split("|", limit = 2)
        val campusId = parts.getOrNull(0).orEmpty()
        val roomBuildingId = parts.getOrNull(1).orEmpty()
        try {
            val rooms = retryAfterWarmup(ticket, CTGU_ROOM_WARMUP_URL) {
                api(ticket, it).roomMatrix(date.toString(), campusId, roomBuildingId)
            }
            if (seq == roomRequestSeq) matrixRooms = rooms
            publish(ticket) { ui ->
                if (seq != roomRequestSeq) ui
                else applyRoomSelection(ui.copy(freeRoomsLoading = false, freeRoomsError = null, sessionNeedsRelogin = false), date)
            }
        } catch (e: Exception) {
            if (e is SchoolSessionExpired) { handleFailure(ticket, e, RetryTarget.ROOMS); return }
            val message = if (e is SchoolFailure) e.message ?: "教室占用查询失败。"
                else "暂时无法获取教室占用，请稍后重试。"
            publish(ticket) { ui ->
                if (seq != roomRequestSeq) ui else ui.copy(freeRoomsLoading = false, freeRoomsError = message)
            }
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
        val storedTerm = state.stored?.download?.semester
        state = state.copy(examsLoading = true, examsError = null)
        worker.execute {
            // currentTermChoice 会查 Room，放到工作线程解析，避免主线程访问数据库
            val term = storedTerm ?: currentTermChoice()?.semester
            if (term == null) {
                publish(ticket) {
                    it.copy(examsLoading = false, examsError = "请先同步课表，确定学期后再查考试。")
                }
                return@execute
            }
            val termId = term.id
            try {
                val tasks = retryAfterWarmup(ticket, CTGU_EXAM_WARMUP_URL) { api(ticket, it).exams(term) }
                publish(ticket) { ui ->
                    // 查询期间切换了学期的话，不要把旧学期的考试写进新学期
                    if (ui.stored != null && ui.stored.download.semester.id != termId) {
                        ui.copy(examsLoading = false)
                    } else {
                        ui.copy(examTasks = tasks, examsLoaded = true, examsLoading = false, examsError = null, sessionNeedsRelogin = false)
                    }
                }
            } catch (e: Exception) {
                if (e is SchoolSessionExpired) { handleFailure(ticket, e, RetryTarget.EXAMS); return@execute }
                val message = if (e is SchoolFailure) e.message ?: "考试安排查询失败。"
                    else "暂时无法获取考试安排，请稍后重试。"
                publish(ticket) { it.copy(examsLoading = false, examsError = message) }
            }
        }
    }

    // ---------------------------------------------------------------- 备份

    private fun backupTask(status: String, action: (Long, String) -> Unit) {
        // 备份/恢复只读写本机数据库，离线浏览（未登录）时也必须可用
        if (state.busy) return
        val ticket = epoch.current()
        state = state.copy(busy = true, notice = null, status = status)
        worker.execute {
            try {
                epoch.check(ticket)
                val account = session?.account
                    ?: runCatching { vault.load()?.account }.getOrNull()
                    ?: ACCOUNT_LABEL
                action(ticket, account)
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
            runCatching { cn.ctgu.timetable.CourseReminders.scheduleAll(getApplication(), current.effectiveCourses) }
            val choices = store.semesters()
            val key = store.currentKey()
            WeeklySync.attempt(getApplication())
            WeeklySync.schedule(getApplication(), current.successfulAt, ExistingWorkPolicy.REPLACE)
            publish(ticket) { it.copy(stored = current, preview = current.week(initialWeek(current.download.semester)),
                semesters = mergeChoices(choices, it.semesters), currentKey = key,
                currentSuccessfulAt = current.successfulAt, storageProblem = false,
                examTasks = emptyList(), examsLoaded = false, examsLoading = false, examsError = null,
                notice = "课表已恢复。", status = "已恢复") }
        }
    }

    // ---------------------------------------------------------------- 内部

    private fun requireSession(ticket: Long): CtguSession {
        epoch.check(ticket)
        val stored = session ?: vault.load() ?: throw SchoolFailure("请先登录教务。")
        // Cookie 会随网页浏览不断增补（例如 WAF 的 _WEU 与 / 域下认证键），合并 WebView 最新值且以实时值优先。
        val live = liveCookie()
        if (!live.isNullOrBlank() && live.contains("JSESSIONID=")) {
            val merged = mergeCookieStrings(stored.cookie, live)
            if (merged != stored.cookie) {
                return CtguSession(merged, stored.account)
            }
        }
        return stored
    }

    private fun approve(ticket: Long, failure: String?) {
        publish(ticket) { it.copy(busy = false) }
        if (epoch.current() == ticket) {
            main.post { if (epoch.current() == ticket) WeeklySync.result(getApplication(), failure) }
        }
    }

    private fun handleFailure(ticket: Long, e: Exception, target: RetryTarget? = null) {
        android.util.Log.w("CTGU", "failure ${e.javaClass.simpleName}: ${e.message}")
        if (e is SchoolSessionExpired) {
            target?.let { pendingRetryTargets.add(it) }
            val tabExpired = "教务登录已过期，请重新登录。"
            val message = "教务登录已过期，请重新登录。本地课表仍可使用。"
            if (target == RetryTarget.SYNC || target == null) {
                approve(ticket, message)
            }
            publish(ticket) {
                it.copy(
                    busy = if (target == RetryTarget.SYNC || target == null) false else it.busy,
                    sessionNeedsRelogin = true,
                    error = if (target == RetryTarget.SYNC || target == null) message else it.error,
                    status = "登录已过期，本地课表可用。",
                    gradesLoading = if (target == RetryTarget.GRADES) false else it.gradesLoading,
                    gradesError = if (target == RetryTarget.GRADES) tabExpired else it.gradesError,
                    examsLoading = if (target == RetryTarget.EXAMS) false else it.examsLoading,
                    examsError = if (target == RetryTarget.EXAMS) tabExpired else it.examsError,
                    freeRoomsLoading = if (target == RetryTarget.ROOMS) false else it.freeRoomsLoading,
                    freeRoomsError = if (target == RetryTarget.ROOMS) tabExpired else it.freeRoomsError,
                )
            }
            if (state.autoLogin && !state.openRefreshLogin) {
                // 开启自动登录但静默续期仍受阻（如验证码）时，在原地弹出轻登录窗口，不再清数据退回登录页
                main.post { if (epoch.current() == ticket && !state.openRefreshLogin) relogin() }
            }
            return
        }
        val message = if (e is SchoolFailure) e.message ?: "操作失败，请重试。"
            else "本次操作未完成，请重试。原有课表已保留。"
        if (target == RetryTarget.SYNC || target == null) {
            approve(ticket, message)
        }
        val needsWarmup = message.contains("401") || message.contains("403") || message.contains("安全校验")
        val generation = if (needsWarmup) warmup.begin() else null
        publish(ticket) {
            it.copy(
                busy = if (target == RetryTarget.SYNC || target == null) false else it.busy,
                error = message,
                status = "本次操作失败，本地课表保留。",
                warmupTick = generation?.let { g -> maxOf(g, it.warmupTick) } ?: it.warmupTick,
            )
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
        // 1 月仍属于秋季第 1 学期（春季一般 2 月下旬才开学），不要猜成第 2 学期
        val guessed = when {
            now.monthValue >= 8 -> "${now.year}-${now.year + 1}-1"
            now.monthValue == 1 -> "${now.year - 1}-${now.year}-1"
            else -> "${now.year - 1}-${now.year}-2"
        }
        val id = schoolTermId ?: guessed
        return buildTermChoices().firstOrNull { it.semester.id == id }
            ?: SemesterChoice(
                BusinessType(SchoolApi.BUSINESS_ID, SchoolApi.BUSINESS_NAME),
                CtguProtocol.semesterOf(id, CtguProtocol.defaultTermStart(id)),
                false,
            )
    }

    /** 目标学期自己的「现在是第几周」，不要从另一个正在浏览的学期借值。 */
    private fun suggestedWeek(semester: Semester): Int =
        semester.weekAt(LocalDate.now(SHANGHAI))?.coerceIn(1, semester.weekCount) ?: 1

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
                val diskSession = runCatching { vault.load() }.getOrNull()
                if (!renewing && !warmingUp && diskSession != null) {
                    val cur = session
                    session = if (cur != null && cur.account == diskSession.account && cur.cookie != diskSession.cookie) {
                        CtguSession(mergeCookieStrings(cur.cookie, diskSession.cookie), cur.account)
                    } else {
                        diskSession
                    }
                }
                val signedIn = (session ?: diskSession) != null
                publish(ticket) { ui ->
                    val week = if (ui.preview?.semester == local?.download?.semester)
                        ui.preview?.week ?: 1 else local?.let { initialWeek(it.download.semester) } ?: 1
                    ui.copy(stored = local, preview = local?.week(week), signedIn = signedIn,
                        currentKey = currentKey, currentSuccessfulAt = current?.successfulAt,
                        semesters = mergeChoices(ui.semesters, choices), syncNotice = result to error,
                        examTasks = if (error == null) emptyList() else ui.examTasks,
                        examsLoaded = if (error == null) false else ui.examsLoaded,
                        examsLoading = false,
                        examsError = if (error == null) null else ui.examsError)
                }
            } catch (_: Exception) {
                publish(ticket) { it.copy(syncNotice = result to "本地课表读取失败，请重新打开应用。") }
            }
        }
    }

    override fun onCleared() {
        schedulePrefs.unregisterOnSharedPreferenceChangeListener(resultListener)
        main.removeCallbacks(autoSyncRetry)
        epoch.invalidate()
    }

    companion object {
        // 单账号应用：账号标签只用于本机数据归属，不参与网络请求。
        const val ACCOUNT_LABEL = "三峡大学"
    }
}
