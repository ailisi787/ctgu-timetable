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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

private const val YUKETANG_HOME = "https://changjiang.yuketang.cn/"
private const val YUKETANG_HOST = "changjiang.yuketang.cn"

/** 雨课堂是 950px 桌面布局，且 WebView 里 CSS 视口高度会算成 0（100vh=0）：
 *  ① 按视口宽度缩放并把 html/body 高度写成 px；
 *  ② 用当前视口高度把页面里用到 100vh 的浮层/容器改写成 px，避免内容区高度塌成 0。
 *  SPA 页面切换时也会重新执行。 */
private const val FIT_SCRIPT = """
(function(){
  try{
    var vw = window.innerWidth || 412;
    var vh = window.innerHeight || 640;
    // 先恢复 1 倍再量真实内容宽度
    document.body.style.zoom = '1';
    var el = document.querySelector('.wrapper-inner');
    var w = Math.max(
      document.documentElement.scrollWidth || 0,
      document.body.scrollWidth || 0,
      el ? el.scrollWidth : 0,
      el ? el.getBoundingClientRect().width : 0
    );
    if (w > vw + 60) {
      var s = Math.max(0.25, vw / (w + 8));
      document.documentElement.style.height = (vh / s) + 'px';
      document.body.style.height = (vh / s) + 'px';
      document.body.style.zoom = s;
    } else {
      document.documentElement.style.height = vh + 'px';
      document.body.style.height = vh + 'px';
    }
    // WebView 里 100vh 会算成 0：把雨课堂用到 vh 的关键容器/浮层改成 px
    if (vh > 0) {
      var css = ''
        + '.container__wrap{max-height:none !important}'
        + '.modal-wrap,.messagebox__wrap,.actionsheet__wrap,.modal__wrap,.logout_modal,.joinclass__wrap,.onlesson__wrap .unfold__wrap{height:' + vh + 'px !important}'
        + '.joinclass__wrap .jionclass__container{height:' + Math.round(vh * 0.6) + 'px !important}'
        + '.onlesson__wrap .unfold__wrap .list__container{max-height:' + Math.round(vh * 0.75) + 'px !important}'
        + '.messagebox__wrap .message__container{max-height:' + Math.max(120, vh - 72) + 'px !important}';
      var st = document.getElementById('__ykt_vh_fix');
      if (!st) {
        st = document.createElement('style');
        st.id = '__ykt_vh_fix';
        (document.head || document.documentElement).appendChild(st);
      }
      if (st.textContent !== css) st.textContent = css;
    }
    window.dispatchEvent(new Event('resize'));
  }catch(e){}
})()
"""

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

/** 记录页面发出的接口请求，便于排查和后续直接对接接口。 */
private const val API_HOOK_SCRIPT = """
(function(){
  if(window.__yktApiHooked) return; window.__yktApiHooked=1;
  function note(m,u){try{if(String(u).indexOf('/api/')>=0)console.log('[YKTAPI] '+m+' '+String(u).slice(0,260))}catch(e){}}
  var f=window.fetch;
  if(f){window.fetch=function(){try{var a=arguments[0];note('fetch',(a&&a.url)||a)}catch(e){};return f.apply(this,arguments)}}
  var o=XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open=function(m,u){note(m,u);return o.apply(this,arguments)};
})()
"""

/** 当前页面里识别出来的作业条数提示，自动识别时做轻量提示，不弹窗。 */
private const val AUTO_NOTE_PREFIX = "自动识别"

/**
 * 「作业」页签：内嵌长江雨课堂网页（微信扫码登录），
 * 打开课程里的作业页面后自动识别带截止时间的作业并存到本地，无需手动导入。
 */
