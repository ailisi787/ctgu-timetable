package cn.ctgu.timetable

import java.net.URI

/** No JavaScript bridge, credential interception, or navigation outside the school origin. */
internal object SchoolPortalPolicy {
    const val HOME = "http://jwxt.ctgu.edu.cn/jwapp/sys/emaphome/portal/index.do"

    fun allowsNavigation(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return false
        }
        return (uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)) &&
            uri.host.equals("jwxt.ctgu.edu.cn", ignoreCase = true) &&
            uri.rawUserInfo == null
    }
}
