package com.example.lcsc_android_erp.core.network

import android.util.Log
import android.webkit.CookieManager
import com.example.lcsc_android_erp.core.datastore.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

data class LcscSessionState(
    val isLoggedIn: Boolean = false,
    val lastLoginAt: Long = 0L,
    val cookieCount: Int = 0,
    val loginRequired: Boolean = false,
)

class LcscSessionManager(
    private val userPreferencesRepository: UserPreferencesRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LcscSessionState())
    val state: StateFlow<LcscSessionState> = _state.asStateFlow()

    val cookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            runCatching {
                val cm = CookieManager.getInstance()
                val urlString = url.toString()
                cookies.forEach { cookie ->
                    cm.setCookie(urlString, cookie.toString())
                }
                cm.flush()
            }.onFailure { error ->
                Log.w(TAG, "saveFromResponse failed for $url", error)
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            return runCatching {
                val rawHeader = CookieManager.getInstance().getCookie(url.toString())
                parseCookieHeader(url, rawHeader)
            }.getOrElse { error ->
                Log.w(TAG, "loadForRequest failed for $url", error)
                emptyList()
            }
        }
    }

    init {
        scope.launch {
            userPreferencesRepository.preferences.collect { prefs ->
                val cookieCount = readSzlcscCookieCount()
                _state.update { current ->
                    current.copy(
                        isLoggedIn = prefs.lcscLoggedIn && cookieCount > 0,
                        lastLoginAt = prefs.lcscLastLoginAt,
                        cookieCount = cookieCount,
                    )
                }
            }
        }
    }

    fun saveSingleCookie(url: String, cookieHeader: String) {
        runCatching {
            val httpUrl = url.toHttpUrl()
            val cm = CookieManager.getInstance()
            cm.setCookie(httpUrl.toString(), cookieHeader)
            cm.flush()
        }.onFailure { error ->
            Log.w(TAG, "saveSingleCookie failed for $url", error)
        }
    }

    fun syncFromWebView(markLoggedIn: Boolean) {
        runCatching {
            CookieManager.getInstance().flush()
        }
        val cookieCount = readSzlcscCookieCount()
        val now = System.currentTimeMillis()
        val effectiveLoggedIn = markLoggedIn && cookieCount > 0
        _state.update { current ->
            current.copy(
                isLoggedIn = effectiveLoggedIn || (current.isLoggedIn && cookieCount > 0),
                lastLoginAt = if (effectiveLoggedIn) now else current.lastLoginAt,
                cookieCount = cookieCount,
                loginRequired = if (effectiveLoggedIn) false else current.loginRequired,
            )
        }
        if (effectiveLoggedIn) {
            scope.launch {
                userPreferencesRepository.setLcscLoginState(loggedIn = true, loginAt = now)
            }
        }
    }

    fun markLoginRequired() {
        _state.update { it.copy(loginRequired = true) }
    }

    fun clearLoginRequired() {
        _state.update { it.copy(loginRequired = false) }
    }

    fun logout(onCompleted: (() -> Unit)? = null) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies {
                cm.flush()
                onCompleted?.invoke()
            }
        }.onFailure {
            Log.w(TAG, "logout cookie cleanup failed", it)
            onCompleted?.invoke()
        }
        _state.update {
            LcscSessionState(
                isLoggedIn = false,
                lastLoginAt = 0L,
                cookieCount = 0,
                loginRequired = false,
            )
        }
        scope.launch {
            userPreferencesRepository.setLcscLoginState(loggedIn = false, loginAt = 0L)
        }
    }

    fun readSzlcscCookieCount(): Int {
        return runCatching {
            val cm = CookieManager.getInstance()
            val names = linkedSetOf<String>()
            listOf(SEARCH_BASE_URL, MEMBER_BASE_URL, HOME_BASE_URL).forEach { target ->
                val raw = cm.getCookie(target)
                parseCookiePairs(raw).forEach { (name, _) -> names += name }
            }
            names.size
        }.getOrDefault(0)
    }

    companion object {
        private const val TAG = "LcscSessionManager"

        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

        const val LOGIN_ENTRY_URL = "https://member.szlcsc.com/"
        const val SEARCH_VERIFY_URL = "https://so.szlcsc.com/global.html?k=C75554"
        const val SEARCH_BASE_URL = "https://so.szlcsc.com/"
        const val MEMBER_BASE_URL = "https://member.szlcsc.com/"
        const val HOME_BASE_URL = "https://www.szlcsc.com/"

        fun parseCookiePairs(rawHeader: String?): List<Pair<String, String>> {
            if (rawHeader.isNullOrBlank()) return emptyList()
            return rawHeader.split(';')
                .mapNotNull { entry ->
                    val trimmed = entry.trim()
                    val eqIndex = trimmed.indexOf('=')
                    if (eqIndex <= 0) {
                        null
                    } else {
                        val name = trimmed.substring(0, eqIndex).trim()
                        val value = trimmed.substring(eqIndex + 1).trim()
                        if (name.isEmpty()) null else name to value
                    }
                }
        }

        fun parseCookieHeader(url: HttpUrl, rawHeader: String?): List<Cookie> {
            return parseCookiePairs(rawHeader).mapNotNull { (name, value) ->
                runCatching {
                    Cookie.Builder()
                        .name(name)
                        .value(value)
                        .domain(url.host)
                        .path("/")
                        .build()
                }.getOrNull()
            }
        }

        fun isLoginWallUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            return lower.contains("passport.jlc.com") ||
                lower.contains("passport.szlcsc.com") ||
                lower.contains("/login")
        }

        fun isMemberAuthenticatedUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            if (isLoginWallUrl(lower)) return false
            return lower.contains("member.szlcsc.com") ||
                lower.contains("member.jlc.com")
        }

        fun looksLikeLoginWallHtml(html: String?): Boolean {
            if (html.isNullOrBlank()) return false
            if (html.contains("id=\"__NEXT_DATA__\"")) return false
            val lower = html.lowercase()
            return lower.contains("passport.jlc.com") ||
                lower.contains("passport.szlcsc.com") ||
                (lower.contains("登录") && (lower.contains("手机号") || lower.contains("账号登录") || lower.contains("扫码登录")))
        }
    }
}
