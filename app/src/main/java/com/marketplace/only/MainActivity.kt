package com.marketplace.only

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : AppCompatActivity() {

    private val marketplace = "https://touch.facebook.com/marketplace"
    private lateinit var webView: WebView
    private lateinit var overlay: FrameLayout

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileCallback
        fileCallback = null
        val uris = collectChosenUris(result)
        cameraUri = null
        callback?.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        setContentView(root)

        webView = WebView(this)
        root.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.settings.loadWithOverviewMode = true
        webView.settings.useWideViewPort = true
        webView.settings.allowFileAccess = true
        webView.settings.allowContentAccess = true
        webView.settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:124.0) Gecko/20100101 Firefox/124.0"
        webView.isScrollbarFadingEnabled = true
        webView.scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY

        webView.setOnTouchListener { v, _ ->
            v.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }

        webView.setOverScrollMode(View.OVER_SCROLL_ALWAYS)

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        CookieManager.getInstance().flush()

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                cameraUri = null

                val contentIntent = try {
                    fileChooserParams?.createIntent()
                } catch (_: Exception) {
                    null
                } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }

                if (contentIntent.type.isNullOrBlank()) {
                    contentIntent.type = "image/*"
                }
                if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }

                val cameraIntents = ArrayList<Intent>()
                if (wantsImages(fileChooserParams)) {
                    buildCameraIntent()?.let { cameraIntents.add(it) }
                }

                val chooser = Intent.createChooser(contentIntent, "Elegir foto").apply {
                    if (cameraIntents.isNotEmpty()) {
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, cameraIntents.toTypedArray())
                    }
                }

                return try {
                    fileChooserLauncher.launch(chooser)
                    true
                } catch (_: ActivityNotFoundException) {
                    fileCallback = null
                    filePathCallback?.onReceiveValue(null)
                    false
                }
            }
        }

        overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
            elevation = 10f
            isClickable = false
            isFocusable = false
        }
        root.addView(overlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        webView.webViewClient = object : WebViewClient() {

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleNavigation(url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                if (request?.isForMainFrame == false) return false
                return handleNavigation(request?.url?.toString())
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()

                if (url != null && !isAllowedNavigation(url)) {
                    overlay.visibility = View.VISIBLE
                    view?.loadUrl(marketplace)
                    return
                }

                overlay.visibility = View.GONE
                view?.evaluateJavascript("window._marketplaceWatcher = false;", null)
                injectJs(view)
            }
        }

        webView.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun showOverlay() {
                runOnUiThread {
                    overlay.visibility = View.VISIBLE
                }
            }
        }, "Android")

        webView.loadUrl(marketplace)
    }

    private fun handleNavigation(url: String?): Boolean {
        if (url.isNullOrBlank() || url == "about:blank") return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return true
        if (isAllowedNavigation(url)) return false
        overlay.visibility = View.VISIBLE
        webView.post { webView.loadUrl(marketplace) }
        return true
    }

    private fun isAllowedNavigation(url: String): Boolean {
        if (url == "about:blank") return true
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false

        val host = uri.host?.lowercase() ?: return false
        val onFacebook = host.endsWith("facebook.com") ||
                host.endsWith("fb.com") ||
                host.endsWith("fb.me") ||
                host.endsWith("fbcdn.net") ||
                host.endsWith("fbsbx.com")
        if (!onFacebook) return false
        if (host.endsWith("fbcdn.net") || host.endsWith("fbsbx.com")) return true

        val path = (uri.path ?: "").lowercase()
        if (path.contains("marketplace")) return true
        if (path.isEmpty() || path == "/") return false

        return authPathHints.any { path.contains(it) }
    }

    private fun wantsImages(params: WebChromeClient.FileChooserParams?): Boolean {
        val types = params?.acceptTypes?.filter { it.isNotBlank() }.orEmpty()
        if (types.isEmpty()) return true
        return types.any { type ->
            val value = type.lowercase()
            value.startsWith("image") || value == "*/*"
        }
    }

    private fun buildCameraIntent(): Intent? {
        val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        if (capture.resolveActivity(packageManager) == null) return null

        val photo = File(cacheDir, "mp_capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photo)
        cameraUri = uri
        capture.putExtra(MediaStore.EXTRA_OUTPUT, uri)
        capture.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return capture
    }

    private fun collectChosenUris(result: ActivityResult): Array<Uri>? {
        if (result.resultCode != Activity.RESULT_OK) return null

        val data = result.data
        val chosen = ArrayList<Uri>()
        val clip = data?.clipData
        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { chosen.add(it) }
            }
        } else if (data?.data != null) {
            chosen.add(data.data!!)
        }

        val captured = cameraUri
        if (chosen.isEmpty() && captured != null && uriHasContent(captured)) {
            chosen.add(captured)
        }
        return if (chosen.isEmpty()) null else chosen.toTypedArray()
    }

    private fun uriHasContent(uri: Uri): Boolean {
        return try {
            contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize > 0L } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun injectJs(view: WebView?) {
        val js = """
            (function() {
                if (window._marketplaceWatcher) return;
                window._marketplaceWatcher = true;

                var MARKET = 'https://touch.facebook.com/marketplace';
                var auth = ['/login','/checkpoint','/recover','/auth','/two_factor','/twofactor','/approvals','/confirmemail','/confirm_email','/confirmation','/signup','/reg','/r.php','/cookie','/privacy','/consent','/save-device','/device-based','/nux','/getting_started','/interstitial','/login_alerts','/security'];

                function isAllowed(url) {
                    try {
                        var a = document.createElement('a');
                        a.href = url;
                        var host = (a.hostname || '').toLowerCase();
                        var path = (a.pathname || '').toLowerCase();
                        var facebook = host.indexOf('facebook.com') !== -1 || host.indexOf('fb.com') !== -1 || host.indexOf('fb.me') !== -1 || host.indexOf('fbcdn.net') !== -1 || host.indexOf('fbsbx.com') !== -1;
                        if (!facebook) return false;
                        if (host.indexOf('fbcdn.net') !== -1 || host.indexOf('fbsbx.com') !== -1) return true;
                        if (path.indexOf('marketplace') !== -1) return true;
                        if (!path || path === '/') return false;
                        for (var i = 0; i < auth.length; i++) {
                            if (path.indexOf(auth[i]) !== -1) return true;
                        }
                        return false;
                    } catch (e) {
                        return false;
                    }
                }

                function pullBack() {
                    try { Android.showOverlay(); } catch (e) {}
                    window.location.replace(MARKET);
                }

                document.addEventListener('click', function(e) {
                    var node = e.target;
                    var anchor = null;
                    while (node) {
                        if (node.tagName === 'A') { anchor = node; break; }
                        node = node.parentElement;
                    }
                    if (!anchor) return;
                    var href = anchor.href || '';
                    if (!href || href === '#' || href.indexOf('javascript:') === 0) return;
                    if (href.indexOf('http') !== 0) return;
                    if (!isAllowed(href)) {
                        e.preventDefault();
                        e.stopPropagation();
                        pullBack();
                    }
                }, true);

                var push = history.pushState;
                var replace = history.replaceState;
                history.pushState = function() {
                    push.apply(history, arguments);
                    if (!isAllowed(window.location.href)) pullBack();
                };
                history.replaceState = function() {
                    replace.apply(history, arguments);
                    if (!isAllowed(window.location.href)) pullBack();
                };
                window.addEventListener('popstate', function() {
                    if (!isAllowed(window.location.href)) pullBack();
                });

                document.addEventListener('touchmove', function(e) {
                    e.stopPropagation();
                }, { passive: true });

                function hideElements() {
                    var style = document.getElementById('_mp_style');
                    if (!style) {
                        style = document.createElement('style');
                        style.id = '_mp_style';
                        document.head && document.head.appendChild(style);
                    }
                    style.innerHTML = `
                        [role="tablist"] { display: none !important; }
                        [role="banner"] { display: none !important; }
                        [aria-label="Menú"] { display: none !important; }
                        [aria-label="Menu"] { display: none !important; }
                        [aria-label="Buscar en Facebook"] { display: none !important; }
                        [aria-label="Facebook"] { display: none !important; }
                        svg[viewBox="0 0 44 44"] { display: none !important; }
                        html, body { overflow-y: auto !important; touch-action: pan-y !important; }
                        * { touch-action: pan-y pinch-zoom !important; }
                        [style*="overflow: hidden"], [style*="overflow:hidden"] { overflow-y: auto !important; overflow-x: hidden !important; }
                    `;
                }

                setInterval(function() {
                    var url = window.location.href;
                    if (!url || url === 'about:blank') return;
                    if (!isAllowed(url)) {
                        pullBack();
                        return;
                    }
                    hideElements();
                }, 50);
            })();
        """.trimIndent()

        view?.evaluateJavascript(js, null)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        CookieManager.getInstance().flush()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    companion object {
        private val authPathHints = listOf(
            "/login",
            "/checkpoint",
            "/recover",
            "/auth",
            "/two_factor",
            "/twofactor",
            "/approvals",
            "/confirmemail",
            "/confirm_email",
            "/confirmation",
            "/signup",
            "/reg",
            "/r.php",
            "/cookie",
            "/privacy",
            "/consent",
            "/save-device",
            "/device-based",
            "/nux",
            "/getting_started",
            "/interstitial",
            "/login_alerts",
            "/security"
        )
    }
}
