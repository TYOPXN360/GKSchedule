package com.ty.gkschedule

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ty.gkschedule.api.ChaoxingApi
import com.ty.gkschedule.api.CourseImporter
import com.ty.gkschedule.api.GdustApi
import com.ty.gkschedule.data.Course
import com.ty.gkschedule.data.CourseDao
import com.ty.gkschedule.data.CourseDatabase
import com.ty.gkschedule.data.CredentialStore
import com.ty.gkschedule.data.ExamEntity
import com.ty.gkschedule.data.SettingsDataStore
import com.ty.gkschedule.data.ScheduleAdjustment
import com.ty.gkschedule.notification.ReminderScheduler
import com.ty.gkschedule.util.IcsExport
import com.ty.gkschedule.util.ImageExport
import com.ty.gkschedule.util.JsonImportExport
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

private data class ReminderConfig(
    val courses: List<Course>,
    val exams: List<ExamEntity>,
    val reminderMinutes: Int,
    val reminderMode: String,
    val liveUpdate: Boolean,
    val examLiveUpdate: Boolean,
    val semesterStart: LocalDate,
    val totalWeeks: Int,
    val adjustments: List<ScheduleAdjustment>
)

class ScheduleViewModel(application: Application) : AndroidViewModel(application) {

    private val courseDao: CourseDao = CourseDatabase.getDatabase(application).courseDao()
    val examDao: com.ty.gkschedule.data.ExamDao = CourseDatabase.getDatabase(application).examDao()
    private val settings = SettingsDataStore(application)
    private val app = application
    val api = GdustApi() // Public for WebView login

    // Credential store
    val hasSavedCredentials: Flow<Boolean> = CredentialStore.hasCredentials(application)

    val courses: Flow<List<Course>> = courseDao.getAllCourses()
    val examList: Flow<List<ExamEntity>> = examDao.getAllExams()
    val currentWeek: Flow<Int> = settings.getCurrentWeek()
    val totalWeeks: Flow<Int> = settings.totalWeeks
    val periodsPerDay: Flow<Int> = settings.periodsPerDay
    val semesterStart: Flow<LocalDate> = settings.semesterStart
    val scheduleAdjustments: Flow<List<com.ty.gkschedule.data.ScheduleAdjustment>> = settings.scheduleAdjustments
    val darkMode: Flow<String> = settings.darkMode
    val language: Flow<String> = settings.language
    val startPage: Flow<String> = settings.startPage
    val firstDayOfWeek: Flow<Int> = settings.firstDayOfWeek
    val gridHeight: Flow<Int> = settings.gridHeight
    val gridCorner: Flow<Int> = settings.gridCorner
    val gridSpacing: Flow<Int> = settings.gridSpacing
    val showPeriodLabel: Flow<Boolean> = settings.showPeriodLabel
    val autoGridHeight: Flow<Boolean> = settings.autoGridHeight
    val mergeConsecutive: Flow<Boolean> = settings.mergeConsecutive
    val showTimeLabel: Flow<Boolean> = settings.showTimeLabel
    val savedRealName: Flow<String> = settings.savedRealName
    val goSignEnabled: Flow<Boolean> = settings.goSignEnabled
    val goSignWeeklyEnabled: Flow<Boolean> = settings.goSignWeeklyEnabled
    val goSignFetchResult: Flow<String> = settings.goSignFetchResult

    // 上次拉取时 Faker 侧有、课表里没匹配上的课（fid 全局一份），供设置页展示；落盘，重开仍在
    val goSignUnusedCourses: Flow<Pair<Int, List<ChaoxingApi.CxCourse>>> =
        settings.goSignUnusedCourses.map { json ->
            if (json.isBlank()) 0 to emptyList()
            else runCatching { ChaoxingApi.parseFetchResult(json) }.getOrDefault(0 to emptyList())
        }
    // 上次拉取的全量超星课程，手动多选绑定时作为候选
    val goSignAllCxCourses: Flow<Pair<Int, List<ChaoxingApi.CxCourse>>> =
        settings.goSignAllCourses.map { json ->
            if (json.isBlank()) 0 to emptyList()
            else runCatching { ChaoxingApi.parseFetchResult(json) }.getOrDefault(0 to emptyList())
        }
    // 本地课名 -> 多选绑定的超星课程
    val goSignBindings: Flow<Map<String, List<ChaoxingApi.CxTarget>>> = settings.goSignBindings
    val hideCourseManage: Flow<Boolean> = settings.hideCourseManage
    val hideWeeklyEdit: Flow<Boolean> = settings.hideWeeklyEdit
    val savedDeptName: Flow<String> = settings.savedDeptName
    val detailedSplit: Flow<Boolean> = settings.detailedSplit
    val colorEngine: Flow<Int> = settings.colorEngine
    val colorGroupMode: Flow<Int> = settings.colorGroupMode
    val showDateInHeader: Flow<Boolean> = settings.showDateInHeader
    val hideEmptyWeeks: Flow<Boolean> = settings.hideEmptyWeeks
    val themeColorIndex: Flow<Int> = settings.themeColorIndex
    val reminderMinutes: Flow<Int> = settings.reminderMinutes
    val reminderMode: Flow<String> = settings.reminderMode
    val reminderLiveUpdate: Flow<Boolean> = settings.reminderLiveUpdate
    val reminderExamLiveUpdate: Flow<Boolean> = settings.reminderExamLiveUpdate
    val autoSyncOnStart: Flow<Boolean> = settings.autoSyncOnStart
    val autoSyncIntervalValue: Flow<Int> = settings.autoSyncIntervalValue
    val autoSyncIntervalUnit: Flow<String> = settings.autoSyncIntervalUnit
    val tokenHeartbeat: Flow<Boolean> = settings.tokenHeartbeat
    val captchaOcr: Flow<Boolean> = settings.captchaOcr
    val captchaModelState: StateFlow<com.ty.gkschedule.captcha.CaptchaModelState> =
        com.ty.gkschedule.captcha.CaptchaModel.state
    val showExamSchedule: Flow<Boolean> = settings.showExamSchedule
    val examLookaheadWeeks: Flow<Int> = settings.examLookaheadWeeks
    val diffColorPerWeek: Flow<Boolean> = settings.diffColorPerWeek
    val showHiddenCourses: Flow<Boolean> = settings.showHiddenCourses
    val compactNavBar: Flow<Boolean> = settings.compactNavBar
    val pillContentMode: Flow<Int> = settings.pillContentMode
    val tomorrowPreviewHour: Flow<Int> = settings.tomorrowPreviewHour
    val blurEffect: Flow<Boolean> = settings.blurEffect
    val weeklyBlockMultiline: Flow<Boolean> = settings.weeklyBlockMultiline
    val autoCheckUpdateDaily: Flow<Boolean> = settings.autoCheckUpdateDaily
    val checkPrereleaseUpdate: Flow<Boolean> = settings.checkPrereleaseUpdate
    val courseNames: Flow<List<String>> = courseDao.getAllCourseNames()

    private val _selectedWeek = MutableStateFlow(0)
    val selectedWeek: StateFlow<Int> = _selectedWeek

    // ponytail: 纯UI瞬态，不进DataStore；课程管理下滑隐藏悬浮pill
    private val _pillHidden = MutableStateFlow(false)
    val pillHidden: StateFlow<Boolean> = _pillHidden
    fun setPillHidden(hidden: Boolean) { _pillHidden.value = hidden }

    // ponytail: pill收起态——AnimatedVisibility销毁会丢，提ViewModel持久化
    private val _pillCollapsed = MutableStateFlow(false)
    val pillCollapsed: StateFlow<Boolean> = _pillCollapsed
    fun setPillCollapsed(v: Boolean) { _pillCollapsed.value = v }

