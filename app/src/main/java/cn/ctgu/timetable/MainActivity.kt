package cn.ctgu.timetable

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import cn.ctgu.timetable.school.SchoolViewModel

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        val model = ViewModelProvider(this)[SchoolViewModel::class.java]
        // 后台待久了 WAF Cookie 会过期，回到前台先重新预热一次再自动同步
        model.warmupSession()
        model.checkAutomaticSync()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val model = ViewModelProvider(this)[SchoolViewModel::class.java]
        setContent {
            TimetableHome(model)
        }
    }
}
