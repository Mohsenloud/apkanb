package com.rangoresin.factor

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.LayoutInflater
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var serverConfig: ServerConfig
    private lateinit var rootContainer: View
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var splashOverlay: View
    private lateinit var txtSplashStatus: TextView
    private lateinit var errorOverlay: View
    private lateinit var txtErrorDetail: TextView
    private lateinit var btnRetry: MaterialButton
    private lateinit var btnSwitchServer: MaterialButton
    private lateinit var btnServerSettings: MaterialButton

    private val executor = Executors.newFixedThreadPool(2)
    private var lastBackPressedAt = 0L
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var attemptedFailoverThisSession = false
    private var isInitialLoadDone = false
    private var mainFrameFailed = false

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        val uris = if (result.resultCode == Activity.RESULT_OK) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val request = pendingPermissionRequest ?: return@registerForActivityResult
        pendingPermissionRequest = null
        val grantedResources = mutableListOf<String>()
        if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
            grants[Manifest.permission.RECORD_AUDIO] == true
        ) {
            grantedResources.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        }
        if (request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
            grants[Manifest.permission.CAMERA] == true
        ) {
            grantedResources.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        }

        if (grantedResources.isNotEmpty()) {
            request.grant(grantedResources.toTypedArray())
        } else {
            request.deny()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        serverConfig = ServerConfig(this)
        bindViews()
        setupEdgeToEdgeInsets()
        applySystemBarsAppearance(isSystemDarkMode())
        setupSwipeRefresh()
        setupErrorButtons()
        setupBackNavigation()
        configureWebView()

        if (!handleShortcutIntent(intent)) {
            connectWithOptionalFailover()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        pendingPermissionRequest?.deny()
        pendingPermissionRequest = null
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        executor.shutdownNow()
        webView.destroy()
        super.onDestroy()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)
        splashOverlay = findViewById(R.id.splashOverlay)
        txtSplashStatus = findViewById(R.id.txtSplashStatus)
        errorOverlay = findViewById(R.id.errorOverlay)
        txtErrorDetail = findViewById(R.id.txtErrorDetail)
        btnRetry = findViewById(R.id.btnRetry)
        btnSwitchServer = findViewById(R.id.btnSwitchServer)
        btnServerSettings = findViewById(R.id.btnServerSettings)
    }

    private fun setupEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    private fun isSystemDarkMode(): Boolean {
        val mode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun applySystemBarsAppearance(isDark: Boolean) {
        val bgColor = if (isDark) Color.parseColor("#0F172A") else Color.parseColor("#F8FAFC")
        rootContainer.setBackgroundColor(bgColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = bgColor
        @Suppress("DEPRECATION")
        window.navigationBarColor = bgColor
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }

    private fun setupSwipeRefresh() {
        swipeRefresh.setColorSchemeColors(ContextCompat.getColor(this, R.color.brand_emerald))
        swipeRefresh.setOnRefreshListener {
            if (errorOverlay.visibility == View.VISIBLE) {
                swipeRefresh.isRefreshing = false
                connectWithOptionalFailover()
            } else {
                mainFrameFailed = false
                webView.reload()
            }
        }
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            webView.scrollY > 0
        }
    }

    private fun setupErrorButtons() {
        btnRetry.setOnClickListener {
            attemptedFailoverThisSession = false
            connectWithOptionalFailover()
        }
        btnSwitchServer.setOnClickListener {
            val alt = serverConfig.getAlternateSlot() ?: return@setOnClickListener
            serverConfig.activeSlot = alt
            attemptedFailoverThisSession = true
            loadActiveServer()
        }
        btnServerSettings.setOnClickListener {
            showServerSettingsDialog()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (errorOverlay.visibility != View.VISIBLE && webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressedAt < 2000L) {
                    finish()
                } else {
                    lastBackPressedAt = now
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.exit_confirm_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
    }

    private fun handleShortcutIntent(intent: Intent?): Boolean {
        return when (intent?.action) {
            ACTION_SERVER_SETTINGS -> {
                if (!isInitialLoadDone) {
                    loadActiveServer()
                }
                showServerSettingsDialog()
                true
            }
            ACTION_CLEAR_CACHE -> {
                webView.clearCache(true)
                Toast.makeText(this, "حافظه موقت برنامه پاک‌سازی شد", Toast.LENGTH_SHORT).show()
                attemptedFailoverThisSession = false
                connectWithOptionalFailover()
                true
            }
            else -> false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, false)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowContentAccess = true
        settings.allowFileAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mediaPlaybackRequiresUserGesture = false
        settings.userAgentString = "${settings.userAgentString} FactorSazAndroid/${BuildConfig.VERSION_NAME}"

        val bridge = NativeBridge(
            context = this,
            onPrintRequested = { printCurrentWebViewPage() },
            onDarkModeChanged = { isDark -> applySystemBarsAppearance(isDark) },
            onOpenServerSettings = { showServerSettingsDialog() }
        )
        webView.addJavascriptInterface(bridge, "AndroidBridge")

        webView.setDownloadListener(createDownloadListener())
        webView.webViewClient = createWebViewClient()
        webView.webChromeClient = createWebChromeClient()
    }

    private fun connectWithOptionalFailover() {
        showSplash("در حال بررسی اتصال به سرور...")
        errorOverlay.visibility = View.GONE
        mainFrameFailed = false

        val currentSlot = serverConfig.activeSlot
        val currentUrl = serverConfig.getUrlForSlot(currentSlot)
        val altSlot = serverConfig.getAlternateSlot()

        if (!serverConfig.autoFailover || altSlot == null) {
            loadUrl(currentUrl)
            return
        }

        executor.execute {
            val primaryCheck = HealthChecker.check(currentUrl)
            if (primaryCheck.ok) {
                runOnUiThread { loadUrl(currentUrl) }
                return@execute
            }

            val altUrl = serverConfig.getUrlForSlot(altSlot)
            val altCheck = HealthChecker.check(altUrl)
            runOnUiThread {
                if (altCheck.ok) {
                    serverConfig.activeSlot = altSlot
                    attemptedFailoverThisSession = true
                    val label = if (altSlot == ServerSlot.BACKUP) {
                        "اتصال خودکار به سرور پشتیبان ایران انجام شد"
                    } else {
                        "اتصال خودکار به سرور اصلی برقرار شد"
                    }
                    Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
                    loadUrl(altUrl)
                } else {
                    loadUrl(currentUrl)
                }
            }
        }
    }

    private fun loadActiveServer() {
        showSplash("در حال اتصال به سرور...")
        errorOverlay.visibility = View.GONE
        mainFrameFailed = false
        loadUrl(serverConfig.getActiveUrl())
    }

    private fun loadUrl(url: String) {
        val normalized = ServerConfig.normalizeHttpsUrl(url)
        if (normalized == null) {
            showOfflineError("آدرس سرور معتبر (HTTPS) نیست")
            return
        }
        webView.loadUrl(normalized)
    }

    private fun showSplash(statusText: String) {
        if (!isInitialLoadDone) {
            txtSplashStatus.text = statusText
            splashOverlay.alpha = 1f
            splashOverlay.visibility = View.VISIBLE
        }
    }

    private fun hideSplash() {
        if (splashOverlay.visibility == View.VISIBLE) {
            splashOverlay.animate()
                .alpha(0f)
                .setDuration(220L)
                .withEndAction {
                    splashOverlay.visibility = View.GONE
                    splashOverlay.alpha = 1f
                }
                .start()
        }
        isInitialLoadDone = true
    }

    private fun showOfflineError(detail: String) {
        swipeRefresh.isRefreshing = false
        progressBar.visibility = View.GONE
        hideSplash()
        txtErrorDetail.text = "${serverConfig.getActiveUrl()}\n$detail"

        val altSlot = serverConfig.getAlternateSlot()
        if (altSlot != null) {
            btnSwitchServer.visibility = View.VISIBLE
            btnSwitchServer.text = if (altSlot == ServerSlot.BACKUP) {
                getString(R.string.btn_switch_backup)
            } else {
                getString(R.string.btn_switch_primary)
            }
        } else {
            btnSwitchServer.visibility = View.GONE
        }

        errorOverlay.visibility = View.VISIBLE
    }

    private fun createWebViewClient(): WebViewClient {
        return object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri = request.url ?: return true
                val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()

                if (serverConfig.isTrustedUri(uri)) {
                    return false
                }

                return when (scheme) {
                    "tel", "mailto", "sms", "tg", "whatsapp" -> {
                        openExternalIntent(uri)
                        true
                    }
                    "https", "http" -> {
                        openExternalIntent(uri)
                        true
                    }
                    else -> true
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                mainFrameFailed = false
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                progressBar.visibility = View.GONE

                if (!mainFrameFailed) {
                    errorOverlay.visibility = View.GONE
                    hideSplash()
                    val parsed = url?.let { Uri.parse(it) }
                    if (serverConfig.isTrustedUri(parsed)) {
                        injectBridgeHelpers(view)
                    }
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (!request.isForMainFrame) return
                mainFrameFailed = true
                handleMainFrameFailure(error.description?.toString() ?: "خطا در بارگذاری صفحه")
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (!request.isForMainFrame) return
                val code = errorResponse.statusCode
                if (code == 502 || code == 503 || code == 504) {
                    mainFrameFailed = true
                    handleMainFrameFailure("سرور موقتاً در دسترس نیست (HTTP $code)")
                }
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError
            ) {
                handler.cancel()
                mainFrameFailed = true
                showOfflineError("گواهی امنیتی SSL سرور نامعتبر است")
            }
        }
    }

    private fun handleMainFrameFailure(detail: String) {
        val altSlot = serverConfig.getAlternateSlot()
        if (serverConfig.autoFailover && altSlot != null && !attemptedFailoverThisSession) {
            attemptedFailoverThisSession = true
            val altUrl = serverConfig.getUrlForSlot(altSlot)
            executor.execute {
                val altCheck = HealthChecker.check(altUrl)
                runOnUiThread {
                    if (altCheck.ok) {
                        serverConfig.activeSlot = altSlot
                        Toast.makeText(
                            this,
                            if (altSlot == ServerSlot.BACKUP) {
                                "سرور اصلی در دسترس نبود؛ اتصال به سرور پشتیبان ایران"
                            } else {
                                "اتصال به سرور اصلی"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                        loadUrl(altUrl)
                    } else {
                        showOfflineError(detail)
                    }
                }
            }
        } else {
            showOfflineError(detail)
        }
    }

    private fun createWebChromeClient(): WebChromeClient {
        return object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback?.onReceiveValue(null)
                    this@MainActivity.filePathCallback = null
                    Toast.makeText(
                        this@MainActivity,
                        "امکان باز کردن انتخابگر فایل وجود ندارد",
                        Toast.LENGTH_SHORT
                    ).show()
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                if (!serverConfig.isTrustedUri(request.origin)) {
                    request.deny()
                    return
                }

                val neededRuntime = mutableListOf<String>()
                if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    neededRuntime.add(Manifest.permission.RECORD_AUDIO)
                }
                if (request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.CAMERA
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    neededRuntime.add(Manifest.permission.CAMERA)
                }

                if (neededRuntime.isEmpty()) {
                    val allowed = request.resources.filter {
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                    }
                    if (allowed.isNotEmpty()) {
                        request.grant(allowed.toTypedArray())
                    } else {
                        request.deny()
                    }
                } else {
                    pendingPermissionRequest?.deny()
                    pendingPermissionRequest = request
                    runtimePermissionLauncher.launch(neededRuntime.toTypedArray())
                }
            }
        }
    }

    private fun createDownloadListener(): DownloadListener {
        return DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.isNullOrBlank()) return@DownloadListener
            if (url.startsWith("data:", ignoreCase = true)) {
                val fileName = URLUtil.guessFileName("factor-file", contentDisposition, mimeType)
                webView.evaluateJavascript(
                    "if(window.AndroidBridge){window.AndroidBridge.downloadBlobBase64(${org.json.JSONObject.quote(url)}, ${org.json.JSONObject.quote(fileName)}, ${org.json.JSONObject.quote(mimeType ?: "application/octet-stream")});}",
                    null
                )
                return@DownloadListener
            }

            if (url.startsWith("blob:", ignoreCase = true)) {
                return@DownloadListener
            }

            val parsed = Uri.parse(url)
            if (parsed.scheme?.lowercase(Locale.ROOT) != "https") {
                Toast.makeText(this, "دانلود فقط از آدرس امن HTTPS مجاز است", Toast.LENGTH_SHORT).show()
                return@DownloadListener
            }

            try {
                val fileName = NativeBridge.sanitizeFileName(
                    URLUtil.guessFileName(url, contentDisposition, mimeType)
                )
                val request = DownloadManager.Request(parsed).apply {
                    setMimeType(mimeType)
                    addRequestHeader("User-Agent", userAgent)
                    CookieManager.getInstance().getCookie(url)?.let { cookie ->
                        addRequestHeader("Cookie", cookie)
                    }
                    setTitle(fileName)
                    setDescription("در حال دانلود فایل...")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    } else {
                        @Suppress("DEPRECATION")
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    }
                }
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, "دانلود آغاز شد: $fileName", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "شروع دانلود با خطا مواجه شد", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openExternalIntent(uri: Uri) {
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val intent = if (scheme == "tel") {
            Intent(Intent.ACTION_DIAL, uri)
        } else {
            Intent(Intent.ACTION_VIEW, uri)
        }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "برنامه‌ای برای باز کردن این پیوند یافت نشد", Toast.LENGTH_SHORT).show()
        }
    }

    private fun printCurrentWebViewPage() {
        val printManager = getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val jobName = "${getString(R.string.app_name)} - چاپ"
        val printAdapter = webView.createPrintDocumentAdapter(jobName)
        printManager.print(jobName, printAdapter, PrintAttributes.Builder().build())
    }

    private fun injectBridgeHelpers(view: WebView) {
        val script = """
            (function() {
                if (window.__factorAndroidInjected) return;
                window.__factorAndroidInjected = true;

                function syncTheme() {
                    if (window.AndroidBridge && window.AndroidBridge.setDarkMode) {
                        var isDark = document.documentElement.classList.contains('dark');
                        window.AndroidBridge.setDarkMode(isDark);
                    }
                }
                syncTheme();
                var observer = new MutationObserver(syncTheme);
                observer.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });

                if (window.AndroidBridge && window.AndroidBridge.printCurrentPage) {
                    var origPrint = window.print ? window.print.bind(window) : null;
                    window.print = function() {
                        try { window.AndroidBridge.printCurrentPage(); }
                        catch (e) { if (origPrint) origPrint(); }
                    };
                }

                document.addEventListener('click', function(ev) {
                    var target = ev.target && ev.target.closest ? ev.target.closest('a[download]') : null;
                    if (!target) return;
                    var href = target.getAttribute('href') || '';
                    if (!window.AndroidBridge || !window.AndroidBridge.downloadBlobBase64) return;
                    var filename = target.getAttribute('download') || 'factor-file';

                    if (href.indexOf('data:') === 0) {
                        ev.preventDefault();
                        var mime = href.substring(5).split(';')[0] || 'application/octet-stream';
                        window.AndroidBridge.downloadBlobBase64(href, filename, mime);
                    } else if (href.indexOf('blob:') === 0) {
                        ev.preventDefault();
                        fetch(href)
                            .then(function(r) { return r.blob(); })
                            .then(function(blob) {
                                var reader = new FileReader();
                                reader.onloadend = function() {
                                    window.AndroidBridge.downloadBlobBase64(
                                        String(reader.result || ''),
                                        filename,
                                        blob.type || 'application/octet-stream'
                                    );
                                };
                                reader.readAsDataURL(blob);
                            })
                            .catch(function() {});
                    }
                }, true);
            })();
        """.trimIndent()
        view.evaluateJavascript(script, null)
    }

    private fun showServerSettingsDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_server_settings, null)
        val inputPrimary = dialogView.findViewById<TextInputEditText>(R.id.inputPrimaryUrl)
        val inputBackup = dialogView.findViewById<TextInputEditText>(R.id.inputBackupUrl)
        val rgActive = dialogView.findViewById<RadioGroup>(R.id.rgActiveServer)
        val rbPrimary = dialogView.findViewById<RadioButton>(R.id.rbPrimary)
        val rbBackup = dialogView.findViewById<RadioButton>(R.id.rbBackup)
        val switchAuto = dialogView.findViewById<SwitchMaterial>(R.id.switchAutoFailover)
        val btnTest = dialogView.findViewById<MaterialButton>(R.id.btnTestConnection)
        val txtStatus = dialogView.findViewById<TextView>(R.id.txtTestStatus)

        inputPrimary.setText(serverConfig.primaryUrl)
        inputBackup.setText(serverConfig.backupUrl)
        switchAuto.isChecked = serverConfig.autoFailover
        if (serverConfig.activeSlot == ServerSlot.BACKUP && serverConfig.backupUrl.isNotBlank()) {
            rbBackup.isChecked = true
        } else {
            rbPrimary.isChecked = true
        }

        btnTest.setOnClickListener {
            val primaryText = inputPrimary.text?.toString().orEmpty().trim()
            val backupText = inputBackup.text?.toString().orEmpty().trim()
            val normPrimary = ServerConfig.normalizeHttpsUrl(primaryText)
            val normBackup = if (backupText.isEmpty()) null else ServerConfig.normalizeHttpsUrl(backupText)

            if (normPrimary == null) {
                txtStatus.visibility = View.VISIBLE
                txtStatus.text = "آدرس سرور اصلی باید با https:// شروع شود و معتبر باشد."
                return@setOnClickListener
            }
            if (backupText.isNotEmpty() && normBackup == null) {
                txtStatus.visibility = View.VISIBLE
                txtStatus.text = "آدرس سرور پشتیبان باید با https:// شروع شود و معتبر باشد."
                return@setOnClickListener
            }

            btnTest.isEnabled = false
            txtStatus.visibility = View.VISIBLE
            txtStatus.text = "در حال بررسی وضعیت سرورها..."

            executor.execute {
                val pRes = HealthChecker.check(normPrimary)
                val bRes = normBackup?.let { HealthChecker.check(it) }
                runOnUiThread {
                    btnTest.isEnabled = true
                    val lines = mutableListOf<String>()
                    lines.add(
                        if (pRes.ok) {
                            "سرور اصلی: متصل (${pRes.latencyMs}ms)"
                        } else {
                            "سرور اصلی: قطع (${pRes.errorMessage ?: "خطا"})"
                        }
                    )
                    if (bRes != null) {
                        lines.add(
                            if (bRes.ok) {
                                "سرور پشتیبان ایران: متصل (${bRes.latencyMs}ms)"
                            } else {
                                "سرور پشتیبان ایران: قطع (${bRes.errorMessage ?: "خطا"})"
                            }
                        )
                    }
                    txtStatus.text = lines.joinToString("\n")
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("مدیریت سرورهای برنامه")
            .setView(dialogView)
            .setPositiveButton("ذخیره و اتصال", null)
            .setNegativeButton("انصراف", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val primaryText = inputPrimary.text?.toString().orEmpty().trim()
                val backupText = inputBackup.text?.toString().orEmpty().trim()
                val normPrimary = ServerConfig.normalizeHttpsUrl(primaryText)
                if (normPrimary == null) {
                    inputPrimary.error = "آدرس معتبر با https:// وارد کنید"
                    return@setOnClickListener
                }
                val normBackup = if (backupText.isEmpty()) {
                    ""
                } else {
                    ServerConfig.normalizeHttpsUrl(backupText) ?: run {
                        inputBackup.error = "آدرس معتبر با https:// وارد کنید"
                        return@setOnClickListener
                    }
                }

                serverConfig.primaryUrl = normPrimary
                serverConfig.backupUrl = normBackup
                serverConfig.autoFailover = switchAuto.isChecked
                serverConfig.activeSlot = if (rgActive.checkedRadioButtonId == R.id.rbBackup && normBackup.isNotEmpty()) {
                    ServerSlot.BACKUP
                } else {
                    ServerSlot.PRIMARY
                }

                attemptedFailoverThisSession = false
                dialog.dismiss()
                loadActiveServer()
            }
        }
        dialog.show()
    }

    companion object {
        const val ACTION_SERVER_SETTINGS = "com.rangoresin.factor.ACTION_SERVER_SETTINGS"
        const val ACTION_CLEAR_CACHE = "com.rangoresin.factor.ACTION_CLEAR_CACHE"
    }
}
