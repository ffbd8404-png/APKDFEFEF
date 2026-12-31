package com.quantumxpro.app

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.security.MessageDigest

class MainActivity : AppCompatActivity() {

    companion object {
        init {
            System.loadLibrary("qxnative")
        }
        private const val PREFS_NAME = "qx_native_vault"
        private const val KEY_LICENSE = "license_key"
    }

    private external fun nativeGetTargetUrl(certSha256: String): String
    private external fun nativeGetSalt(): String

    private lateinit var webView: WebView
    private lateinit var nativeDeviceId: String
    private var resolvedTargetUrl: String = ""

    @SuppressLint("SetJavaScriptEnabled", "HardwareIds")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        if (isTamperedOrDebugged()) {
            finishAffinity()
            return
        }

        val certHash = getAppSigningCertSha256()
        resolvedTargetUrl = nativeGetTargetUrl(certHash)
        if (resolvedTargetUrl.isEmpty()) {
            finishAffinity()
            return
        }

        nativeDeviceId = computeImmutableAndroidId()

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = false
                displayZoomControls = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }

            addJavascriptInterface(AndroidBridge(), "AndroidInterface")

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val host = uri.host?.lowercase() ?: ""
                    val targetHost = Uri.parse(resolvedTargetUrl).host?.lowercase() ?: ""
                    if (host == targetHost || host.endsWith(".$targetHost")) {
                        return false
                    }
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: Exception) { }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    injectNativeVault()
                }
            }
        }

        setContentView(webView)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl(resolvedTargetUrl)
    }

    private fun isTamperedOrDebugged(): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return isDebuggable
    }

    @Suppress("DEPRECATION")
    private fun getAppSigningCertSha256(): String {
        return try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return ""
                if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            } else {
                val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                info.signatures
            }
            val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return ""
            MessageDigest.getInstance("SHA-256").digest(certBytes).joinToString("") { "%02X".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    @SuppressLint("HardwareIds")
    private fun computeImmutableAndroidId(): String {
        val raw = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN"
        val salt = nativeGetSalt().ifEmpty { "QX_ANDROID_ID|" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$salt$raw".toByteArray(Charsets.UTF_8))
        val hex = digest.take(4).joinToString("") { "%02X".format(it) }
        return "QX-$hex"
    }

    private fun injectNativeVault() {
        val savedKey = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LICENSE, "") ?: ""
        val safeDev = JSONObject.quote(nativeDeviceId)
        val safeKey = JSONObject.quote(savedKey)

        val js = """
            (function(){
                try {
                    var devId = $safeDev;
                    var licKey = $safeKey;
                    localStorage.setItem('QUANTUM_DEVICE_ID', devId);
                    sessionStorage.setItem('QUANTUM_DEVICE_ID', devId);
                    if (licKey && !localStorage.getItem('QUANTUM_LICENSE_KEY')) {
                        localStorage.setItem('QUANTUM_LICENSE_KEY', licKey);
                    }
                    function hookAndRun() {
                        if (!window._qxApkVerifyHooked && typeof window.verifyLicense === 'function') {
                            window._qxApkVerifyHooked = true;
                            var orig = window.verifyLicense;
                            window.verifyLicense = function(k, isAuto) {
                                if (k && typeof k === 'string' && k.trim()) {
                                    try { window.AndroidInterface.saveLicenseKey(k.trim()); } catch(e){}
                                }
                                return orig.apply(this, arguments);
                            };
                        }
                        var gate = document.getElementById('security-gate');
                        if (licKey && !window._qxApkAutoRan && typeof window.verifyLicense === 'function' && gate && !gate.classList.contains('hidden')) {
                            window._qxApkAutoRan = true;
                            var inp = document.getElementById('key-input');
                            if (inp && !inp.value) inp.value = licKey;
                            window.verifyLicense(licKey, true);
                        }
                    }
                    hookAndRun();
                    setTimeout(hookAndRun, 400);
                    setTimeout(hookAndRun, 1200);
                    setTimeout(hookAndRun, 2500);
                } catch(e) {}
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun getDeviceId(): String = nativeDeviceId

        @JavascriptInterface
        fun isNativeApk(): Boolean = true

        @JavascriptInterface
        fun getLicenseKey(): String {
            return getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LICENSE, "") ?: ""
        }

        @JavascriptInterface
        fun saveLicenseKey(key: String?) {
            val clean = key?.trim() ?: ""
            if (clean.isNotEmpty()) {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LICENSE, clean)
                    .apply()
            }
        }

        @JavascriptInterface
        fun getClipboardText(): String {
            return try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: ""
            } catch (_: Exception) {
                ""
            }
        }
    }
}
