package cn.ctgu.timetable

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 内嵌三峡大学教务门户。与课表同步共用同一份 WebView Cookie，
 * 因此这里登录过之后，课表同步也会是登录状态（反之亦然）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PortalTab(visible: Boolean, modifier: Modifier = Modifier) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }

    Column(modifier) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        problem?.let {
            Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: android.webkit.WebResourceRequest,
                        ): Boolean {
                            val host = request.url.host ?: return true
                            return !host.endsWith("ctgu.edu.cn", ignoreCase = true)
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            loading = true
                            problem = null
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                            CookieManager.getInstance().flush()
                        }

                        override fun onReceivedError(
                            view: WebView,
                            request: android.webkit.WebResourceRequest,
                            error: android.webkit.WebResourceError,
                        ) {
                            if (request.isForMainFrame) {
                                problem = "教务页面加载失败，请检查网络（校外可能需要 WebVPN）。"
                                loading = false
                            }
                        }
                    }
                    loadUrl(SchoolPortalPolicy.HOME)
                    web = this
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