@Composable
internal fun HomeworkTab(
    bottomBarPadding: Dp = 16.dp,
    onWebVisibleChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val palette = LocalAppPalette.current
    val store = remember { HomeworkStore(context.applicationContext) }
    var items by remember { mutableStateOf(store.load()) }
    var showWeb by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showWeb) { onWebVisibleChanged(showWeb) }
    var importing by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var loggedIn by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pasteOpen by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var autoNote by remember { mutableStateOf<String?>(null) }
    var lastAutoAt by remember { mutableStateOf(0L) }
    var pendingDelete by remember { mutableStateOf<HomeworkItem?>(null) }
    var hasDeleted by remember { mutableStateOf(store.deletedIds().isNotEmpty()) }
    var nowTick by remember { mutableStateOf(System.currentTimeMillis()) }

    // 倒计时每 30 秒刷新一次，截止时不需要切页也能变成「已截止」
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowTick = System.currentTimeMillis()
        }
    }
    val api = remember { YuketangApi() }
    val scope = rememberCoroutineScope()
    var syncing by remember { mutableStateOf(false) }
    var syncNote by remember { mutableStateOf<String?>(null) }
    var lastSyncAt by remember { mutableStateOf(0L) }

    fun refreshLoginState() {
        val cookie = CookieManager.getInstance().getCookie("https://$YUKETANG_HOST") ?: ""
        loggedIn = cookie.contains("sessionid") || cookie.contains("university_id")
    }

    /** 自动识别当前网页里的作业：只收「像作业 + 有截止时间」的条目。 */
    fun autoSync(view: WebView, manual: Boolean = false) {
        val now = System.currentTimeMillis()
        android.util.Log.i("YUKETANG", "autoSync call manual=$manual url=${view.url}")
        if (!manual && now - lastAutoAt < 3000) return
        lastAutoAt = now
        if (manual) importing = true
        view.evaluateJavascript(SCRAPE_SCRIPT) { raw ->
            if (manual) importing = false
            val blocked = store.deletedIds()
            val parsed = HomeworkParser.parseAuto(parseScraped(raw)).filterNot { it.id in blocked }
            android.util.Log.i("YUKETANG", "autoSync manual=$manual raw=${raw?.take(180)} parsed=${parsed.size}")
            if (parsed.isEmpty()) {
                if (manual) message = "这一页没有识别到带截止时间的作业，先打开课程里的作业页面再试。"
                return@evaluateJavascript
            }
            val before = items.size
            val merged = store.update { existing -> store.merge(existing, parsed) }
            items = merged
            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date())
            autoNote = if (merged.size > before) {
                "$AUTO_NOTE_PREFIX：新增 ${merged.size - before} 项作业 · $time"
            } else {
                "作业已是最新 · $time"
            }
        }
    }

    /** 直接调用雨课堂接口，一次同步「我听的课」里所有课程的作业。 */
    fun syncAll() {
        if (syncing) return
        syncing = true
        syncNote = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { api.syncAll() } }
            syncing = false
            result.onSuccess { sync ->
                // 接口同步是全量结果：用新结果替换旧的接口条目，避免已完成的作业一直留在清单里；
                // 用户手动删除过的 id 不再恢复。
                val incoming = sync.items
                val merged = store.update { existing -> mergeHomework(store, existing, sync) }
                items = merged
                lastSyncAt = System.currentTimeMillis()
                val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
                    .format(java.util.Date())
                syncNote = when {
                    sync.failedCourseIds.isNotEmpty() && incoming.isEmpty() ->
                        "同步完成，但有 ${sync.failedCourseIds.size} 门课程获取失败，请稍后重试 · $time"
                    incoming.isEmpty() -> "暂无作业或考试 · $time"
                    sync.failedCourseIds.isNotEmpty() ->
                        "已同步 ${incoming.size} 项作业/考试（${sync.failedCourseIds.size} 门课程获取失败）· $time"
                    else -> "已同步 ${incoming.size} 项作业/考试 · $time"
                }
            }.onFailure { e ->
                syncNote = when (e) {
                    is YuketangApi.SessionExpired -> "登录已过期，请打开雨课堂重新登录"
                    is java.net.SocketTimeoutException -> "同步失败：连接雨课堂超时"
                    is java.net.UnknownHostException -> "同步失败：无法连接网络"
                    is java.io.IOException -> "同步失败：网络连接异常"
                    else -> "同步失败：${e.message?.take(30) ?: "网络异常"}"
                }
            }
        }
    }

    // 打开作业页签时自动同步全部课程（有登录 Cookie 才拉接口）
    LaunchedEffect(Unit) {
        refreshLoginState()
        if (loggedIn) syncAll()
    }

    // 在网页里登录成功后立即同步一次，不用再手动点「同步」
    LaunchedEffect(loggedIn) {
        if (loggedIn) syncAll()
    }

    // 从后台回到前台时，如果超过一分钟没同步过，自动刷新一次
    val lifecycleOwner = LocalContext.current as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val cookie = CookieManager.getInstance().getCookie("https://$YUKETANG_HOST") ?: ""
                if ((cookie.contains("sessionid") || cookie.contains("university_id")) &&
                    System.currentTimeMillis() - lastSyncAt > 60_000
                ) {
                    syncAll()
                }
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    pendingDelete?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除作业") },
            text = {
                Text(
                    "确定从清单里删除「${target.title.take(40)}」吗？\n只影响本机显示，不会改动雨课堂里的作业。",
                    fontSize = 13.sp,
                    color = palette.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.markDeleted(listOf(target.id))
                    hasDeleted = true
                    items = store.update { existing -> existing.filterNot { it.id == target.id } }
                    pendingDelete = null
                    syncNote = "已删除「${target.title.take(16)}」"
                }) { Text("删除", color = palette.danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    message?.let { text ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { message = null },
            title = { Text("提示") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("知道了") } },
        )
    }

    if (pasteOpen) {
        var draft by remember { mutableStateOf(pasteText) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pasteOpen = false },
            title = { Text("粘贴雨课堂页面文字") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "在浏览器打开雨课堂 → 作业列表 → 长按选中全部文字并复制，粘贴到这里。",
                        fontSize = 12.sp,
                        color = palette.textMuted,
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        minLines = 6,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：高等数学 习题4.2 · 2026-12-05 23:59", fontSize = 12.sp) },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val scraped = parsePastedText(draft)
                    val parsed = HomeworkParser.parse(scraped)
                    if (parsed.isEmpty()) {
                        message = "没有从粘贴内容里识别到作业，请检查是否包含课程名和截止时间。"
                    } else {
                        items = store.update { existing -> store.merge(existing, parsed) }
                        pasteText = draft
                        pasteOpen = false
                        message = "已导入 ${parsed.size} 条作业"
                    }
                }) { Text("解析导入") }
            },
            dismissButton = { TextButton(onClick = { pasteOpen = false }) { Text("取消") } },
        )
    }

    if (showWeb) {
        Column(modifier.fillMaxSize().background(palette.bgPage).padding(bottom = bottomBarPadding)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    showWeb = false
                    refreshLoginState()
                    if (loggedIn) syncAll()
                }) { Text("返回清单") }
                Text(
                    if (loggedIn) "雨课堂" else "雨课堂 · 请扫码登录",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    color = if (loggedIn) palette.textPrimary else palette.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                    onClick = { web?.let { autoSync(it, manual = true) } },
                    enabled = !importing,
                ) { Text(if (importing) "识别中" else "识别本页") }
            }
            if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!loggedIn) {
                Text(
                    "在下方网页扫码登录一次，回到清单后 App 会自动同步所有课程的作业。",
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            } else {
                autoNote?.let { note ->
                    Text(
                        "✓ $note",
                        fontSize = 11.sp,
                        color = palette.accent,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                } ?: Text(
                    "作业会自动同步全部课程；网页里可用右上角「识别本页」做兜底。",
                    fontSize = 11.sp,
                    color = palette.textMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                            android.webkit.WebView.setWebContentsDebuggingEnabled(true)
                        }
                        // 用标准 Chrome UA，避免雨课堂按“未知客户端”渲染空白
                        settings.userAgentString = cn.ctgu.timetable.school.MOBILE_UA
                        settings.javaScriptEnabled = true
                        // 雨课堂登录页是 950px 桌面布局，需允许缩放适配手机宽度
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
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
                                if (cn.ctgu.timetable.school.isAllowedHost(host, "yuketang.cn", "xuetangx.com")) {
                                    return false
                                }
                                // 校外链接交给系统浏览器
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                                }
                                return true
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                if (web !== view) return
                                CookieManager.getInstance().flush()
                                refreshLoginState()
                                if (loggedIn) {
                                    url?.takeIf {
                                        it.startsWith("https://$YUKETANG_HOST/") && !it.contains("login")
                                    }?.let(store::saveLastPage)
                                }
                                android.util.Log.i("YUKETANG", "webview=${view.width}x${view.height} url=$url")
                                view.postDelayed({
                                    if (web === view) runCatching { view.evaluateJavascript(FIT_SCRIPT, null) }
                                }, 1200)
                                runCatching {
                                    view.evaluateJavascript(
                                        "(document.body&&document.body.innerText?document.body.innerText.length:-1).toString()"
                                    ) { len ->
                                        if (web !== view) return@evaluateJavascript
                                        android.util.Log.i("YUKETANG", "page=$url bodyTextLen=$len")
                                        runCatching {
                                            view.evaluateJavascript(
                                                "JSON.stringify({app:(document.getElementById('app')||{innerHTML:''}).innerHTML.length," +
                                                    "scripts:document.scripts.length,ready:document.readyState})"
                                            ) { info -> android.util.Log.i("YUKETANG", "dom=$info") }
                                        }
                                        val n = len?.trim()?.trim('"')?.toIntOrNull() ?: -1
                                        if (n in 0..40) {
                                            message = "雨课堂网页没有正常加载，可以点右上角「浏览器」打开，或稍后重试。"
                                        }
                                    }
                                }
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                if (web !== view) return
                                refreshLoginState()
                                runCatching {
                                    view.evaluateJavascript(API_HOOK_SCRIPT, null)
                                    view.evaluateJavascript(FIT_SCRIPT, null)
                                }
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                if (web !== view) return
                                runCatching { view.evaluateJavascript(FIT_SCRIPT, null) }
                            }

                            override fun onReceivedHttpError(
                                view: WebView,
                                request: WebResourceRequest,
                                errorResponse: android.webkit.WebResourceResponse,
                            ) {
                                android.util.Log.i(
                                    "YUKETANG",
                                    "HTTP ${errorResponse.statusCode} ${request.url}",
                                )
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: android.webkit.WebResourceError,
                            ) {
                                if (!request.isForMainFrame) {
                                    android.util.Log.i(
                                        "YUKETANG",
                                        "ERR ${error.errorCode} ${error.description} ${request.url}",
                                    )
                                }
                            }
                        }
                        // 关键：必须等 WebView 在屏幕上量出真实高度后再加载页面。
                        // 否则 Chromium 会把 CSS 的 100vh 永久算成 0，雨课堂登录后的页面高度全塌成 0。
                        var loaded = false
                        fun loadOnce(view: WebView) {
                            if (!loaded && view.width > 0 && view.height > 0) {
                                loaded = true
                                // 有上次停留的作业页就直接回去，省得每次重新找课程
                                val startUrl = store.lastPage()
                                    ?.takeIf {
                                        it.startsWith("https://$YUKETANG_HOST/") && !it.contains("login")
                                    }
                                    ?: YUKETANG_HOME
                                view.loadUrl(startUrl)
                            }
                        }
                        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> loadOnce(this) }
                        post { loadOnce(this) }
                        web = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { view ->
                    runCatching { view.destroy() }
                    if (web === view) web = null
                },
            )
        }
        return
    }

    // 清单视图
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                EditorialEyebrow("YUKETANG · 长江雨课堂")
                EditorialTitle("作业")
                Text(
                    when {
                        syncing -> "长江雨课堂 · 正在同步全部课程…"
                        syncNote != null -> "长江雨课堂 · $syncNote"
                        items.isEmpty() -> "长江雨课堂 · 还没有作业或考试"
                        else -> "长江雨课堂 · ${items.size} 项作业/考试"
                    },
                    fontSize = 12.sp,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(onClick = { syncAll() }, enabled = !syncing) {
                Text(if (syncing) "同步中" else "同步", fontSize = 12.sp, color = palette.accent)
            }
            OutlinedButton(
                onClick = { showWeb = true },
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.8.dp, palette.borderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textSecondary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) { Text("打开雨课堂", fontSize = 12.sp) }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "粘贴导入",
                fontSize = 12.sp,
                color = palette.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { pasteOpen = true }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            if (items.isEmpty()) {
                Text(
                    "浏览器打开",
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(YUKETANG_HOME)))
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            if (items.isNotEmpty()) {
                Text(
                    "清空",
                    fontSize = 12.sp,
                    color = palette.textMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            // 清空只是清本机显示，不把条目永久拉黑；下次同步会重新拉取
                            store.clearDeleted()
                            hasDeleted = false
                            items = store.update { emptyList() }
                            syncNote = "已清空，点「同步」可重新拉取"
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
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
                            "在「打开雨课堂」里扫码登录一次后，App 会自动同步所有课程的未完成作业和雨课堂考试，也可以点「粘贴导入」从浏览器复制作业页文字。",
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
                        if (hasDeleted) {
                            TextButton(onClick = {
                                store.clearDeleted()
                                hasDeleted = false
                                syncAll()
                            }) {
                                Text("恢复被删除的作业", fontSize = 12.sp, color = palette.accent)
                            }
                        }
                    }
                }
            }
            else -> {
                // 未完成的放最上面：未截止的作业和即将开始的考试在前，已完成/已结束的排到最后
                val displayItems = remember(items, nowTick) {
                    items.sortedWith(
                        compareBy<HomeworkItem> { isFinishedHomework(it, nowTick) }
                            .thenBy { it.deadlineMillis ?: Long.MAX_VALUE }
                            .thenBy { it.title }
                    )
                }
                val unfinished = displayItems.filterNot { isFinishedHomework(it, nowTick) }
                val finished = displayItems.filter { isFinishedHomework(it, nowTick) }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = bottomBarPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(unfinished.size, key = { idx -> unfinished[idx].id }) { idx ->
                        HomeworkCard(
                            item = unfinished[idx],
                            now = nowTick,
                            onOpen = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(unfinished[idx].url)))
                                }
                            },
                            onDelete = { pendingDelete = unfinished[idx] },
                        )
                    }
                    if (finished.isNotEmpty()) {
                        item(key = "finished_header") {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "已完成 / 已结束",
                                    fontSize = 11.sp,
                                    letterSpacing = 1.sp,
                                    color = palette.textMuted,
                                )
                                Spacer(Modifier.weight(1f))
                                Text("${finished.size} 项", fontSize = 11.sp, color = palette.textMuted)
                            }
                        }
                        items(finished.size, key = { idx -> finished[idx].id }) { idx ->
                            HomeworkCard(
                                item = finished[idx],
                                now = nowTick,
                                onOpen = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(finished[idx].url)))
                                    }
                                },
                                onDelete = { pendingDelete = finished[idx] },
                            )
                        }
                    }
                    item(key = "bottom") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

}

