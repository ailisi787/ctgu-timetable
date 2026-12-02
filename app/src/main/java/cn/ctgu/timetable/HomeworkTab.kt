package cn.ctgu.timetable

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray

private const val YUKETANG_HOME = "https://changjiang.yuketang.cn/"
private const val YUKETANG_HOST = "changjiang.yuketang.cn"

private const val SCRAPE_SCRIPT = """
(function(){
  try{
    var re=/(20\d{2}[-\/.]\d{1,2}[-\/.]\d{1,2}(?:\s+\d{1,2}:\d{2})?)|(\d{1,2}月\d{1,2}日(?:\s*\d{1,2}:\d{2})?)|((?:今天|明天|后天)(?:\s*\d{1,2}:\d{2})?)/;
    var nodes=[].slice.call(document.querySelectorAll('div,li,a,section,article'));
    var out=[],seen={};
    for(var i=0;i<nodes.length;i++){
      var el=nodes[i];
      if(el.offsetParent===null) continue;
      var t=(el.innerText||'').replace(/\s+/g,' ').trim();
      if(!t||t.length>220) continue;
      if(!re.test(t)) continue;
      var childHas=false;
      for(var j=0;j<el.children.length;j++){
        var ct=(el.children[j].innerText||'').trim();
        if(re.test(ct)){childHas=true;break;}
      }
      if(childHas) continue;
      var a=el.closest?el.closest('a'):null;
      var key=t.slice(0,90);
      if(seen[key]) continue;
      seen[key]=1;
      out.push({text:t,href:(a&&a.href)?a.href:location.href,page:document.title||''});
      if(out.length>=50) break;
    }
    return JSON.stringify(out);
  }catch(e){ return '[]'; }
})()
"""

/**
 * 「作业」页签：内嵌长江雨课堂网页（微信扫码登录），
 * 打开作业/待办列表后点「导入本页」，把页面上的作业和截止时间存到本地。
 */
