package io.github.rmesek.monkeyball.webview

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The game as a web page: the engine's site (WebAssembly, WebGL2), built by `cargo xtask build-web` and copied
 * into the APK's assets (webview/build.gradle.kts), shown in a WebView. The page is the whole game, as in a
 * browser; this activity does only what a browser would do around it. It follows the engine's guide,
 * monkey-ball-rs/docs/ANDROID_WEBVIEW.md:
 *  - the assets are served under an https address, so the page is a secure context and may keep the game
 *    data in its private file system (a file:// page would ask for the disc image at every start);
 *  - the page's file input opens the system's document picker, and gets a copy of the picked file in the
 *    app's cache (the page reads a document's content:// address very slowly);
 *  - the system "back" goes back inside the game while the page has somewhere to go back to;
 *  - the page is paused with the activity, and loaded again if its renderer process dies;
 *  - full screen, the screen kept on, nothing from any other address.
 */
class WebActivity : ComponentActivity() {

    /** The page's view; a new one after the renderer process died. */
    internal lateinit var web: WebView
        private set

    /** Addresses the page asked for that are not its own files, answered with nothing (for the tests). */
    internal val refused = ConcurrentLinkedQueue<String>()

    /** The page's file input, waiting for the document picker. */
    private var fileRequest: ValueCallback<Array<Uri>>? = null

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val request = fileRequest ?: return@registerForActivityResult
        fileRequest = null
        // Always answered, with null when the player cancels: otherwise the page's input stays dead.
        if (uri == null) {
            request.onReceiveValue(null)
            return@registerForActivityResult
        }
        Thread {
            val start = System.nanoTime()
            val file = copyToCache(uri)
            copySeconds = if (file == null) 0.0 else (System.nanoTime() - start) / 1e9
            runOnUiThread { request.onReceiveValue(arrayOf(file?.let(Uri::fromFile) ?: uri)) }
        }.start()
    }

    /**
     * Seconds the last copy took (0 when there was none). The page times its import from the file it is given,
     * after the copy; the metrics add the copy, so the import counts from the picked file as in the native app.
     */
    @Volatile
    private var copySeconds = 0.0

    /**
     * The picked file, copied into the app's cache, or null if it could not be (no space): the page then reads
     * the document itself, as slowly as before. The page reads the image a megabyte at a time (`Blob.slice`);
     * from a document's content:// address every such read was so slow in the WebView that the import took
     * 73 to 80 s on the emulator and about 2 minutes on a phone. From a file in the cache it takes 5 s, and
     * the copy, straight from the document's file descriptor, 1.5 s.
     *
     * The copy (about 500 MB) is kept only while the page may still read it: it goes as soon as the page has
     * stored the game data (Chrome.onConsoleMessage), with every new page (showPage: a new page has no file
     * from before, also after the system ended the process), with the activity (onDestroy) and at the next
     * pick. Only a page whose storage refused the game data reads the copy for the whole session.
     */
    private fun copyToCache(uri: Uri): java.io.File? {
        val dir = java.io.File(cacheDir, PICKED)
        dropCopy()
        // The page shows the file's name ("Opening ..."): the document's, without anything that makes a path.
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        }?.replace('/', '_')?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "image"
        val file = java.io.File(dir, name)
        return try {
            dir.mkdirs()
            contentResolver.openFileDescriptor(uri, "r")!!.use { document ->
                FileInputStream(document.fileDescriptor).channel.use { from ->
                    FileOutputStream(file).channel.use { to ->
                        val size = from.size()
                        var done = 0L
                        while (done < size) done += from.transferTo(done, size - done, to)
                    }
                }
            }
            file
        } catch (e: Exception) {
            Log.w(TAG, "the picked file was not copied, the page reads it directly", e)
            dropCopy()
            null
        }
    }

    /** The copy of the picked file, if any, deleted. */
    private fun dropCopy() {
        java.io.File(cacheDir, PICKED).deleteRecursively()
    }

    /**
     * The system "back": one step back inside the game, through the page's `mbBack()`, which says false at the
     * title; then "back" leaves the app as usual. (Not `WebView.canGoBack()`: the page's history entry, made
     * with `history.pushState`, was not reported to the app by the WebView on the emulator, so "back" left
     * the app from a sub-menu.)
     */
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = web.evaluateJavascript("window.mbBack ? mbBack() : false") { handled ->
            if (handled != "true") finish()
        }
    }

    /** Started from the "Play with metrics" shortcut: the page's frame statistics, and memory below. */
    private var metricsRequested = false

    /** The memory line of the metrics, at the bottom; null without metrics. */
    internal var metrics: TextView? = null
        private set

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        metricsRequested = intent.getBooleanExtra(EXTRA_METRICS, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, back)
        // Immersive: the page gets the whole screen; a swipe from the edge shows the bars for a moment.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        showPage()
    }

    /** The shortcut used while the game already runs (singleTask): metrics need the page loaded again. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_METRICS, false) && !metricsRequested) {
            metricsRequested = true
            dropPage()
            showPage()
        }
    }

    /**
     * A new WebView with the game's page (and the memory line, with metrics). JavaScript is the game itself;
     * the WebView shows only the app's own files (Client below), so lint's warning about it does not apply.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun showPage() {
        // A new page has no file from before: a copy left by the page it replaces, or by a process the system
        // ended without onDestroy, is read by nothing any more.
        dropCopy()
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            // localStorage: where the page keeps the saves when its private file system is missing.
            settings.domStorageEnabled = true
            // Sound from the start, not only after the first touch.
            settings.mediaPlaybackRequiresUserGesture = false
            // The page opens no file:// or content:// address itself; the picked file (its copy in the cache)
            // arrives through the file input.
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportZoom(false)
            webViewClient = Client()
            webChromeClient = Chrome()
        }
        val root = FrameLayout(this)
        root.addView(web)
        metrics = if (metricsRequested) memoryLine(root) else null
        setContentView(root)
        // Keys from a keyboard go to the page from the start, as in a browser's tab.
        web.requestFocus()
        // A page loaded while the activity is not in front (its renderer died in the background) starts
        // paused, like the one it replaces: no frames and no title music behind another app.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) web.onPause()
        web.loadUrl(if (metricsRequested) "$PAGE?fps=1" else PAGE)
    }

    /** The current WebView, off the screen and destroyed (a destroyed view must not stay attached). */
    private fun dropPage() {
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    private inner class Client : WebViewClient() {
        /**
         * Every request of the page: its own files from the assets, nothing else. The address only names the
         * file (`?v=...` and the like are ignored); any other host gets an empty 404, so the app stays
         * offline whatever the page asks for.
         */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            val path = url.path.orEmpty().removePrefix("/")
            if (url.scheme == "https" && url.host == HOST && path.startsWith("site/")) {
                try {
                    val type = mimeType(path)
                    val text = type.startsWith("text/") || type.endsWith("json") || type.endsWith("+xml")
                    return WebResourceResponse(type, if (text) "utf-8" else null, assets.open(path))
                } catch (_: IOException) {
                    // not in the assets: 404 below
                }
            }
            refused.add(url.toString())
            return WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        /** The page never leaves its own address. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != HOST

        /**
         * The page's renderer process died (the system needed its memory, or it crashed). The WebView is
         * dead with it: a new one loads the page again. The game saves as it goes and keeps the game data
         * whole or not at all, so it comes back at the title without asking for the disc image.
         */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            dropPage()
            showPage()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        /**
         * The page's file input. Any file type: .rvz and .gcm have no registered MIME type, so the page's
         * accept list would grey out the right file; the page checks the content itself.
         */
        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean {
            fileRequest?.onReceiveValue(null) // an earlier request that never got an answer
            fileRequest = callback
            pickFile.launch(arrayOf("*/*"))
            return true
        }

        /**
         * "import: stored, 5.3 s" (monkey-ball-rs web/main.js) comes once the game data is stored and the game
         * runs from it, with the import's worker stopped: the copy of the picked file is read by nothing any
         * more. ("import: live" keeps it: that page plays from the file for the whole session.)
         */
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            if (message.message().startsWith("import: stored")) dropCopy()
            return super.onConsoleMessage(message)
        }
    }

    // The page is hidden while the activity is not in front: no frames, no sound, a running stage paused.

    override fun onResume() {
        super.onResume()
        web.onResume()
        if (metrics != null) handler.post(updateMemory)
    }

    override fun onPause() {
        handler.removeCallbacks(updateMemory)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        dropPage()
        dropCopy()
        super.onDestroy()
    }

    /**
     * The memory line under the page's own frame statistics (which come from the engine, `?fps=1`). The app
     * reads its own process (PSS); the page runs in the WebView's renderer, a sandboxed process the app
     * cannot measure, so the line adds the game's WebAssembly memory as the page reports it.
     */
    private fun memoryLine(root: FrameLayout): TextView {
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(16, 8, 16, 8)
        }
        val params = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        root.addView(view, params)
        // Clear of the space system bars and cutouts cover at the bottom.
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).bottom
            v.layoutParams = params.apply { bottomMargin = bottom }
            insets
        }
        return view
    }

    private val updateMemory = object : Runnable {
        override fun run() {
            val pss = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024
            web.evaluateJavascript(PAGE_FIGURES) { json ->
                val (wasm, import) = json.trim('"').split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                val memory = getString(R.string.metrics_memory, pss, wasm)
                metrics?.text = if (import.isEmpty()) {
                    memory
                } else {
                    val page = import.toDouble()
                    val total = String.format(Locale.ROOT, "%.1f", page + copySeconds)
                    val copy = String.format(Locale.ROOT, "%.1f", copySeconds)
                    getString(R.string.metrics_import, total, copy) + "\n" + memory
                }
            }
            handler.postDelayed(this, 5000)
        }
    }

    companion object {
        /** The intent extra the shortcut sets (res/xml/shortcuts.xml). */
        const val EXTRA_METRICS = "metrics"

        /** The address Android reserves for an app's own files, as the WebView documentation suggests. */
        private const val HOST = "appassets.androidplatform.net"

        /** The cache folder with the copy of the picked file. */
        internal const val PICKED = "picked"

        private const val TAG = "MonkeyBallWeb"
        internal const val PAGE = "https://$HOST/site/index.html"

        /**
         * As the page reports them, "wasm|import": the game's WebAssembly memory in MB ("-" before the game
         * runs) and, after an import in this page, its seconds from the picked file to the game data stored
         * and checked (empty otherwise).
         */
        private const val PAGE_FIGURES = "[window.mbPerf ? (mbPerf.wasmMemoryBytes() / 1048576).toFixed(1) : '-', " +
            "window.mbStats && mbStats.importMs ? (mbStats.importMs / 1000).toFixed(1) : ''].join('|')"

        /** By extension, for the files the site has. The worker script must come out as JavaScript. */
        private fun mimeType(path: String) = when (path.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "text/javascript"
            "wasm" -> "application/wasm"
            "json", "webmanifest" -> "application/json"
            "png" -> "image/png"
            "svg" -> "image/svg+xml"
            else -> "application/octet-stream"
        }
    }
}
