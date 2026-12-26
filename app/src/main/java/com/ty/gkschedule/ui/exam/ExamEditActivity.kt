package com.ty.gkschedule.ui.exam

import com.ty.gkschedule.R
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ty.gkschedule.ScheduleViewModel
import com.ty.gkschedule.data.ExamEntity
import com.ty.gkschedule.ui.theme.GKScheduleTheme
import java.time.LocalDate

// ponytail: 考试添加/编辑独立Activity——Lineage SubSettings同款，系统管返回+预测动画
class ExamEditActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val examId = intent.getLongExtra("examId", -1L)

        setContent {
            val vm: ScheduleViewModel = viewModel()
            val darkMode by vm.darkMode.collectAsState(initial = "system")
            val blurEffect by vm.blurEffect.collectAsState(initial = false)

            GKScheduleTheme(darkTheme = darkMode) {
                val examList by vm.examList.collectAsState(initial = emptyList())
                val semesterStart by vm.semesterStart.collectAsState(initial = LocalDate.now())
                var editingExam by remember { mutableStateOf<ExamEntity?>(null) }
                var loaded by remember { mutableStateOf(false) }

                LaunchedEffect(examId) {
                    editingExam = if (examId > 0) {
                        // ponytail: 先读内存列表（快），miss 再查库（跨 Activity 时 collect 还没吐数据）
                        examList.find { it.id == examId } ?: vm.getExamById(examId)
                    } else null
                    loaded = true
                }
                // DB 后到时补一次，避免 collect 晚到导致空表单
                LaunchedEffect(examList) {
                    if (examId > 0 && editingExam == null) {
                        examList.find { it.id == examId }?.let {
                            editingExam = it
                            loaded = true
                        }
                    }
                }

                // ponytail: key(id)重建——remember只读一次exam，空表单先闪后填；id就绪才建对
                if (loaded || examId <= 0) {
                    key(editingExam?.id) {
                        ExamEditScreen(
                            exam = editingExam,
                            semesterStart = semesterStart,
                            onSave = { entities ->
                                vm.saveExams(entities)
                                android.widget.Toast.makeText(this, getString(R.string.exams_imported_fmt, entities.size), android.widget.Toast.LENGTH_SHORT).show()
                                finish()
                            },
                            onDelete = { entity ->
                                vm.deleteExamById(entity.id)
                                finish()
                            },
                            onBack = { finish() },
                            blurEnabled = blurEffect
                        )
                    }
                }
            }
        }
    }
}
