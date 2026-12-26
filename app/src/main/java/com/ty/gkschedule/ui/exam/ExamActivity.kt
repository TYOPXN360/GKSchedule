package com.ty.gkschedule.ui.exam

import android.content.Context
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ty.gkschedule.ScheduleViewModel
import com.ty.gkschedule.data.ExamEntity
import com.ty.gkschedule.ui.theme.GKScheduleTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.firstOrNull

// ponytail: 考试页独立Activity，返回走系统级预测动画；新增/编辑在内部状态切换，不进NavHost
class ExamActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialExamId = intent.getLongExtra("examId", -1L)
        // ponytail: Android 17(LOS24)窗口级模糊对第三方App不可用——重登录Dialog只靠卡片tint，
        // 不再设FLAG_BLUR_BEHIND/窗口透明（源码确认 isTranslucent 不满足时 DecorView 直接置0）

        setContent {
            val vm: ScheduleViewModel = viewModel()
            val scope = rememberCoroutineScope()
            val context = this
            val darkMode by vm.darkMode.collectAsState(initial = "system")
            val blurEffect by vm.blurEffect.collectAsState(initial = false)

            GKScheduleTheme(darkTheme = darkMode) {
                val examList by vm.examList.collectAsState(initial = emptyList())
                val courses by vm.courses.collectAsState(initial = emptyList())
                val semesterStart by vm.semesterStart.collectAsState(initial = java.time.LocalDate.now())
                val examLoading by vm.examLoading.collectAsState()
                val examYear by vm.examYear.collectAsState()
                val examSemester by vm.examSemester.collectAsState()
                val showExamReloginDialog by vm.showExamReloginDialog.collectAsState()
                val captchaImage by vm.captchaImage.collectAsState()
                val captchaState by vm.captchaState.collectAsState()
                val captchaText by vm.captchaText.collectAsState()
                val colorEngine by vm.colorEngine.collectAsState(initial = 0)
                val colorGroupMode by vm.colorGroupMode.collectAsState(initial = 2)
                val examLookaheadWeeks by vm.examLookaheadWeeks.collectAsState(initial = 1)
                val showExamSchedule by vm.showExamSchedule.collectAsState(initial = false)
                val diffColorPerWeek by vm.diffColorPerWeek.collectAsState(initial = false)
                val selectedWeek by vm.selectedWeek.collectAsState()

                // ponytail: 获取数据的所有反馈（自动重登进度/成功条数/失败原因）走这个消息流，
                // 独立Activity必须自己收，否则 emit 出来没人展示
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    vm.messages.collect { message ->
                        snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
                    }
                }

                var editingExam by remember { mutableStateOf<ExamEntity?>(null) }
                var creating by remember { mutableStateOf(initialExamId == 0L) }

                LaunchedEffect(examList, initialExamId) {
                    if (initialExamId > 0) editingExam = examList.find { it.id == initialExamId }
                }

                // ponytail: 添加/编辑走独立ExamEditActivity（SubSettings同款），本页只留列表
                ExamScreen(
                        exams = examList,
                        colorCourses = courses,
                        customExams = emptyList(),
                        isLoading = examLoading,
                        semesterStart = semesterStart,
                        examYear = examYear,
                        examSemester = examSemester,
                        colorEngine = colorEngine,
                        colorGroupMode = colorGroupMode,
                        examLookaheadWeeks = examLookaheadWeeks,
                        showExamSchedule = showExamSchedule,
                        onShowExamScheduleChange = { vm.setShowExamSchedule(it) },
                        onExamLookaheadWeeksChange = { vm.setExamLookaheadWeeks(it) },
                        onAddExam = { context.startActivity(android.content.Intent(context, ExamEditActivity::class.java)) },
                        onEditExam = { context.startActivity(android.content.Intent(context, ExamEditActivity::class.java).apply { putExtra("examId", it.id) }) },
                        getStartTime = { vm.getStartTime(it) },
                        getEndTime = { vm.getEndTime(it) },
                        currentWeek = selectedWeek,
                        diffColorPerWeek = diffColorPerWeek,
                        showReloginDialog = showExamReloginDialog,
                        captchaImageBase64 = captchaImage,
                        captchaState = captchaState,
                        captchaText = captchaText,
                        onYearChange = { vm.setExamYear(it) },
                        onSemesterChange = { vm.setExamSemester(it) },
                        onRefresh = { vm.refreshExamSchedule() },
                        onDismissRelogin = { vm.dismissExamReloginDialog() },
                        onRefreshCaptcha = { vm.refreshCaptcha() },
                        onQuickRelogin = { cap -> vm.quickRelogin(cap) },
                        snackbarHostState = snackbarHostState,
                        onBack = { finish() },
                        blurEnabled = blurEffect
                    )
            }
        }
    }
}