    // Login state
    private val _loginState = MutableStateFlow<LoginState>(LoginState.LoggedOut)
    val loginState: StateFlow<LoginState> = _loginState
    private val _captchaImage = MutableStateFlow<String?>(null)
    val captchaImage: StateFlow<String?> = _captchaImage
    // ponytail: 验证码自身的加载状态，与 loginState 分开——登录失败的错误文案不能被刷图覆盖
    private val _captchaState = MutableStateFlow<CaptchaState>(CaptchaState.Idle)
    val captchaState: StateFlow<CaptchaState> = _captchaState
    // ponytail: 端侧 OCR 识别出的验证码文字，UI 自动填入输入框；为 null 表示没识别出来
    private val _captchaText = MutableStateFlow<String?>(null)
    val captchaText: StateFlow<String?> = _captchaText
    private var captchaUuid = ""
    private var savedStudentId = ""
    private val _savedStudentIdFlow = MutableStateFlow("")
    val savedStudentIdFlow: StateFlow<String> = _savedStudentIdFlow

    // Loading state for refresh
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    // ponytail: 手动刷新限频——滑动窗口内最多 2 次/分钟，自动同步不占额度
    private val manualRefreshTimestamps = ArrayDeque<Long>()
    private val manualRefreshWindowMs = 60_000L
    private val manualRefreshLimit = 2
    private val refreshTooFrequentMessages = listOf(
        R.string.msg_refresh_too_frequent_1,
        R.string.msg_refresh_too_frequent_2,
        R.string.msg_refresh_too_frequent_3
    )

