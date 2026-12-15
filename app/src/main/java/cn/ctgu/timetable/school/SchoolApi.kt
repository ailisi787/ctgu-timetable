package cn.ctgu.timetable.school

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 三峡大学教务都在同一个站点下，认证靠 WebView 登录后拿到的 Cookie。 */
const val CTGU_BASE_URL: String = "http://jwxt.ctgu.edu.cn"
const val CTGU_LOGIN_URL: String = "$CTGU_BASE_URL/jwapp/sys/yjsrzfwapp/dbLogin/main.do"
const val CTGU_PORTAL_URL: String = "$CTGU_BASE_URL/jwapp/sys/emaphome/portal/index.do"
// 统一身份认证首页：定期轻量探活可顺滑延长 CAS 的免登录窗口。
const val CTGU_CAS_INDEX_URL: String = "https://ids.ctgu.edu.cn/authserver/index.do"
// 金智的 WAF cookie（_WEU）由模块页 JS 生成，请求各模块前先让对应的页面跑一遍。
const val CTGU_WARMUP_URL: String = "$CTGU_BASE_URL/jwapp/sys/wdkb/*default/index.do"
const val CTGU_GRADE_WARMUP_URL: String = "$CTGU_BASE_URL/jwapp/sys/cjcx/*default/index.do"
const val CTGU_EXAM_WARMUP_URL: String = "$CTGU_BASE_URL/jwapp/sys/studentWdksapApp/*default/index.do"
const val CTGU_ROOM_WARMUP_URL: String = "$CTGU_BASE_URL/jwapp/sys/kxjas/*default/index.do"
const val CTGU_HOST: String = "jwxt.ctgu.edu.cn"
const val MOBILE_UA: String =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
// 金智把会话 Cookie 的 Path 限定在 /jwapp/，必须用带路径的 URL 才能读到。
const val CTGU_COOKIE_URL: String = "$CTGU_BASE_URL/jwapp/"

fun interface SchoolTransport {
    fun post(path: String, body: String): JsonElement
}

