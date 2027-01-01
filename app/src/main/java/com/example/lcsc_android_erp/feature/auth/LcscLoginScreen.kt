package com.example.lcsc_android_erp.feature.auth

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.lcsc_android_erp.LcscApplication
import com.example.lcsc_android_erp.R
import com.example.lcsc_android_erp.core.network.LcscSessionManager
import com.example.lcsc_android_erp.domain.repository.LcscCatalogRepository
import kotlinx.coroutines.launch

@Composable
fun LcscLoginRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val appContainer = (LocalContext.current.applicationContext as LcscApplication).appContainer
    LcscLoginScreen(
        sessionManager = appContainer.lcscSessionManager,
        lcscCatalogRepository = appContainer.lcscCatalogRepository,
        onBack = onBack,
        modifier = modifier
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LcscLoginScreen(
    sessionManager: LcscSessionManager,
    lcscCatalogRepository: LcscCatalogRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val sessionState by sessionManager.state.collectAsStateWithLifecycle()

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(LcscSessionManager.LOGIN_ENTRY_URL) }
    var loadProgress by remember { mutableFloatStateOf(0f) }
    var isLoading by remember { mutableStateOf(true) }
    var autoSyncedSearchOnce by remember { mutableStateOf(false) }
    var isVerifyingApi by remember { mutableStateOf(false) }
    var useDesktopUa by remember { mutableStateOf(true) }

    BackHandler {
        val view = webViewRef
        if (view != null && view.canGoBack()) {
            view.goBack()
        } else {
            sessionManager.syncFromWebView(markLoggedIn = sessionState.isLoggedIn)
            onBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            sessionManager.syncFromWebView(markLoggedIn = sessionState.isLoggedIn)
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(tonalElevation = 2.dp) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            sessionManager.syncFromWebView(markLoggedIn = sessionState.isLoggedIn)
                            onBack()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.lcsc_login_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (sessionState.isLoggedIn) {
                                stringResource(R.string.lcsc_login_status_logged_in, sessionState.cookieCount)
                            } else {
                                currentUrl
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.printer_refresh)
                        )
                    }
                    TextButton(
                        onClick = {
                            sessionManager.syncFromWebView(markLoggedIn = true)
                            Toast.makeText(
                                context,
                                context.getString(R.string.lcsc_login_synced_toast),
                                Toast.LENGTH_SHORT
                            ).show()
                            onBack()
                        }
                    ) {
                        Text(text = stringResource(R.string.lcsc_login_done))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            autoSyncedSearchOnce = false
                            webViewRef?.loadUrl(LcscSessionManager.LOGIN_ENTRY_URL)
                        }
                    ) {
                        Text(text = stringResource(R.string.lcsc_login_open_passport))
                    }
                    OutlinedButton(
                        onClick = {
                            webViewRef?.loadUrl(LcscSessionManager.SEARCH_VERIFY_URL)
                        }
                    ) {
                        Text(text = stringResource(R.string.lcsc_login_open_search_sync))
                    }
                    Button(
                        onClick = {
                            if (isVerifyingApi) return@Button
                            isVerifyingApi = true
                            sessionManager.syncFromWebView(markLoggedIn = true)
                            coroutineScope.launch {
                                val detail = runCatching {
                                    lcscCatalogRepository.lookupByPartNumber("C75554")
                                }.getOrNull()
                                isVerifyingApi = false
                                val msg = if (detail != null) {
                                    context.getString(
                                        R.string.lcsc_login_verify_success,
                                        detail.name ?: detail.partNumber
                                    )
                                } else {
                                    context.getString(R.string.lcsc_login_verify_failed)
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        },
                        enabled = !isVerifyingApi
                    ) {
                        Text(
                            text = if (isVerifyingApi) {
                                stringResource(R.string.lcsc_login_verifying)
                            } else {
                                stringResource(R.string.lcsc_login_verify_api)
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            useDesktopUa = !useDesktopUa
                            webViewRef?.let { view ->
                                view.settings.userAgentString = if (useDesktopUa) {
                                    LcscSessionManager.DESKTOP_USER_AGENT
                                } else {
                                    WebSettings.getDefaultUserAgent(context)
                                }
                                view.reload()
                            }
                        }
                    ) {
                        Text(
                            text = if (useDesktopUa) {
                                stringResource(R.string.lcsc_login_switch_mobile_ua)
                            } else {
                                stringResource(R.string.lcsc_login_switch_desktop_ua)
                            }
                        )
                    }
                    if (sessionState.isLoggedIn || sessionState.cookieCount > 0) {
                        TextButton(
                            onClick = {
                                autoSyncedSearchOnce = false
                                sessionManager.logout {
                                    webViewRef?.post {
                                        webViewRef?.clearCache(true)
                                        webViewRef?.loadUrl(LcscSessionManager.LOGIN_ENTRY_URL)
                                    }
                                }
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.lcsc_login_logout_done),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        ) {
                            Text(text = stringResource(R.string.lcsc_login_logout))
                        }
                    }
                }

                if (isLoading && loadProgress in 0.01f..0.99f) {
                    LinearProgressIndicator(
                        progress = { loadProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    HorizontalDivider()
                }
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)

                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.userAgentString = LcscSessionManager.DESKTOP_USER_AGENT

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress / 100f
                            isLoading = newProgress < 100
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase().orEmpty()
                            return scheme != "http" && scheme != "https"
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            if (!url.isNullOrBlank()) {
                                currentUrl = url
                            }
                            isLoading = true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            isLoading = false
                            if (!url.isNullOrBlank()) {
                                currentUrl = url
                            }
                            val loggedInMember = LcscSessionManager.isMemberAuthenticatedUrl(url)
                            val onSearchOk = url != null &&
                                url.contains("so.szlcsc.com", ignoreCase = true) &&
                                !LcscSessionManager.isLoginWallUrl(url)

                            if (loggedInMember) {
                                sessionManager.syncFromWebView(markLoggedIn = true)
                                if (!autoSyncedSearchOnce) {
                                    autoSyncedSearchOnce = true
                                    Toast.makeText(
                                        ctx,
                                        ctx.getString(R.string.lcsc_login_auto_syncing_search),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    view?.loadUrl(LcscSessionManager.SEARCH_VERIFY_URL)
                                }
                            } else if (onSearchOk) {
                                sessionManager.syncFromWebView(
                                    markLoggedIn = sessionManager.state.value.isLoggedIn || autoSyncedSearchOnce
                                )
                            }
                        }
                    }

                    loadUrl(LcscSessionManager.LOGIN_ENTRY_URL)
                    webViewRef = this
                }
            }
        )
    }
}
