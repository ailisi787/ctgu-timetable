package cn.ctgu.timetable.school

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SilentRenewalTest {
    private class Fake(
        var cookie: String? = "JSESSIONID=old; _WEU=1",
        var page: String? = null,
        var error: String? = null,
    ) {
        var time = 0L
        var loads = 0
        var adopted = 0
        var verifications = 0
        var adoptResult = true
        var verify: (String) -> VerifyOutcome = { VerifyOutcome.OK }
        var onTick: () -> Unit = {}

        fun renewal(onLoad: () -> Unit = {}): SilentRenewal = SilentRenewal(
            load = { loads++; onLoad() },
            currentCookie = { cookie },
            loadedPage = { page },
            loadError = { error },
            verifySession = { value -> verifications++; verify(value) },
            adoptCookie = { adopted++; adoptResult },
            checkAlive = {},
            now = { time },
            sleep = { time += it; onTick() },
        )
    }

    private val wdkb = "http://jwxt.ctgu.edu.cn/jwapp/sys/wdkb/*default/index.do"
    private val casLogin = "https://ids.ctgu.edu.cn/authserver/login?service=x"

    @Test fun changedSessionAndVerifiedMeansRenewed() {
        val fake = Fake()
        val outcome = fake.renewal {
            fake.cookie = "JSESSIONID=new; _WEU=1"
            fake.page = wdkb
        }.run(20_000)
        assertEquals(RenewOutcome.RENEWED, outcome)
        assertEquals(1, fake.loads)
        assertEquals(1, fake.adopted)
    }

    @Test fun onlyWafCookieChangeIsNotRenewal() {
        // 模块页每次加载都会刷新 _WEU，但 JSESSIONID 没变，不能当成续期成功
        val fake = Fake()
        fake.verify = { VerifyOutcome.EXPIRED }
        val outcome = fake.renewal {
            fake.cookie = "JSESSIONID=old; _WEU=2"
            fake.page = wdkb
        }.run(5_000)
        assertEquals(RenewOutcome.TIMEOUT, outcome)
        assertEquals(0, fake.adopted)
        assertTrue(fake.verifications > 0)
    }

    @Test fun preAuthSessionThenAuthenticatedSession() {
        val fake = Fake()
        var phase = 0
        fake.verify = { value ->
            if (value.contains("JSESSIONID=auth")) VerifyOutcome.OK else VerifyOutcome.EXPIRED
        }
        fake.onTick = {
            when {
                phase == 0 && fake.time >= 1_000 -> {
                    phase = 1
                    // 跳 CAS 前 jwapp 可能先下发一个未认证的 JSESSIONID
                    fake.cookie = "JSESSIONID=preauth; _WEU=2"
                    fake.page = wdkb
                }
                phase == 1 && fake.time >= 3_000 -> {
                    phase = 2
                    fake.cookie = "JSESSIONID=auth; _WEU=3"
                    fake.page = wdkb
                }
            }
        }
        val outcome = fake.renewal().run(20_000)
        assertEquals(RenewOutcome.RENEWED, outcome)
        assertEquals(1, fake.adopted)
        assertTrue("preauth and auth should both be probed", fake.verifications >= 2)
    }

    @Test fun renderedLoginPageMeansPasswordNeeded() {
        val fake = Fake()
        val outcome = fake.renewal { fake.page = casLogin }.run(20_000)
        assertEquals(RenewOutcome.NEEDS_PASSWORD, outcome)
        assertTrue("waited ${fake.time}ms", fake.time < 20_000)
    }

    @Test fun loginPageThatAutoRedirectsIsNotPasswordNeeded() {
        // 学校统一认证还有效时，登录页只是中间页，几秒后会自动跳回教务
        val fake = Fake()
        fake.onTick = {
            if (fake.time >= 3_000 && fake.page == casLogin) {
                fake.cookie = "JSESSIONID=auth; _WEU=2"
                fake.page = wdkb
            }
        }
        val outcome = fake.renewal { fake.page = casLogin }.run(30_000)
        assertEquals(RenewOutcome.RENEWED, outcome)
    }

    @Test fun returnedToJwappWithValidSessionMeansRenewed() {
        val fake = Fake()
        val outcome = fake.renewal { fake.page = wdkb }.run(20_000)
        assertEquals(RenewOutcome.RENEWED, outcome)
        assertEquals(1, fake.adopted)
    }

    @Test fun returnedToJwappButSessionExpiredKeepsWaiting() {
        val fake = Fake()
        fake.verify = { VerifyOutcome.EXPIRED }
        val outcome = fake.renewal { fake.page = wdkb }.run(5_000)
        assertEquals(RenewOutcome.TIMEOUT, outcome)
        assertEquals(0, fake.adopted)
    }

    @Test fun unreachableVerificationKeepsWaiting() {
        val fake = Fake()
        fake.verify = { VerifyOutcome.UNREACHABLE }
        val outcome = fake.renewal {
            fake.cookie = "JSESSIONID=new; _WEU=1"
            fake.page = wdkb
        }.run(5_000)
        assertEquals(RenewOutcome.TIMEOUT, outcome)
        assertEquals(0, fake.adopted)
    }

    @Test fun adoptFailureDoesNotReportRenewed() {
        // 续期期间用户退出登录：epoch 票失效，adopt 返回 false
        val fake = Fake()
        fake.adoptResult = false
        val outcome = fake.renewal {
            fake.cookie = "JSESSIONID=new; _WEU=1"
            fake.page = wdkb
        }.run(5_000)
        assertEquals(RenewOutcome.TIMEOUT, outcome)
        assertTrue(fake.adopted > 0)
    }

    @Test fun loadFailureIsNetworkErrorNotLogout() {
        val fake = Fake()
        val outcome = fake.renewal { fake.error = "net::ERR_CONNECTION_TIMED_OUT" }.run(20_000)
        assertEquals(RenewOutcome.NETWORK_ERROR, outcome)
    }

    @Test fun silentTimeoutWhenNothingHappens() {
        val fake = Fake()
        val outcome = fake.renewal().run(20_000)
        assertEquals(RenewOutcome.TIMEOUT, outcome)
        assertTrue(fake.time >= 20_000)
    }

    @Test fun sessionIdParsing() {
        assertEquals("abc", SilentRenewal.sessionId("JSESSIONID=abc; _WEU=x"))
        assertEquals("abc", SilentRenewal.sessionId("_WEU=x; JSESSIONID=abc"))
        assertNull(SilentRenewal.sessionId("_WEU=x"))
        assertNull(SilentRenewal.sessionId(null))
        assertNull(SilentRenewal.sessionId("JSESSIONID=; _WEU=x"))
    }

    @Test fun pageClassification() {
        assertTrue(SilentRenewal.isLoginPage("http://jwxt.ctgu.edu.cn/jwapp/sys/yjsrzfwapp/dbLogin/main.do"))
        assertTrue(SilentRenewal.isLoginPage(casLogin))
        assertFalse(SilentRenewal.isLoginPage(wdkb))

        assertTrue(SilentRenewal.isJwappPage(wdkb))
        assertTrue(SilentRenewal.isJwappPage("https://jwxt.ctgu.edu.cn/jwapp/sys/wdkb/*default/index.do"))
        assertFalse(SilentRenewal.isJwappPage(casLogin))
        assertFalse(SilentRenewal.isJwappPage("https://example.com/jwxt.ctgu.edu.cn"))
    }

    @Test fun warmupTrackerIgnoresStaleGenerationCallbacks() {
        val tracker = WarmupTracker()
        val g1 = tracker.begin()
        val g2 = tracker.begin()
        tracker.onStarted(g1, wdkb)
        assertFalse(tracker.onFinished(g1, wdkb))
        tracker.onFailed(g1, "err")
        val snap = tracker.snapshot()
        assertEquals(g2, snap.generation)
        assertNull(snap.startedUrl)
        assertNull(snap.finishedUrl)
        assertNull(snap.error)
    }

    @Test fun warmupTrackerRecordsCurrentGenerationLifecycle() {
        val tracker = WarmupTracker()
        val g1 = tracker.begin()
        tracker.onStarted(g1, casLogin)
        assertEquals(casLogin, tracker.snapshot().startedUrl)
        assertNull(tracker.snapshot().finishedUrl)
        assertTrue(tracker.onFinished(g1, wdkb))
        assertEquals(wdkb, tracker.snapshot().finishedUrl)
        val g2 = tracker.begin()
        assertEquals(g2, tracker.snapshot().generation)
        assertNull(tracker.snapshot().finishedUrl)
        tracker.onFailed(g2, "net::ERR_TIMED_OUT")
        assertEquals("net::ERR_TIMED_OUT", tracker.snapshot().error)
    }
}
