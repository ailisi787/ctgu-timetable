package cn.ctgu.timetable

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import cn.ctgu.timetable.school.SchoolViewModel

class MainActivity : ComponentActivity() {
    private val keepAlive = Handler(Looper.getMainLooper())
    private val keepAliveTask = object : Runnable {
        override fun run() {
            // 前台每 10 分钟重新加载一次课表页，既刷新 WAF Cookie，也让教务会话有活动
            ViewModelProvider(this@MainActivity)[SchoolViewModel::class.java].warmupSession()
            keepAlive.postDelayed(this, 10 * 60 * 1000L)
        }
    }

    override fun onResume() {
        super.onResume()
        val model = ViewModelProvider(this)[SchoolViewModel::class.java]
        // 后台待久了 WAF Cookie 会过期，回到前台先重新预热一次再自动同步
        model.warmupSession()
        model.checkAutomaticSync()
        keepAlive.removeCallbacks(keepAliveTask)
        keepAlive.postDelayed(keepAliveTask, 10 * 60 * 1000L)
    }

    override fun onPause() {
        keepAlive.removeCallbacks(keepAliveTask)
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 自己添加的课程/事件：课前 15 分钟的本地提醒
        CourseReminders.ensureScheduled(this)
        // 雨课堂作业/考试后台定期同步；教务会话后台保活
        HomeworkSync.schedule(this)
        cn.ctgu.timetable.school.SessionKeepAlive.schedule(this)
        val model = ViewModelProvider(this)[SchoolViewModel::class.java]
        setContent {
            TimetableHome(model)
        }
    }
}