@Composable
internal fun HomeworkTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val palette = LocalAppPalette.current
    val store = remember { HomeworkStore(context.applicationContext) }
    var items by remember { mutableStateOf(store.load()) }
    var showWeb by rememberSaveable { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var loggedIn by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun refreshLoginState() {
        val cookie = CookieManager.getInstance().getCookie("https://$YUKETANG_HOST") ?: ""
        loggedIn = cookie.contains("sessionid") || cookie.contains("university_id")
    }

    message?.let { text ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { message = null },
            title = { Text("提示") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("知道了") } },
        )
    }

    if (showWeb) {
        Column(modifier.fillMaxSize().background(palette.bgPage)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    showWeb = false
                    refreshLoginState()
                }) { Text("返回清单") }
                Text(
                    if (loggedIn) "雨课堂" else "雨课堂 · 请扫码登录",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    color = if (loggedIn) palette.textPrimary else palette.accent,
                )
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(web?.url ?: YUKETANG_HOME))
                            )
                        }
                    },
                ) { Text("浏览器") }
                TextButton(
                    onClick = {
                        val view = web ?: return@TextButton
                        importing = true
                        view.evaluateJavascript(SCRAPE_SCRIPT) { raw ->
                            importing = false
                            val scraped = parseScraped(raw)
                            if (scraped.isEmpty()) {
                                message = "这一页没有识别到作业，先打开作业/待办列表再试。"
                                return@evaluateJavascript
                            }
                            val parsed = HomeworkParser.parse(scraped)
                            items = store.merge(items, parsed)
                            store.save(items)
                            message = "已导入 ${parsed.size} 条作业"
                            showWeb = false
                            refreshLoginState()
                        }
                    },
                    enabled = !importing,
                ) { Text(if (importing) "导入中" else "导入本页") }
            }
            if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!loggedIn) {
                Text(
                    "在下方网页用微信扫码登录，然后打开「作业 / 待办」列表，再点右上角「导入本页」。",
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // 用标准 Chrome UA，避免雨课堂按“未知客户端”渲染空白
                        settings.userAgentString = cn.ctgu.timetable.school.MOBILE_UA
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                                android.util.Log.i(
                                    "YUKETANG",
                                    "${message.messageLevel()} ${message.sourceId()}:${message.lineNumber()} ${message.message()}",
                                )
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val host = request.url.host ?: return true
                                if (host.endsWith("yuketang.cn", ignoreCase = true) ||
                                    host.endsWith("xuetangx.com", ignoreCase = true)
                                ) {
                                    return false
                                }
                                // 校外链接交给系统浏览器
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                                }
                                return true
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                CookieManager.getInstance().flush()
                                refreshLoginState()
                                view.evaluateJavascript(
                                    "(document.body&&document.body.innerText?document.body.innerText.length:-1).toString()"
                                ) { len ->
                                    android.util.Log.i("YUKETANG", "page=$url bodyTextLen=$len")
                                    val n = len?.toIntOrNull() ?: -1
                                    if (n in 0..40) {
                                        message = "雨课堂网页没有正常加载，可以点右上角「浏览器」打开，或稍后重试。"
                                    }
                                }
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                refreshLoginState()
                            }
                        }
                        loadUrl(YUKETANG_HOME)
                        web = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    // 清单视图
    Column(modifier.fillMaxSize().background(palette.bgPage)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "作业",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif,
                    color = palette.textPrimary,
                )
                Text(
                    if (items.isEmpty()) "长江雨课堂 · 还没有导入作业" else "长江雨课堂 · ${items.size} 项",
                    fontSize = 12.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (items.isNotEmpty()) {
                Text(
                    "清空",
                    fontSize = 12.sp,
                    color = palette.textMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            items = emptyList()
                            store.save(items)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            OutlinedButton(
                onClick = { showWeb = true },
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.8.dp, palette.borderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textSecondary),
            ) { Text(if (items.isEmpty()) "打开雨课堂" else "再导入", fontSize = 12.sp) }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

        when {
            items.isEmpty() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.widthIn(max = 420.dp).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("还没有作业数据", fontSize = 16.sp, color = palette.textPrimary, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "点击右上角「打开雨课堂」，用微信扫码登录后打开作业列表，再点网页上方的「导入本页」，作业和截止时间就会出现在这里。",
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                            color = palette.textMuted,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { showWeb = true },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.textPrimary),
                        ) { Text("打开雨课堂", color = palette.bgPage, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(items.size, key = { idx -> items[idx].id }) { idx ->
                        HomeworkCard(
                            item = items[idx],
                            onOpen = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(items[idx].url)))
                                }
                            },
                            onDelete = {
                                val next = items.toMutableList().also { it.removeAt(idx) }
                                items = next
                                store.save(next)
                            },
                        )
                    }
                    item(key = "bottom") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

}

@Composable
private fun HomeworkCard(item: HomeworkItem, onOpen: () -> Unit, onDelete: () -> Unit) {
    val palette = LocalAppPalette.current
    val countdown = HomeworkParser.countdownText(item.deadlineMillis)
    val ended = item.deadlineMillis != null && item.deadlineMillis <= System.currentTimeMillis()
    val urgent = !ended && item.deadlineMillis != null &&
        item.deadlineMillis - System.currentTimeMillis() <= 24 * 60 * 60 * 1000

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.bgSurface,
        border = BorderStroke(0.6.dp, palette.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onDelete),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (ended) palette.textMuted else palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = when {
                        ended -> palette.bgElevated
                        urgent -> palette.accent
                        else -> palette.accentSoft
                    },
                ) {
                    Text(
                        countdown,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            ended -> palette.textMuted
                            urgent -> Color.White
                            else -> palette.accent
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            val meta = buildString {
                if (item.source.isNotBlank()) append(item.source)
                if (item.deadlineText.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("截止 ${item.deadlineText}")
                }
            }
            if (meta.isNotBlank()) {
                Text(meta, fontSize = 11.sp, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun parseScraped(raw: String?): List<ScrapedHomework> {
    if (raw.isNullOrBlank() || raw == "null") return emptyList()
    return runCatching {
        val trimmed = raw.trim().removeSurrounding("\"")
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\u003c", "<")
            .replace("\\u003e", ">")
            .replace("\\n", " ")
        val array = JSONArray(trimmed)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val text = obj.optString("text")
                if (text.isBlank()) continue
                add(
                    ScrapedHomework(
                        text = text,
                        url = obj.optString("href", YUKETANG_HOME),
                        pageTitle = obj.optString("page"),
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}
