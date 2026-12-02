package cn.ctgu.timetable

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 「教务」页签不再内嵌门户网页（部分机型 WebView 上学校页面的按钮点不动），
 * 改为我们自己的入口：用独立窗口打开门户，并提供退出重登。
 */
@Composable
internal fun PortalTab(
    visible: Boolean,
    onOpenPortal: () -> Unit,
    onRelogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("教务门户", fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, color = palette.textPrimary)
            Text(
                "课表、成绩、考试和空教室都直接从教务系统读取。需要核对原始页面时，用下面的按钮在系统浏览器里打开学校教务网页（登录态独立）。",
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = palette.textSecondary,
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.bgSurface,
                border = BorderStroke(0.6.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_building),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(30.dp),
                    )
                    Text("三峡大学教务系统", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    Text(
                        "jwxt.ctgu.edu.cn · 建议在校园网或 WebVPN 下打开",
                        fontSize = 12.sp,
                        color = palette.textMuted,
                    )
                    Button(
                        onClick = onOpenPortal,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    ) { Text("用浏览器打开教务网页", color = Color.White, fontWeight = FontWeight.Bold) }
                }
            }
            Text(
                "登录失效或接口提示「安全校验未通过」时，先点「重新登录」，在网页里重新登录一次，再回到课表同步。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = palette.textMuted,
            )
            OutlinedButton(
                onClick = onRelogin,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("退出并重新登录", fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(8.dp))
        }
    }
}