    // One-shot messages for snackbar（带缓冲：自动重登链路不能被 snackbar 的展示时长阻塞）
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    init {
        viewModelScope.launch {
            // 回填超学通课名缓存：跳转签到时标题要用超学通自己的课名
            val json = settings.goSignAllCourses.first()
            if (json.isNotBlank()) runCatching {
                ChaoxingApi.parseFetchResult(json).second
            }.getOrDefault(emptyList()).takeIf { it.isNotEmpty() }?.let {
                ChaoxingApi.cxNames = it.associate { c -> ChaoxingApi.cxKey(c.classId, c.courseId) to c.name }
            }
        }
        // ponytail: 多选绑定要能被今日/课表页的跳转逻辑直接读到——同步到 ChaoxingApi 全局缓存
        viewModelScope.launch {
            settings.goSignBindings.collect { ChaoxingApi.cxBindings = it }
        }
        viewModelScope.launch {
            _selectedWeek.value = settings.getCurrentWeek().first()
        }
        // Restore saved login info
        viewModelScope.launch {
            val token = settings.savedToken.first()
            val sid = settings.savedStudentId.first()
            val name = settings.savedRealName.first()
            val expired = settings.tokenExpired.first()
            android.util.Log.d("GdustApi", "restore: token=${token.take(20)}..., sid=$sid, name=$name, expired=$expired")
            if (expired && sid.isNotEmpty()) {
                savedStudentId = sid
                _savedStudentIdFlow.value = sid
                _loginState.value = LoginState.TokenExpired
                notifyExpiredIfNeeded()
                prefetchCaptchaForRelogin()
            } else if (token.isNotEmpty() && sid.isNotEmpty()) {
                api.setToken(token)
                savedStudentId = sid
                _savedStudentIdFlow.value = sid
                _loginState.value = LoginState.Success(name.ifEmpty { sid }, sid)
                // Restore CAS ticket for exam schedule
                val ticket = settings.casTicket.first()
                if (ticket.isNotEmpty()) api.setCasTicket(ticket)
                android.util.Log.d("GdustApi", "restore: login restored, hasToken=${api.hasToken()}, hasTicket=${ticket.isNotEmpty()}")
                // ponytail: 不再恢复 cachedExamYear/cachedExamSemester——学年学期每次进页按当前时间算，
                // 恢复缓存只会把初值又冲回去年（或空串）
                // Auto-refresh on app start if enabled
                val syncOnStart = settings.autoSyncOnStart.first()
                if (syncOnStart) refreshFromSchool()
            } else {
                android.util.Log.d("GdustApi", "restore: no saved login found")
            }
        }
        // ponytail: 独立Activity另建VM实例——DataStore写入即登录信号，主界面VM跟写入恢复状态
        viewModelScope.launch {
            settings.savedToken.collect { token ->
                if (token.isNotEmpty() && _loginState.value is LoginState.LoggedOut) {
                    val sid = settings.savedStudentId.first()
                    if (sid.isNotEmpty()) {
                        val name = settings.savedRealName.first()
                        api.setToken(token)
                        savedStudentId = sid
                        _savedStudentIdFlow.value = sid
                        _loginState.value = LoginState.Success(name.ifEmpty { sid }, sid)
                    }
                }
            }
        }
        // Mirror token-expired changes written by background workers into UI state.
        // ponytail: drop(1)——初始快照已由上面的 restore 处理，重复处理会并发预取验证码、错配 uuid
        viewModelScope.launch {
            settings.tokenExpired.drop(1).collect { expired ->
                if (expired && _loginState.value !is LoginState.TokenExpired) {
                    val sid = settings.savedStudentId.first()
                    if (sid.isNotEmpty()) {
                        savedStudentId = sid
                        _savedStudentIdFlow.value = sid
                    }
                    api.setToken("")
                    _loginState.value = LoginState.TokenExpired
                    notifyExpiredIfNeeded()
                    prefetchCaptchaForRelogin()
                }
            }
        }
        // Schedule reminders when courses or settings change
        // ponytail: 一天≤30个闹钟，IO线程排；<=0时只删不排
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            combine(courses, examList, settings.reminderMinutes, settings.reminderMode, settings.reminderLiveUpdate, settings.reminderExamLiveUpdate, settings.semesterStart, settings.totalWeeks, settings.scheduleAdjustments) { values ->
                @Suppress("UNCHECKED_CAST")
                ReminderConfig(
                    courses = values[0] as List<Course>,
                    exams = values[1] as List<ExamEntity>,
                    reminderMinutes = values[2] as Int,
                    reminderMode = values[3] as String,
                    liveUpdate = values[4] as Boolean,
                    examLiveUpdate = values[5] as Boolean,
                    semesterStart = values[6] as LocalDate,
                    totalWeeks = values[7] as Int,
                    adjustments = values[8] as List<ScheduleAdjustment>
                )
            }.collect { config ->
                // ponytail: 任一开就排，全关才删——进度通知独立于课前提醒
                if (config.reminderMinutes > 0 || config.liveUpdate || config.examLiveUpdate) {
                    // ponytail: 只排一次——重复调用会cancelAll覆盖，第二次没传reminderMode会把倒计时冲成notify
                    ReminderScheduler.scheduleUpcomingReminders(
                        context = getApplication(),
                        courses = config.courses,
                        exams = config.exams,
                        semesterStart = config.semesterStart,
                        totalWeeks = config.totalWeeks,
                        adjustments = config.adjustments,
                        reminderMinutes = config.reminderMinutes,
                        reminderMode = config.reminderMode,
                        liveUpdate = config.liveUpdate,
                        examLiveUpdate = config.examLiveUpdate,
                        getStartTime = ::getStartTime,
                        getEndTime = ::getEndTime
                    )
                } else {
                    ReminderScheduler.cancelAll(getApplication(), config.courses)
                }
            }
        }
        // Schedule periodic auto-sync
        viewModelScope.launch {
            val value = settings.autoSyncIntervalValue.first()
            val unit = settings.autoSyncIntervalUnit.first()
            com.ty.gkschedule.sync.AutoSyncWorker.schedule(app, value, unit)
        }
        // Schedule token heartbeat if enabled
        viewModelScope.launch {
            val heartbeatEnabled = settings.tokenHeartbeat.first()
            if (heartbeatEnabled) {
                com.ty.gkschedule.sync.HeartbeatWorker.schedule(app)
            }
        }
    }

    fun setWeek(week: Int) { _selectedWeek.value = week }

    fun setScheduleAdjustments(value: List<com.ty.gkschedule.data.ScheduleAdjustment>) { viewModelScope.launch { settings.setScheduleAdjustments(value) } }
    fun getStartTime(period: Int): String = settings.getStartTime(period)
    fun getEndTime(period: Int): String = settings.getEndTime(period)

    suspend fun getCourseById(id: Long): Course? = courseDao.getCourseById(id)

    fun saveCourse(course: Course, hiddenScopeName: String? = null) {
        viewModelScope.launch {
            if (course.id == 0L) courseDao.insertCourse(course)
            else courseDao.updateCourse(course)
            if (hiddenScopeName != null) {
                courseDao.getCoursesByNameOnce(hiddenScopeName)
                    .filter { it.id != course.id }
                    .forEach { sibling ->
                        courseDao.updateCourse(
                            sibling.copy(
                                isHidden = course.isHidden,
                                isManuallyEdited = true
                            )
                        )
                    }
            }
        }
    }

    fun deleteCourse(course: Course) {
        viewModelScope.launch { courseDao.deleteCourse(course) }
    }

    fun deleteCourseById(id: Long) {
        viewModelScope.launch { courseDao.deleteCourseById(id) }
    }

    fun deleteAllCourses() {
        viewModelScope.launch { courseDao.deleteAllCourses() }
    }

    // Settings setters
    fun setSemesterStart(date: LocalDate) { viewModelScope.launch { settings.setSemesterStart(date) } }
    fun setTotalWeeks(weeks: Int) { viewModelScope.launch { settings.setTotalWeeks(weeks) } }
    fun setPeriodsPerDay(periods: Int) { viewModelScope.launch { settings.setPeriodsPerDay(periods) } }
    fun setDarkMode(mode: String) { viewModelScope.launch { settings.setDarkMode(mode) } }
    fun setLanguage(lang: String) { viewModelScope.launch { settings.setLanguage(lang) } }
    fun setStartPage(page: String) { viewModelScope.launch { settings.setStartPage(page) } }
    fun setFirstDayOfWeek(day: Int) { viewModelScope.launch { settings.setFirstDayOfWeek(day) } }
    fun setGridHeight(h: Int) { viewModelScope.launch { settings.setGridHeight(h) } }
    fun setGridCorner(c: Int) { viewModelScope.launch { settings.setGridCorner(c) } }
    fun setGridSpacing(s: Int) { viewModelScope.launch { settings.setGridSpacing(s) } }
    fun setShowPeriodLabel(show: Boolean) { viewModelScope.launch { settings.setShowPeriodLabel(show) } }
    fun setAutoGridHeight(auto: Boolean) { viewModelScope.launch { settings.setAutoGridHeight(auto) } }
    fun setMergeConsecutive(merge: Boolean) { viewModelScope.launch { settings.setMergeConsecutive(merge) } }
    fun setShowTimeLabel(show: Boolean) { viewModelScope.launch { settings.setShowTimeLabel(show) } }
    fun setDetailedSplit(split: Boolean) { viewModelScope.launch { settings.setDetailedSplit(split) } }
    fun setColorEngine(engine: Int) { viewModelScope.launch { settings.setColorEngine(engine) } }
    fun setColorGroupMode(mode: Int) { viewModelScope.launch { settings.setColorGroupMode(mode) } }
    fun setShowDateInHeader(show: Boolean) { viewModelScope.launch { settings.setShowDateInHeader(show) } }
    fun setHideEmptyWeeks(hide: Boolean) { viewModelScope.launch { settings.setHideEmptyWeeks(hide) } }
    fun setThemeColorIndex(idx: Int) { viewModelScope.launch { settings.setThemeColorIndex(idx) } }
    fun setReminderMinutes(min: Int) { viewModelScope.launch { settings.setReminderMinutes(min) } }
    fun setReminderMode(mode: String) { viewModelScope.launch { settings.setReminderMode(mode) } }
    fun setReminderLiveUpdate(enabled: Boolean) { viewModelScope.launch { settings.setReminderLiveUpdate(enabled) } }
    fun setReminderExamLiveUpdate(enabled: Boolean) { viewModelScope.launch { settings.setReminderExamLiveUpdate(enabled) } }
    fun setAutoSyncOnStart(enabled: Boolean) { viewModelScope.launch { settings.setAutoSyncOnStart(enabled) } }
    fun setAutoSyncIntervalValue(value: Int) {
        viewModelScope.launch {
            settings.setAutoSyncIntervalValue(value)
            rescheduleSync()
        }
    }
    fun setAutoSyncIntervalUnit(unit: String) {
        viewModelScope.launch {
            settings.setAutoSyncIntervalUnit(unit)
            rescheduleSync()
        }
    }

    fun setCaptchaOcr(enabled: Boolean) {
        viewModelScope.launch { settings.setCaptchaOcr(enabled) }
    }

    // ponytail: 模型按需下载——设置页进入时同步状态，下载/删除都交给 CaptchaModel 自己的作用域
    fun refreshCaptchaModelState() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.ty.gkschedule.captcha.CaptchaModel.refresh(app)
        }
    }

    fun downloadCaptchaModel() {
        com.ty.gkschedule.captcha.CaptchaModel.download(app)
    }

    fun deleteCaptchaModel() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.ty.gkschedule.captcha.CaptchaModel.delete(app)
        }
    }

    fun setTokenHeartbeat(enabled: Boolean) {
        viewModelScope.launch {
            settings.setTokenHeartbeat(enabled)
            if (enabled) {
                com.ty.gkschedule.sync.HeartbeatWorker.schedule(app)
            } else {
                com.ty.gkschedule.sync.HeartbeatWorker.cancel(app)
            }
        }
    }

    fun setShowExamSchedule(show: Boolean) {
        viewModelScope.launch { settings.setShowExamSchedule(show) }
    }

    fun setExamLookaheadWeeks(weeks: Int) {
        viewModelScope.launch { settings.setExamLookaheadWeeks(weeks) }
    }

    fun setDiffColorPerWeek(enabled: Boolean) {
        viewModelScope.launch { settings.setDiffColorPerWeek(enabled) }
    }

    fun setShowHiddenCourses(show: Boolean) {
        viewModelScope.launch { settings.setShowHiddenCourses(show) }
    }

    fun setCompactNavBar(compact: Boolean) {
        viewModelScope.launch { settings.setCompactNavBar(compact) }
    }

    fun setPillContentMode(mode: Int) {
        viewModelScope.launch { settings.setPillContentMode(mode) }
    }

    fun setTomorrowPreviewHour(hour: Int) {
        viewModelScope.launch { settings.setTomorrowPreviewHour(hour) }
    }

    fun setBlurEffect(enabled: Boolean) {
        viewModelScope.launch { settings.setBlurEffect(enabled) }
    }

    fun setWeeklyBlockMultiline(enabled: Boolean) {
        viewModelScope.launch { settings.setWeeklyBlockMultiline(enabled) }
    }

    fun setAutoCheckUpdateDaily(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoCheckUpdateDaily(enabled) }
    }

    fun setCheckPrereleaseUpdate(enabled: Boolean) {
        viewModelScope.launch { settings.setCheckPrereleaseUpdate(enabled) }
    }

    fun setGoSignEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setGoSignEnabled(enabled) }
    }

    fun setGoSignWeeklyEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setGoSignWeeklyEnabled(enabled) }
    }

    fun setHideCourseManage(hidden: Boolean) {
        viewModelScope.launch { settings.setHideCourseManage(hidden) }
    }

    fun setHideWeeklyEdit(hidden: Boolean) {
        viewModelScope.launch { settings.setHideWeeklyEdit(hidden) }
    }

    // ponytail: 静默读 Faker 的 ContentProvider 拉课程，按名字匹配回填classId/courseId/fid
    fun fetchChaoxingCourses(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val msg = runCatching {
                val uri = android.net.Uri.parse("content://org.aquamarine5.brainspark.chaoxingsignfaker.coursesProvider")
                val bundle = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    app.contentResolver.call(uri, "getCourses", null, null)
                } ?: throw IllegalStateException(app.getString(R.string.go_sign_err_empty_result))
                bundle.getString("error")?.let { throw IllegalStateException(it) }
                val json = bundle.getString("json") ?: throw IllegalStateException(app.getString(R.string.go_sign_err_empty_result))
                val (fid, courses) = ChaoxingApi.parseFetchResult(json)
                if (fid <= 0) throw IllegalStateException(app.getString(R.string.go_sign_err_fid))
                if (courses.isEmpty()) throw IllegalStateException(app.getString(R.string.go_sign_err_empty_courses))
                val (n, unused) = matchChaoxingCourses(courses, fid)
                settings.setGoSignUnusedCourses(ChaoxingApi.toJson(fid, unused))
                settings.setGoSignAllCourses(ChaoxingApi.toJson(fid, courses))
                ChaoxingApi.cxNames = courses.associate { ChaoxingApi.cxKey(it.classId, it.courseId) to it.name }
                app.getString(R.string.go_sign_fetch_ok, courses.size, n)
            }.getOrElse {
                if (it is SecurityException) {
                    // Faker 侧未开启"允许其他应用查询学习通信息"
                    ChaoxingApi.openAllowExternalQuerySetting(app)
                    app.getString(R.string.go_sign_need_permission)
                } else if (it is IllegalArgumentException) app.getString(R.string.go_sign_not_installed)
                else app.getString(R.string.go_sign_fetch_fail, it.message ?: app.getString(R.string.go_sign_unknown))
            }
            settings.setGoSignFetchResult(msg)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onResult(msg) }
        }
    }

    // ponytail: 返回(匹配数, Faker 侧未被课表用掉的课)
    // 手动绑定后把已绑上的超学通课从未匹配列表里剔除
    private suspend fun refreshUnusedCxCourses() {
        val (fid, unused) = settings.goSignUnusedCourses.first()
            .let { if (it.isBlank()) 0 to emptyList() else runCatching { ChaoxingApi.parseFetchResult(it) }.getOrDefault(0 to emptyList()) }
        if (unused.isEmpty()) return
        val bound: Set<Pair<Int, Long>> = buildSet {
            courseDao.getAllCourses().first().forEach { add(it.chaoxingClassId to it.chaoxingCourseId) }
            // 多选绑定也要算进已用，否则重拉后又被列到未匹配里
            settings.goSignBindings.first().values.flatten().forEach { add(it.classId to it.courseId) }
        }
        val left = unused.filterNot { (it.classId to it.courseId) in bound }
        if (left.size != unused.size) settings.setGoSignUnusedCourses(ChaoxingApi.toJson(fid, left))
    }

    // 手动把某门超学通课绑到某门本地课上（会同时改掉同名/同行的所有行，和拉取匹配一致）
    fun bindChaoxingCourse(courseId: Long, classId: Int, courseIdCx: Long, fid: Int, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val row = courseDao.getCourseById(courseId)
            val ok = if (row == null) false else {
                courseDao.getCoursesByNameOnce(row.name).forEach {
                    courseDao.updateCourse(it.copy(chaoxingClassId = classId, chaoxingCourseId = courseIdCx, chaoxingFid = fid))
                }
                // 单条绑定同样落到多选存储里，和设置页/编辑页展示保持一致
                settings.setGoSignBinding(
                    row.name,
                    listOf(
                        ChaoxingApi.CxTarget(
                            name = ChaoxingApi.cxNames[ChaoxingApi.cxKey(classId, courseIdCx)] ?: row.name,
                            classId = classId,
                            courseId = courseIdCx,
                            fid = fid
                        )
                    )
                )
                true
            }
            if (ok) refreshUnusedCxCourses()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(ok) }
        }
    }

    /**
     * 手动多选绑定：覆盖某门本地课的全部超星课程。
     * 课程行上的 classId/courseId/fid 同步成第一项，兼容旧的单条跳转与自动匹配逻辑。
     */
    fun setCourseChaoxingTargets(courseName: String, targets: List<ChaoxingApi.CxTarget>) {
        viewModelScope.launch {
            settings.setGoSignBinding(courseName, targets)
            targets.firstOrNull()?.let { first ->
                courseDao.getCoursesByNameOnce(courseName).forEach { row ->
                    if (row.chaoxingClassId != first.classId ||
                        row.chaoxingCourseId != first.courseId ||
                        row.chaoxingFid != first.fid
                    ) {
                        courseDao.updateCourse(
                            row.copy(
                                chaoxingClassId = first.classId,
                                chaoxingCourseId = first.courseId,
                                chaoxingFid = first.fid
                            )
                        )
                    }
                }
            }
            refreshUnusedCxCourses()
        }
    }

    private suspend fun matchChaoxingCourses(cxCourses: List<ChaoxingApi.CxCourse>, fid: Int): Pair<Int, List<ChaoxingApi.CxCourse>> {
        val local = courseDao.getAllCourses().first()
        val usedCx = mutableSetOf<Int>()
        var matched = 0
        // ponytail: 手动绑过的课先按 ID 认领对应超学通课，避免重拉后又被算成未匹配
        val boundKeys = local.filter { it.chaoxingCourseId > 0L }
            .map { ChaoxingApi.cxKey(it.chaoxingClassId, it.chaoxingCourseId) }.toSet()
        cxCourses.indices.forEach { i ->
            if (ChaoxingApi.cxKey(cxCourses[i].classId, cxCourses[i].courseId) in boundKeys) {
                usedCx += i
                matched++
            }
        }
        local.distinctBy { it.name }.filter { it.chaoxingCourseId <= 0L }.forEach { representative ->
            val idx = cxCourses.indexOfFirst { it.name == representative.name }
                .takeIf { it >= 0 } ?: cxCourses.indices.firstOrNull {
                    representative.name.length >= 4 &&
                        (cxCourses[it].name.contains(representative.name) || representative.name.contains(cxCourses[it].name))
                }
            if (idx == null) return@forEach
            val target = cxCourses[idx]
            usedCx += idx
            matched++
            local.filter { it.name == representative.name }.forEach { row ->
                if (row.chaoxingClassId != target.classId ||
                    row.chaoxingCourseId != target.courseId ||
                    row.chaoxingFid != fid
                ) {
                    courseDao.updateCourse(
                        row.copy(
                            chaoxingClassId = target.classId,
                            chaoxingCourseId = target.courseId,
                            chaoxingFid = fid
                        )
                    )
                }
            }
        }
        return matched to cxCourses.indices.filter { it !in usedCx }.map { cxCourses[it] }
    }

    private suspend fun rescheduleSync() {
        val value = settings.autoSyncIntervalValue.first()
        val unit = settings.autoSyncIntervalUnit.first()
        com.ty.gkschedule.sync.AutoSyncWorker.schedule(app, value, unit)
    }

    // Export - suspend-based for proper data access
    suspend fun exportIcs(): String? {
        val allCourses = courseDao.getAllCourses().first()
        if (allCourses.isEmpty()) return null
        val start = settings.semesterStart.first()
        val weeks = settings.totalWeeks.first()
        return IcsExport.exportToIcs(allCourses, start, weeks, ::getStartTime, ::getEndTime)
    }

    suspend fun exportJson(): String? {
        val allCourses = courseDao.getAllCourses().first()
        if (allCourses.isEmpty()) return null
        return JsonImportExport.exportToJson(allCourses)
    }

    fun saveIcsToDownload(icsContent: String): Boolean {
        return try {
            val context = getApplication<android.app.Application>()
            val fileName = "schedule_export.ics"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/calendar")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri?.let { context.contentResolver.openOutputStream(it)?.use { os -> os.write(icsContent.toByteArray()) } }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                File(dir, fileName).writeText(icsContent)
            }
            true
        } catch (_: Exception) { false }
    }

    fun saveJsonToDownload(jsonContent: String): Boolean {
        return try {
            val context = getApplication<android.app.Application>()
            val fileName = "schedule_export.json"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/json")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri?.let { context.contentResolver.openOutputStream(it)?.use { os -> os.write(jsonContent.toByteArray()) } }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                File(dir, fileName).writeText(jsonContent)
            }
            true
        } catch (_: Exception) { false }
    }

    fun importJson(jsonString: String) {
        viewModelScope.launch {
            when (val result = JsonImportExport.importFromJson(jsonString)) {
                is JsonImportExport.ImportResult.Success -> {
                    try {
                        courseDao.deleteAllCourses()
                        result.courses.forEach { courseDao.insertCourse(it) }
                        _messages.emit(app.getString(R.string.import_done_fmt, result.courses.size))
                    } catch (_: Exception) {
                        _messages.emit(app.getString(R.string.msg_import_fail, app.getString(R.string.import_failed)))
                    }
                }
                is JsonImportExport.ImportResult.Failure -> {
                    val detail = when (result.reason) {
                        JsonImportExport.ImportResult.Reason.NEWER_VERSION ->
                            app.getString(R.string.msg_import_version_newer, result.fileVersion)
                        JsonImportExport.ImportResult.Reason.EMPTY_FILE,
                        JsonImportExport.ImportResult.Reason.NO_COURSES ->
                            app.getString(R.string.msg_import_no_courses)
                        JsonImportExport.ImportResult.Reason.INVALID_COURSES ->
                            app.getString(R.string.msg_import_invalid_courses)
                        JsonImportExport.ImportResult.Reason.MALFORMED ->
                            app.getString(R.string.import_failed)
                    }
                    _messages.emit(app.getString(R.string.msg_import_fail, detail))
                }
            }
        }
    }

    fun saveBitmapToGallery(bitmap: Bitmap): Boolean {
        return ImageExport.saveBitmapToGallery(app, bitmap)
    }

    // --- Login ---

    // ponytail: silent=后台预取，失败时不要把 TokenExpired 覆盖成 Error
    fun refreshCaptcha(clearError: Boolean = true, silent: Boolean = false) {
        _captchaState.value = CaptchaState.Loading
        _captchaText.value = null
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            api.getLoginCode().onSuccess { data ->
                val imgBase64 = data.getImageBase64()
                android.util.Log.d("GdustApi", "Captcha UUID: ${data.uuid}")
                android.util.Log.d("GdustApi", "Captcha image length: ${imgBase64.length}")
                android.util.Log.d("GdustApi", "Captcha image starts with: ${imgBase64.take(50)}")
                _captchaImage.value = imgBase64
                captchaUuid = data.resolveUuid()
                _captchaState.value = CaptchaState.Loaded
                // ponytail: 离线识别验证码，成功就自动填进输入框；失败保持 null，用户照样能手动输
                val ocrOn = settings.captchaOcr.first()
                val text = if (ocrOn) recognizeCaptcha(imgBase64) else null
                _captchaText.value = text
                android.util.Log.d("GdustApi", "Captcha OCR: $text")
                // ponytail: 识别出验证码就不让用户再点一次——过期态下直接自动重登
                if (!text.isNullOrBlank()) maybeAutoRelogin(text)
                // ponytail: 验证码图刷新成功≠错误已读，登录失败的错误文案留着给用户看；只在进登录页/手动点刷新时清
                if (clearError && _loginState.value is LoginState.Error) {
                    _loginState.value = LoginState.LoggedOut
                }
            }.onFailure { e ->
                android.util.Log.e("GdustApi", "Captcha fetch failed: ${e.message}")
                _captchaState.value = CaptchaState.Failed(e.message ?: app.getString(R.string.msg_captcha_fetch_fail))
                if (!silent && _loginState.value !is LoginState.LoggedOut) {
                    _loginState.value = LoginState.Error(e.message ?: app.getString(R.string.msg_captcha_fetch_fail))
                }
            }
        }
    }

    // ponytail: 识别验证码——模型没就绪就当没识别，不让异常影响取码流程
    private suspend fun recognizeCaptcha(imgBase64: String): String? = runCatching {
        if (!com.ty.gkschedule.captcha.CaptchaModel.isReady(app)) {
            android.util.Log.d("GdustApi", "Captcha OCR skipped: model not ready")
            return@runCatching null
        }
        val bytes = android.util.Base64.decode(imgBase64, android.util.Base64.DEFAULT)
        com.ty.gkschedule.captcha.CaptchaOcr.recognize(app, bytes)
    }.getOrNull()

    fun login(studentId: String, password: String, captcha: String) {
        android.util.Log.d("GdustApi", "login() called: sid=$studentId, captcha=$captcha, uuid=$captchaUuid")
        _loginState.value = LoginState.Loading
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            android.util.Log.d("GdustApi", "login: starting API call on IO thread")
            api.login(studentId, password, captcha, captchaUuid)
                .onSuccess { user ->
                    android.util.Log.d("GdustApi", "login SUCCESS: ${user.realName}, id=${user.id}")
                    // 手动登录成功 → 自动重登的失败计数清零
                    autoLoginAttempts = 0
                    savedStudentId = studentId
                    _savedStudentIdFlow.value = studentId
                    _loginState.value = LoginState.Success(user.realName.ifEmpty { studentId }, studentId)
                    // Fetch user info for department
                    try {
                        val userInfo = api.getUserInfo().getOrNull()
                        settings.saveLoginInfo(user.token, studentId, user.realName, userInfo?.deptName ?: "")
                    } catch (_: Exception) {
                        settings.saveLoginInfo(user.token, studentId, user.realName)
                    }
                    // Save encrypted credentials for auto-relogin
                    CredentialStore.save(app, studentId, password)
                    // Save CAS ticket for exam schedule access
                    settings.saveCasTicket(api.getCasTicket())
                    importFromSchool(studentId)
                }
                .onFailure { e ->
                    android.util.Log.e("GdustApi", "login FAILED: ${e.message}", e)
                    _loginState.value = LoginState.Error(friendlyLoginError(e.message))
                    refreshCaptcha(clearError = false)
                }
        }
    }

    private suspend fun importFromSchool(jobNumber: String) {
        try {
            android.util.Log.d("GdustApi", "importFromSchool: fetching courses for $jobNumber")

            // Get semester info first
            val calendar = api.getSchoolCalendar(jobNumber).getOrNull()
            if (calendar != null && calendar.startTime.isNotEmpty()) {
                settings.setSemesterStart(LocalDate.parse(calendar.startTime))
                if (calendar.allWeek > 0) settings.setTotalWeeks(calendar.allWeek)
            }
            val weeks = calendar?.allWeek ?: 20

            // Fetch courses for ALL weeks
            val allRemoteCourses = mutableListOf<com.ty.gkschedule.api.RemoteCourse>()
            for (week in 1..weeks) {
                try {
                    val weekCourses = api.getStudentCourse(jobNumber, week = "$week", year = calendar?.year ?: "", semester = calendar?.semester ?: "").getOrThrow()
                    allRemoteCourses.addAll(weekCourses)
                } catch (e: Exception) {
                    android.util.Log.w("GdustApi", "Failed to fetch week $week: ${e.message}")
                }
            }
            android.util.Log.d("GdustApi", "importFromSchool: got ${allRemoteCourses.size} total courses across $weeks weeks")

            if (allRemoteCourses.isEmpty()) {
                _loginState.value = LoginState.ImportResult(0)
                return
            }

            // Convert and save — preserve manually edited courses
            val courses = CourseImporter.convertRemoteCourses(allRemoteCourses)
            // Safe sync: only delete remote courses, preserve local (manually edited)
            // ponytail: 回填签到 ID 与隐藏状态——教务数据没有这些本地字段
            val merged = CourseImporter.preserveLocalState(courses, courseDao.getAllCoursesOnce())
            courseDao.deleteRemoteCourses()
            merged.forEach { c -> courseDao.insertCourse(c) }
            // No longer need to re-insert manual courses — they were never deleted
            // (deleteRemoteCourses only removes isManuallyEdited=0 rows)

            _loginState.value = LoginState.ImportResult(courses.size)
        } catch (e: Exception) {
            _loginState.value = LoginState.Error(app.getString(R.string.msg_import_fail, e.message))
        }
    }

    // Public refresh — re-fetch courses using saved token
    // manual=true 走限频：每分钟最多 2 次，超出只提示、不发请求
    fun refreshFromSchool(manual: Boolean = false) {
        if (manual && !allowManualRefresh()) {
            viewModelScope.launch {
                _messages.emit(app.getString(refreshTooFrequentMessages.random()))
            }
            return
        }
        android.util.Log.d("GdustApi", "refreshFromSchool: hasToken=${api.hasToken()}, sid=$savedStudentId")
        if (!api.hasToken() || savedStudentId.isEmpty()) {
            _isRefreshing.value = true
            viewModelScope.launch {
                _messages.emit(app.getString(R.string.msg_login_required))
                _isRefreshing.value = false
            }
            return
        }
        _isRefreshing.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val calendar = api.getSchoolCalendar(savedStudentId).getOrNull()
                val year = calendar?.year ?: ""
                val semester = calendar?.semester ?: ""
                val weeks = calendar?.allWeek ?: totalWeeks.first()

                val remoteCourses = mutableListOf<com.ty.gkschedule.api.RemoteCourse>()
                var failedWeeks = 0
                for (week in 1..weeks) {
                    try {
                        val result = api.getStudentCourse(savedStudentId, week = "$week", year = year, semester = semester)
                        result.onSuccess { list ->
                            remoteCourses.addAll(list)
                        }.onFailure { e ->
                            if (isTokenExpired(e.message)) {
                                handleTokenExpired()
                                return@launch
                            }
                            failedWeeks++
                            android.util.Log.w("GdustApi", "refreshFromSchool: week $week failed: ${e.message}")
                        }
                    } catch (e: Exception) {
                        if (isTokenExpired(e.message)) {
                            handleTokenExpired()
                            return@launch
                        }
                        failedWeeks++
                        android.util.Log.w("GdustApi", "refreshFromSchool: week $week failed: ${e.message}")
                    }
                }
                if (failedWeeks > 0) {
                    _messages.emit(app.getString(R.string.msg_sync_incomplete))
                    return@launch
                }
                if (remoteCourses.isNotEmpty()) {
                    val newCourses = CourseImporter.convertRemoteCourses(remoteCourses)
                    val existingCourses = courseDao.getAllCourses().first()
                    val manualCourses = existingCourses.filter { it.isManuallyEdited }
                    
                    // Smart diff: compare by name+day+startPeriod+weekRange
                    val existingKeys = existingCourses.filter { !it.isManuallyEdited }.map {
                        "${it.name}|${it.dayOfWeek}|${it.startPeriod}|${it.weekRange}"
                    }.toSet()
                    val newKeys = newCourses.map {
                        "${it.name}|${it.dayOfWeek}|${it.startPeriod}|${it.weekRange}"
                    }.toSet()
                    
                    val hasChanges = existingKeys != newKeys || 
                        newCourses.any { newC ->
                            val old = existingCourses.find { 
                                it.name == newC.name && it.dayOfWeek == newC.dayOfWeek && 
                                it.startPeriod == newC.startPeriod && it.weekRange == newC.weekRange 
                            }
                            old == null || old.teacher != newC.teacher || old.classroom != newC.classroom || old.periods != newC.periods
                        }
                    
                    if (hasChanges) {
                        // Safe sync: only delete remote courses, preserve local
                        // Capture ALL hidden course names (both manual and remote)
                        val merged = CourseImporter.preserveLocalState(newCourses, existingCourses)
                        courseDao.deleteRemoteCourses()
                        merged.forEach { c -> courseDao.insertCourse(c) }
                        _messages.emit(app.getString(R.string.msg_courses_updated, newCourses.size))
                    } else {
                        _messages.emit(app.getString(R.string.msg_no_changes))
                    }
                }
            } catch (e: Exception) {
                if (isTokenExpired(e.message)) {
                    handleTokenExpired()
                } else {
                    _messages.emit(app.getString(R.string.msg_refresh_fail, e.message ?: app.getString(R.string.msg_net_generic)))
                }
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    /** 手动刷新滑动窗口限频：窗口内已有 2 次则拒绝并返回 false。 */
    private fun allowManualRefresh(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        while (manualRefreshTimestamps.isNotEmpty() &&
            now - manualRefreshTimestamps.first() >= manualRefreshWindowMs
        ) {
            manualRefreshTimestamps.removeFirst()
        }
        if (manualRefreshTimestamps.size >= manualRefreshLimit) return false
        manualRefreshTimestamps.addLast(now)
        return true
    }

    private fun isTokenExpired(message: String?): Boolean {
        return message?.contains("离线") == true || message?.contains("重新登录") == true || message?.contains("token", ignoreCase = true) == true
    }

    // ponytail: 后端msg是英文/代码+堆栈拼盘，前端只做关键字映射；未知原文截断200字兜底
    private fun friendlyLoginError(raw: String?): String {
        if (raw.isNullOrBlank()) return app.getString(R.string.msg_login_retry)
        val lower = raw.lowercase()
        return when {
            "captcha" in lower || "code" in lower && ("wrong" in lower || "invalid" in lower || "error" in lower) ||
                "验证码" in raw -> app.getString(R.string.msg_captcha_wrong)
            "password" in lower || "密码" in raw -> app.getString(R.string.msg_password_wrong)
            "account" in lower || "username" in lower || "loginname" in lower ||
                "账号" in raw || "用户不存在" in raw -> app.getString(R.string.msg_account_wrong)
            "ticket" in lower -> app.getString(R.string.msg_ticket_invalid)
            "token" in lower -> app.getString(R.string.msg_session_expired_relogin)
            "timeout" in lower || "connect" in lower || "network" in lower ||
                "网络" in raw || "超时" in raw -> app.getString(R.string.msg_network_error)
            else -> raw.take(200)
        }
    }

    private suspend fun handleTokenExpired() {
        _isRefreshing.value = false
        // Only clear the API token, keep saved studentId for re-login
        api.setToken("")
        settings.markTokenExpired()
        _loginState.value = LoginState.TokenExpired
        notifyExpiredIfNeeded()
        prefetchCaptchaForRelogin()
    }

    /**
     * ponytail: “登录已过期，请快速登录”只在验证码识别关掉、且开着启动自动同步时提示；
     * 识别开着的时候由自动重登链路自己发“正在尝试自动登录”，不重复打扰。
     */
    private suspend fun notifyExpiredIfNeeded() {
        if (!settings.captchaOcr.first() && settings.autoSyncOnStart.first()) {
            _messages.emit(app.getString(R.string.msg_session_expired_quick))
        }
    }

    /**
     * ponytail: 会话过期时若开了自动识别，先把新验证码取回并识别好，重登框打开即有结果。
     * 关掉开关就完全不预取，登录页/重登框仍然能手输。
     */
    private suspend fun prefetchCaptchaForRelogin() {
        if (settings.captchaOcr.first()) refreshCaptcha(clearError = false, silent = true)
    }

    // ponytail: 自动重登连续失败上限——3 次都过不了就退回手动，别把验证码刷成死循环
    private val autoLoginMaxAttempts = 3
    private var autoLoginAttempts = 0
    private val autoLoginLock = Any()
    private var autoLoginInFlight = false
    // ponytail: 手动登录页临时关掉自动重登，避免用户主动登录时被抢先顶掉页面
    @Volatile private var autoLoginSuppressed = false

    fun suppressAutoLogin(suppress: Boolean) { autoLoginSuppressed = suppress }

    /**
     * 过期态 + 识别出验证码 → 自动重登。只读本地加密凭据，没凭据就退回手动。
     * 尝试次数只在失败时累加；手动登录成功会清零。
     */
    private fun maybeAutoRelogin(captcha: String) {
        if (autoLoginSuppressed) return
        if (_loginState.value !is LoginState.TokenExpired) return
        if (autoLoginAttempts >= autoLoginMaxAttempts) return
        synchronized(autoLoginLock) {
            if (autoLoginInFlight) return
            autoLoginInFlight = true
        }
        autoLoginAttempts++
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val sid = CredentialStore.loadStudentId(app).first()
                val pwd = CredentialStore.loadPassword(app).first()
                if (sid.isEmpty() || pwd.isEmpty()) {
                    autoLoginAttempts = 0
                    _loginState.value = LoginState.Error(app.getString(R.string.msg_no_credentials))
                    _messages.emit(app.getString(R.string.msg_no_credentials))
                    return@launch
                }
                android.util.Log.d("GdustApi", "Auto relogin attempt $autoLoginAttempts/$autoLoginMaxAttempts")
                _messages.emit(app.getString(if (autoLoginAttempts == 1) R.string.msg_auto_login_trying else R.string.msg_auto_login_retry))
                quickRelogin(captcha, auto = true)
            } finally {
                synchronized(autoLoginLock) { autoLoginInFlight = false }
            }
        }
    }

    /**
     * Quick re-login: only needs captcha. Credentials are stored encrypted.
     */
    /**
     * WebView login: called when CAS redirects to portal with loginCode.
     */
    fun webViewLogin(loginCode: String) {
        _loginState.value = LoginState.Loading
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Use the loginCode (which is the ticket) to get portal token
                api.checkTicket(loginCode).getOrNull()
                val user = api.portalLogin(loginCode).getOrThrow()
                savedStudentId = user.id
                _savedStudentIdFlow.value = user.id
                _loginState.value = LoginState.Success(user.realName.ifEmpty { user.id }, user.id)
                try {
                    val userInfo = api.getUserInfo().getOrNull()
                    settings.saveLoginInfo(user.token, user.id, user.realName, userInfo?.deptName ?: "")
                } catch (_: Exception) {
                    settings.saveLoginInfo(user.token, user.id, user.realName)
                }
                settings.clearTokenExpired()
                importFromSchool(user.id)
            } catch (e: Exception) {
                _loginState.value = LoginState.Error(app.getString(R.string.msg_login_fail, e.message))
            }
        }
    }

    fun quickRelogin(captcha: String, auto: Boolean = false) {
        _loginState.value = LoginState.Loading
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Load saved credentials
            val sid = CredentialStore.loadStudentId(app).first()
            val pwd = CredentialStore.loadPassword(app).first()
            if (sid.isEmpty() || pwd.isEmpty()) {
                _loginState.value = LoginState.Error(app.getString(R.string.msg_no_credentials))
                return@launch
            }
            api.login(sid, pwd, captcha, captchaUuid)
                .onSuccess { user ->
                    applyLoggedIn(user.token, sid, user.realName)
                    examReloginAttempts = 0
                    // 成功就收掉考试页的重登框，主界面的弹窗由 UI 观察登录态关闭
                    _showExamReloginDialog.value = false
                    if (auto) {
                        _messages.emit(app.getString(R.string.msg_auto_login_success))
                        // ponytail: 自动登录成功后，若开了“启动时自动同步”就补一次课程同步
                        val autoSync = settings.autoSyncOnStart.first()
                        android.util.Log.d("GdustApi", "Auto relogin success, autoSyncOnStart=$autoSync")
                        if (autoSync) refreshFromSchool()
                    } else {
                        importFromSchool(sid)
                    }
                    // Auto-retry exam query if it was the reason for re-login
                    if (pendingExamRetry) {
                        pendingExamRetry = false
                        kotlinx.coroutines.delay(500)
                        refreshExamSchedule()
                    }
                }
                .onFailure { e ->
                    if (isTokenExpired(e.message)) {
                        handleTokenExpired()
                    } else if (auto) {
                        if (autoLoginAttempts >= autoLoginMaxAttempts) {
                            // 3 次都没过 → 退回手动，验证码仍然自动刷新/识别好
                            _loginState.value = LoginState.Error(app.getString(R.string.msg_auto_login_failed))
                            _messages.emit(app.getString(R.string.msg_auto_login_failed))
                        } else {
                            // 保持过期态，下一张验证码识别后继续自动尝试（提示由重试逻辑发）
                            _loginState.value = LoginState.TokenExpired
                        }
                        refreshCaptcha(clearError = false)
                    } else {
                        _loginState.value = LoginState.Error(friendlyLoginError(e.message))
                        refreshCaptcha(clearError = false)
                    }
                }
        }
    }

    // ponytail: 登录成功的统一收尾——身份/token 落盘 + CAS 票据（考试页 901 靠它）
    private suspend fun applyLoggedIn(token: String, sid: String, realName: String) {
        autoLoginAttempts = 0
        savedStudentId = sid
        _savedStudentIdFlow.value = sid
        _loginState.value = LoginState.Success(realName.ifEmpty { sid }, sid)
        try {
            val userInfo = api.getUserInfo().getOrNull()
            settings.saveLoginInfo(token, sid, realName, userInfo?.deptName ?: "")
        } catch (_: Exception) {
            settings.saveLoginInfo(token, sid, realName)
        }
        settings.clearTokenExpired()
        settings.saveCasTicket(api.getCasTicket())
    }

    // ponytail: 考试页 901 专用重登——不先弹框，取码→识别→登录自动重试；
    // 3 次都过不了（或没凭据/识别不出来）才弹手填框，框里带一张新码
    private val examReloginMaxAttempts = 3
    private var examReloginAttempts = 0
    private var examReloginInFlight = false
    private val examReloginLock = Any()

    private fun startExamAutoRelogin() {
        if (autoLoginSuppressed) {
            _showExamReloginDialog.value = true
            refreshCaptcha(clearError = false)
            return
        }
        synchronized(examReloginLock) {
            if (examReloginInFlight) return
            examReloginInFlight = true
        }
        // ponytail: 拉取失败触发的重登也要算在同一次"获取"里，转圈直到重登+重拉全部结束
        beginExamLoading()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // ponytail: 自动识别开关关掉（或模型没下载）就不该"自动重登"——没有能提交的验证码，
                // 直接取一张新码弹框让用户手输，也别白刷三次
                val ocrReady = settings.captchaOcr.first() &&
                    com.ty.gkschedule.captcha.CaptchaModel.isReady(app)
                if (!ocrReady) {
                    _showExamReloginDialog.value = true
                    refreshCaptcha(clearError = false)
                    return@launch
                }
                while (examReloginAttempts < examReloginMaxAttempts) {
                    examReloginAttempts++
                    android.util.Log.d("GdustApi", "Exam auto relogin attempt $examReloginAttempts/$examReloginMaxAttempts")
                    _messages.emit(app.getString(if (examReloginAttempts == 1) R.string.msg_auto_login_trying else R.string.msg_auto_login_retry))

                    val code = api.getLoginCode().getOrNull()
                    if (code == null) {
                        kotlinx.coroutines.delay(800)
                        continue
                    }
                    val imgBase64 = code.getImageBase64()
                    captchaUuid = code.resolveUuid()
                    _captchaImage.value = imgBase64
                    _captchaState.value = CaptchaState.Loaded
                    val text = if (settings.captchaOcr.first()) recognizeCaptcha(imgBase64) else null
                    _captchaText.value = text
                    if (text.isNullOrBlank()) {
                        kotlinx.coroutines.delay(400)
                        continue
                    }
                    val sid = CredentialStore.loadStudentId(app).first()
                    val pwd = CredentialStore.loadPassword(app).first()
                    if (sid.isEmpty() || pwd.isEmpty()) {
                        _messages.emit(app.getString(R.string.msg_no_credentials))
                        break
                    }
                    val result = api.login(sid, pwd, text, captchaUuid)
                    val user = result.getOrNull()
                    if (user != null) {
                        applyLoggedIn(user.token, sid, user.realName)
                        pendingExamRetry = false
                        _showExamReloginDialog.value = false
                        _messages.emit(app.getString(R.string.msg_auto_login_success))
                        kotlinx.coroutines.delay(300)
                        refreshExamSchedule()
                        return@launch
                    }
                    val err = result.exceptionOrNull()?.message ?: ""
                    android.util.Log.w("GdustApi", "Exam auto relogin failed: $err")
                    if (isTokenExpired(err)) handleTokenExpired()
                    kotlinx.coroutines.delay(600)
                }
                // 到底了：交回手动，验证码仍然自动取好+识别好
                _messages.emit(app.getString(R.string.msg_auto_login_failed))
                _showExamReloginDialog.value = true
                refreshCaptcha(clearError = false)
            } finally {
                synchronized(examReloginLock) { examReloginInFlight = false }
                endExamLoading()
            }
        }
    }

    // Exam schedule — backed by Room DB (single source of truth)
    private val _examLoading = MutableStateFlow(false)
    val examLoading: StateFlow<Boolean> = _examLoading
    // ponytail: 获取和自动重登共用转圈——嵌套时用计数，别让内层 finally 提前把转圈关掉
    private val examLoadingCount = AtomicInteger(0)
    private fun beginExamLoading() {
        examLoadingCount.incrementAndGet()
        _examLoading.value = true
    }
    private fun endExamLoading() {
        if (examLoadingCount.decrementAndGet() <= 0) {
            examLoadingCount.set(0)
            _examLoading.value = false
        }
    }
    // ponytail: 学年/学期由手机时间算出来做初值——进考试页就该是匹配当前日期的值，
    // 不能等 UI 的 LaunchedEffect（会被 init 里恢复的缓存值覆盖，或被异步 DataStore 读到后冲掉）
    private val _examYear = MutableStateFlow(currentExamAcademicYear())
    val examYear: StateFlow<String> = _examYear
    private val _examSemester = MutableStateFlow(currentExamSemester())
    val examSemester: StateFlow<String> = _examSemester
    private val _showExamReloginDialog = MutableStateFlow(false)
    val showExamReloginDialog: StateFlow<Boolean> = _showExamReloginDialog
    private var pendingExamRetry = false

    fun setExamYear(year: String) { _examYear.value = year }
    fun setExamSemester(semester: String) { _examSemester.value = semester }

    /** 8 月起算新学年：8-12 月用 Y，次年 1-7 月用 Y-1 */
    private fun currentExamAcademicYear(): String {
        val now = java.time.LocalDate.now()
        val startYear = if (now.monthValue >= 8) now.year else now.year - 1
        return "$startYear-${startYear + 1}"
    }

    /** 第一学期 8 月-次年 1 月，第二学期 2-7 月 */
    private fun currentExamSemester(): String =
        if (java.time.LocalDate.now().monthValue in 2..7) "2" else "1"

    fun refreshExamSchedule() {
        beginExamLoading()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Auto-detect academic year if not set
                val yearStr = _examYear.value.ifEmpty { currentExamAcademicYear() }
                val semester = _examSemester.value.ifEmpty { currentExamSemester() }
                if (_examYear.value.isEmpty()) _examYear.value = yearStr
                if (_examSemester.value.isEmpty()) _examSemester.value = semester

                // Extract start year from "2025-2026" format
                val year = yearStr.substringBefore("-")
                android.util.Log.d("GdustApi", "refreshExamSchedule: yearStr=$yearStr, year=$year, semester=$semester")
                val result = api.getExamSchedule(year, semester)
                result.onSuccess { exams ->
                    // Convert API ExamInfo to ExamEntity and persist to DB
                    val entities = exams.map { e ->
                        com.ty.gkschedule.data.ExamEntity(
                            courseName = e.kcmc,
                            examDate = e.getExamDate(),
                            examTimeRange = e.getExamTimeRange(),
                            classroom = e.cdmc,
                            campus = e.cdxqmc,
                            examMethod = e.ksfs,
                            courseCode = e.kch,
                            credits = e.xf,
                            yearName = e.xnmc,
                            semesterName = e.xqmmc,
                            teacherInfo = e.jsxx
                        )
                    }
                    // Only delete remote exams, preserve local (manually added) exams
                    examDao.deleteRemoteExams()
                    examDao.insertAll(entities)
                    // 拉取成功说明重登已彻底恢复，下次 901 重新给 3 次机会
                    examReloginAttempts = 0
                    _messages.emit(app.getString(R.string.msg_exam_fetched, entities.size))
                }.onFailure { e ->
                    val msg = e.message ?: ""
                    if (msg.contains("901") || msg.contains("认证失败") || msg.contains("未登录") ||
                        msg.contains("auth failed", ignoreCase = true) || msg.contains("not logged in", ignoreCase = true)) {
                        android.util.Log.d("GdustApi", "Exam auth failed (901), auto relogin")
                        pendingExamRetry = true
                        // 先别弹框：自动识别+自动重登，失败 3 次才让用户手填
                        _showExamReloginDialog.value = false
                        startExamAutoRelogin()
                    } else {
                        _messages.emit(app.getString(R.string.msg_exam_fetch_fail, msg))
                    }
                }
            } catch (e: Exception) {
                _messages.emit(app.getString(R.string.msg_exam_fetch_fail, e.message))
            } finally {
                endExamLoading()
            }
        }
    }

    fun dismissExamReloginDialog() {
        _showExamReloginDialog.value = false
    }

    fun saveExams(exams: List<com.ty.gkschedule.data.ExamEntity>) {
        viewModelScope.launch { examDao.insertAll(exams) }
    }

    suspend fun getExamById(id: Long): ExamEntity? = examDao.getExamById(id)

    fun deleteExamById(id: Long) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                examDao.deleteExamById(id)
            }
        }
    }

    fun logout() {
        _loginState.value = LoginState.LoggedOut
        autoLoginAttempts = 0
        _captchaImage.value = null
        _captchaState.value = CaptchaState.Idle
        _captchaText.value = null
        captchaUuid = ""
        savedStudentId = ""
        _savedStudentIdFlow.value = ""
        api.setToken("")
        viewModelScope.launch { settings.clearLoginInfo() }
    }

    fun clearLoginError() {
        if (_loginState.value is LoginState.Error) {
            _loginState.value = LoginState.LoggedOut
        }
    }
}

sealed class CaptchaState {
    data object Idle : CaptchaState()
    data object Loading : CaptchaState()
    data object Loaded : CaptchaState()
    data class Failed(val message: String) : CaptchaState()
}

sealed class LoginState {
    data object LoggedOut : LoginState()
    data object Loading : LoginState()
    data class Success(val name: String, val studentId: String) : LoginState()
    data class Error(val message: String) : LoginState()
    data class ImportResult(val count: Int) : LoginState()
    data object TokenExpired : LoginState()
}