class HttpSchoolTransport(
    private val cookie: String,
    private val onSetCookies: ((List<String>) -> Unit)? = null,
) : SchoolTransport {
    override fun post(path: String, body: String): JsonElement = postInternal(path, body, allowRetry = true)

    private fun postInternal(path: String, body: String, allowRetry: Boolean): JsonElement {
        val connection = URL(CTGU_BASE_URL + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 25_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            connection.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01")
            connection.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            connection.setRequestProperty("Origin", CTGU_BASE_URL)
            // 学校 WAF 会按模块校验来源页：考试/成绩/空教室请求要带各自模块页的 Referer，
            // 一直用门户页的 Referer 时考试接口会持续 403（表现为「登录已过期」）。
            connection.setRequestProperty("Referer", refererFor(path))
            connection.setRequestProperty("Cookie", cookie)
            // 学校 WAF 会拦截默认的 Dalvik UA（返回 403），必须伪装成手机浏览器。
            connection.setRequestProperty("User-Agent", MOBILE_UA)
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }

            var status = connection.responseCode
            val setCookies = extractSetCookieHeaders(connection.headerFields)
            android.util.Log.i("CTGU", "POST $path status=$status cookieLen=${cookie.length}")
            if (status == 302) {
                // 刚在网页里登录完时，会话可能还没落盘，稍等重试一次。
                if (!allowRetry) throw SchoolSessionExpired()
                Thread.sleep(700)
                return postInternal(path, body, allowRetry = false)
            }
            // 401/403 更多是 WAF 拦截，不等于会话过期；会话过期时 jwapp 会 302 或返回登录页 HTML。
            if (status == 401 || status == 403) {
                throw SchoolFailure(
                    "学校安全校验未通过（HTTP $status）。请回到登录页让课表页加载一次，" +
                        "或在「教务」页签打开「我的课表」后再同步。"
                )
            }
            if (status != 200) throw SchoolFailure(when (status) {
                in 500..599 -> "教务系统暂时无法使用，请稍后再试。"
                else -> "暂时无法连接教务系统，请稍后重试。"
            })

            val text = connection.inputStream.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 4 * 1024 * 1024) throw SchoolFailure("学校返回的数据过多，暂时无法读取。")
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
            val parsed = CtguProtocol.parseSafely { decodeEnvelope(text) }
            // 只在确认响应为已登录的合法 JSON 时落盘 Set-Cookie，避免把失效跳转下发的空会话覆盖掉有效 Cookie。
            if (setCookies.isNotEmpty()) {
                onSetCookies?.invoke(setCookies)
            }
            return parsed
        } catch (_: java.net.SocketTimeoutException) {
            throw SchoolFailure("连接学校超时，请稍后重试。")
        } catch (_: java.net.UnknownHostException) {
            throw SchoolFailure("无法连接学校，请检查网络。校外请先连校园网或 WebVPN。")
        } catch (e: SchoolFailure) {
            throw e
        } catch (_: IOException) {
            throw SchoolFailure("连接学校失败，请检查网络后重试。")
        } finally {
            connection.disconnect()
        }
    }

    private fun refererFor(path: String): String = when {
        path.contains("/studentWdksapApp/") ->
            "$CTGU_BASE_URL/jwapp/sys/studentWdksapApp/*default/index.do"
        path.contains("/cjcx/") -> "$CTGU_BASE_URL/jwapp/sys/cjcx/*default/index.do"
        path.contains("/kxjas/") -> "$CTGU_BASE_URL/jwapp/sys/kxjas/*default/index.do"
        path.contains("/wdkb/") -> "$CTGU_BASE_URL/jwapp/sys/wdkb/*default/index.do"
        else -> "$CTGU_BASE_URL/jwapp/sys/emaphome/portal/index.do"
    }

    private fun decodeEnvelope(text: String): JsonElement {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw SchoolFailure("未收到教务数据，请稍后重试。")
        // 会话失效时 jwapp 会直接吐回登录页 HTML
        if (trimmed.startsWith("<")) throw SchoolSessionExpired()
        val root = CtguProtocol.strictJson(trimmed)
        if (!root.isJsonObject) throw SchoolFailure("教务返回了无法识别的数据。")
        val obj = root.asJsonObject
        val code = obj.get("code")?.takeIf { !it.isJsonNull }?.asString
        if (code != null && code != "0") {
            val message = obj.get("msg")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            throw SchoolFailure(message.ifBlank { "教务拒绝了本次操作（$code）。" })
        }
        return root
    }
}