private fun isFinishedHomework(item: HomeworkItem, now: Long): Boolean {
    if (item.exam) {
        item.statusText?.let { return it == "已完成" || it == "已结束" }
    }
    return item.deadlineMillis != null && item.deadlineMillis <= now
}

@Composable
private fun HomeworkCard(item: HomeworkItem, now: Long, onOpen: () -> Unit, onDelete: () -> Unit) {
    val palette = LocalAppPalette.current
    val countdown = HomeworkParser.countdownText(item.deadlineMillis, now)
    val examFinished = item.exam && (item.statusText == "已完成" || item.statusText == "已结束")
    val ended = if (item.exam) examFinished else (item.deadlineMillis != null && item.deadlineMillis <= now)
    val urgent = !ended && item.deadlineMillis != null &&
        item.deadlineMillis - now <= 24 * 60 * 60 * 1000
    val badgeText = if (item.exam) item.statusText ?: countdown else countdown
    val badgeActive = !ended && (if (item.exam) item.statusText == "进行中" || item.statusText == "未开始" else urgent)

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
                if (item.exam) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = palette.accentSoft,
                    ) {
                        Text(
                            "考试",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accent,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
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
                        badgeActive && urgent -> palette.accent
                        badgeActive && item.exam -> palette.accent
                        else -> palette.accentSoft
                    },
                ) {
                    Text(
                        badgeText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            ended -> palette.textMuted
                            badgeActive && (urgent || item.exam) -> Color.White
                            else -> palette.accent
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            val meta = buildString {
                if (item.source.isNotBlank()) append(item.source)
                item.score?.let {
                    if (isNotEmpty()) append(" · ")
                    append("得分 ${formatHomeworkScore(it)}")
                }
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

private fun formatHomeworkScore(score: Double): String =
    if (score % 1.0 == 0.0) score.toInt().toString()
    else String.format(java.util.Locale.US, "%.1f", score)

private val PASTE_DEADLINE = Regex(
    "(20\\d{2}[-/.]\\d{1,2}[-/.]\\d{1,2}(?:\\s+\\d{1,2}:\\d{2})?)|(\\d{1,2}月\\d{1,2}日(?:\\s*\\d{1,2}:\\d{2})?)|((?:今天|明天|后天)(?:\\s*\\d{1,2}:\\d{2})?)"
)

/** 把粘贴进来的整段文字按“截止时间”切块，每块带上前面最多两行作为标题。 */
private fun parsePastedText(text: String): List<ScrapedHomework> {
    if (text.isBlank()) return emptyList()
    val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    val out = mutableListOf<ScrapedHomework>()
    val pending = ArrayDeque<String>()
    for (line in lines) {
        if (PASTE_DEADLINE.containsMatchIn(line)) {
            val title = (pending.toList() + line).joinToString(" ")
            out.add(ScrapedHomework(text = title, url = YUKETANG_HOME, pageTitle = "粘贴导入"))
            pending.clear()
        } else {
            pending.addLast(line)
            if (pending.size > 2) pending.removeFirst()
        }
    }
    return out
}

private fun parseScraped(raw: String?): List<ScrapedHomework> {
    if (raw.isNullOrBlank() || raw == "null") return emptyList()
    return runCatching {
        // evaluateJavascript 的返回值是被 JSON 编码过的字符串：先正规解码一层，
        // 不能手工替换 \"（会把 href 里合法的转义引号也弄坏，导致整段 JSON 解析失败）。
        val trimmed = raw.trim()
        val jsonText = if (trimmed.startsWith("\"")) {
            org.json.JSONTokener(trimmed).nextValue() as? String ?: return emptyList()
        } else {
            trimmed
        }
        val array = JSONArray(jsonText)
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
