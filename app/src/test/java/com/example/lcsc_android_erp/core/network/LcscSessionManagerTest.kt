package com.example.lcsc_android_erp.core.network

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LcscSessionManagerTest {

    @Test
    fun parseCookieHeader_parsesMultipleCookiesAndHandlesEqualsInValue() {
        val url = "https://so.szlcsc.com/global.html?k=C75554".toHttpUrl()
        val cookies = LcscSessionManager.parseCookieHeader(
            url = url,
            rawHeader = "SESSION=abc123==; LCSC_TOKEN=xyz; invalid_entry; EMPTY="
        )
        assertEquals(3, cookies.size)
        assertEquals("SESSION", cookies[0].name)
        assertEquals("abc123==", cookies[0].value)
        assertEquals("so.szlcsc.com", cookies[0].domain)
        assertEquals("LCSC_TOKEN", cookies[1].name)
        assertEquals("xyz", cookies[1].value)
        assertEquals("EMPTY", cookies[2].name)
        assertEquals("", cookies[2].value)
    }

    @Test
    fun urlClassification_detectsLoginWallsAndMemberPagesAccurately() {
        assertTrue(
            LcscSessionManager.isLoginWallUrl(
                "https://passport.jlc.com/login?redirectUrl=https%3A%2F%2Fmember.szlcsc.com%2F&appId=LC_PUB"
            )
        )
        assertTrue(LcscSessionManager.isLoginWallUrl("https://passport.szlcsc.com/login"))
        assertFalse(LcscSessionManager.isLoginWallUrl("https://so.szlcsc.com/global.html?k=C75554"))

        assertTrue(LcscSessionManager.isMemberAuthenticatedUrl("https://member.szlcsc.com/member/center.html"))
        assertFalse(
            LcscSessionManager.isMemberAuthenticatedUrl(
                "https://passport.jlc.com/login?redirectUrl=https%3A%2F%2Fmember.szlcsc.com"
            )
        )
    }

    @Test
    fun looksLikeLoginWallHtml_ignoresValidNextDataPagesAndDetectsLoginPages() {
        val validSearchHtml = """<html><body><script id="__NEXT_DATA__">{"props":{}}</script><div>登录</div></body></html>"""
        assertFalse(LcscSessionManager.looksLikeLoginWallHtml(validSearchHtml))

        val loginWallHtml = """<html><body><script>location.href='https://passport.jlc.com/login'</script></body></html>"""
        assertTrue(LcscSessionManager.looksLikeLoginWallHtml(loginWallHtml))
    }
}