class SchoolApi(
    private val session: CtguSession,
    private val transport: SchoolTransport = HttpSchoolTransport(session.cookie),
) {
    /** 拉取整学期课表并合并调课。 */
    fun semester(term: Semester): SemesterDownload {
        val body = "XNXQDM=${term.id}"
        val coursesRoot = transport.post(pathCourses(), body)
        val changesRoot = try {
            transport.post(pathChanges(), "$body&*order=-SQSJ")
        } catch (e: SchoolSessionExpired) {
            throw e
        } catch (_: SchoolFailure) {
            // 调课接口偶尔被 WAF 拦一下，重试一次；仍失败就明确报错，
            // 不能用「缺少调课」的课表覆盖已保存的数据。
            try {
                transport.post(pathChanges(), "$body&*order=-SQSJ")
            } catch (e: SchoolSessionExpired) {
                throw e
            } catch (retry: SchoolFailure) {
                throw SchoolFailure(
                    "调课记录获取失败，本次同步已取消，原有课表保留。" +
                        (retry.message?.let { "（$it）" } ?: "")
                )
            }
        }
        // 学校返回的周次可能超过默认 20 周，按实际周数扩展学期，避免校验把课表判为越界。
        val maxWeek = CtguProtocol.maxWeek(coursesRoot, changesRoot)
        val effective = if (maxWeek > term.weekCount) CtguProtocol.semesterOf(term.id, term.start, maxWeek) else term
        val base = CtguProtocol.timetable(coursesRoot, effective)
        val courses = CtguProtocol.applyChanges(base, changesRoot, effective)
        return SemesterDownload(
            BusinessType(BUSINESS_ID, BUSINESS_NAME),
            effective,
            courses,
            (1..effective.weekCount).toSet(),
        )
    }

    fun grades(): GradeReport =
        CtguProtocol.grades(transport.post(GRADE_PATH, "XNXQDM=*"))

    fun exams(term: Semester): List<ExamTaskItem> =
        CtguProtocol.exams(transport.post(EXAM_PATH, "XNXQDM=${term.id}&*order=-KSRQ,-KSSJMS"))

    /** 登录后立刻探一次会话，避免把「网页还没跳转完」当成登录成功。 */
    fun sessionAlive(): Boolean = try {
        transport.post(CURRENT_TERM_PATH, "")
        true
    } catch (_: SchoolSessionExpired) {
        false
    } catch (_: SchoolFailure) {
        false
    } catch (_: Exception) {
        true
    }

    /**
     * 轻量会话探测：Cookie 能正常访问需要登录的接口时返回 true；
     * 明确被踢回登录页时返回 false；断网 / WAF 等其他错误照常抛出，
     * 让调用方区分「会话真的失效」和「探测本身失败」。
     */
    fun verifySession(): Boolean = try {
        transport.post(CURRENT_TERM_PATH, "")
        true
    } catch (_: SchoolSessionExpired) {
        false
    }

    /** 学校自己的当前学年学期，避免用本机日期猜测。 */
    fun currentTermId(): String? = try {
        currentTermIdStrict()
    } catch (_: Exception) {
        null
    }

    /** 与 [currentTermId] 相同，但会话失效 / 网络错误会抛出，交给预热重试逻辑处理。 */
    fun currentTermIdStrict(): String? {
        val root = transport.post(CURRENT_TERM_PATH, "")
        val obj = root.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val datas = obj.get("datas")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val node = datas.get("dqxnxq")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val rows = node.get("rows")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val first = rows.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return first.get("DM")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
    }

    /** 某天全部教室（不含节次信息），用来构建校区/教学楼列表。 */
    fun roomCatalog(date: String): List<FreeRoom> = CtguProtocol.freeRooms(
        transport.post(
            FREE_ROOM_PATH,
            "XXXQDM=&JXLDM=&KXRQ=$date&pageSize=3000&pageNumber=1",
        )
    )

    /**
     * 某栋楼某天每个节次的空闲教室。
     * 接口只支持按节次区间筛选，所以按 1—12 节逐节查询再合并。
     */
    fun roomMatrix(date: String, campusId: String, buildingId: String): List<FreeRoom> {
        val base = "XXXQDM=$campusId&JXLDM=$buildingId&KXRQ=$date&pageSize=900&pageNumber=1"
        val all = CtguProtocol.freeRooms(transport.post(FREE_ROOM_PATH, base))
        if (all.isEmpty()) return emptyList()

        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val freeBySection: List<Pair<Int, Set<String>>> = try {
            val futures = (1..12).map { section ->
                section to pool.submit<Set<String>> {
                    CtguProtocol.freeRooms(
                        transport.post(
                            FREE_ROOM_PATH,
                            "$base&KSJC=$section&JSJC=$section",
                        )
                    ).map { it.roomName }.toSet()
                }
            }
            futures.map { (section, future) ->
                try {
                    section to future.get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw (e.cause ?: e)
                }
            }
        } finally {
            pool.shutdownNow()
        }

        return all.map { room ->
            room.copy(freeSections = freeBySection.filter { room.roomName in it.second }.map { it.first })
        }
    }

    fun probe(path: String, body: String): JsonObject? = try {
        val root = transport.post(path, body)
        if (root.isJsonObject) root.asJsonObject else null
    } catch (_: Exception) {
        null
    }

    private fun pathCourses(): String = "/jwapp/sys/wdkb/modules/xskcb/cxxszhxqkb.do"
    private fun pathChanges(): String = "/jwapp/sys/wdkb/modules/xskcb/xsdkkc.do"

    companion object {
        const val BUSINESS_ID = "ctgu-main"
        const val BUSINESS_NAME = "主修课程"
        private const val GRADE_PATH = "/jwapp/sys/cjcx/modules/cjcx/xscjcx.do"
        private const val EXAM_PATH = "/jwapp/sys/studentWdksapApp/modules/wdksap/wdksap.do"
        private const val CURRENT_TERM_PATH = "/jwapp/sys/wdkb/modules/jshkcb/dqxnxq.do"
        private const val FREE_ROOM_PATH = "/jwapp/sys/kxjas/modules/kxjscx/cxkxjs.do"
    }
}
