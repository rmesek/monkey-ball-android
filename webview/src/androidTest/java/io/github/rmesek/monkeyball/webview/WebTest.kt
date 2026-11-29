package io.github.rmesek.monkeyball.webview

import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The WebView app on a device or emulator: the activity, the WebView and the engine's page. Run from Android
 * Studio or with `./gradlew :webview:connectedDebugAndroidTest`.
 *
 * As in app/ (GameTest): each test in a process of its own; the import needs the disc image in Downloads
 * and the tests after it need the game data it stores, and each is skipped without them; and the document picker is worked through UiAutomation. The page is
 * asked what it shows through its own hooks for automated checks (`mbPerf.status()`, `mbStats`), the ones
 * the engine's browser test uses.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WebTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** Where the WebView keeps the page's storage: the game data and the saves. */
    private val storage = File(instrumentation.targetContext.dataDir, "app_webview")

    @Test
    fun aFirstStartAsksForTheDiscImageAndRequestsNothingElse() {
        storage.deleteRecursively()
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        waitFor(scenario, "the pick button", 30) { js(scenario, "!document.getElementById('pick').disabled") == "true" }
        assertEquals("a secure context", "true", js(scenario, "window.isSecureContext"))
        assertEquals("WebGL2", "true", js(scenario, "!!document.createElement('canvas').getContext('webgl2')"))
        assertEquals("addresses outside the assets", emptyList<String>(), refused(scenario))
    }

    @Test
    fun importsTheDiscImageAndKeepsIt() {
        storage.deleteRecursively()
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        waitFor(scenario, "the pick button", 30) { js(scenario, "!document.getElementById('pick').disabled") == "true" }
        tapElement(scenario, "pick")
        waitFor(scenario, "the document picker", 10) { pickerShown() }
        Thread.sleep(1500) // its opening animation: taps during it are lost
        var image = findImage()
        if (image == null) {
            find { it.contentDescription?.toString() == "Show roots" }?.let(::click)
            Thread.sleep(1000)
            find { it.text?.toString() == "Downloads" }?.let(::click)
            image = waitForNode(10) { findImage() }
        }
        assumeTrue("no disc image (.rvz, .iso, .gcm) in the picker or in Downloads", image != null)
        click(image!!)
        waitFor(scenario, "the title menu after the import", 180) { status(scenario) == "menu: title" }
        // Kept in the page's private file system, not played from the picked file.
        assertEquals("game data stored", "\"stored\"", js(scenario, "mbStats.mode"))
        assertTrue("the import's time is known", js(scenario, "mbStats.importMs > 0") == "true")
        // Read from the app's copy of the file: from the document itself it took over a minute (5 s from the copy).
        assertTrue("an import in under 30 s", js(scenario, "mbStats.importMs < 30000") == "true")
        var picked: java.io.File? = null
        scenario.onActivity { picked = java.io.File(it.cacheDir, WebActivity.PICKED) }
        assertTrue("the copy of the picked file", picked!!.listFiles().orEmpty().any { it.length() > 0 })
        scenario.close()
        assertTrue("the copy is gone with the activity", !picked!!.exists())
    }

    @Test
    fun laterStartsGoStraightToTheMenu() {
        // A copy of a picked file left behind when the system ended the process (onDestroy never ran).
        val leftover = File(File(instrumentation.targetContext.cacheDir, WebActivity.PICKED), "left.rvz")
        leftover.parentFile!!.mkdirs()
        leftover.writeBytes(ByteArray(4096))
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        assertTrue("a copy left from before is removed at the start", !leftover.parentFile!!.exists())
        waitForTitle(scenario)
        assertTrue("no metrics on a normal start", metricsText(scenario) == null)
        assertEquals(emptyList<String>(), refused(scenario))
    }

    @Test
    fun menuSystemBackStepsOutOfSubMenus() {
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        waitForTitle(scenario)
        press(scenario, "Enter") // the highlighted entry: Course play
        waitFor(scenario, "a sub-menu", 10) { status(scenario).startsWith("menu: ") && status(scenario) != "menu: title" }
        shell("input keyevent KEYCODE_BACK")
        waitFor(scenario, "the title again", 10) { status(scenario) == "menu: title" }
        Thread.sleep(500)
        assertEquals("the game is still open", Lifecycle.State.RESUMED, scenario.state)
    }

    /** As the "Play with metrics" shortcut starts it: the page's frame statistics, the memory line below. */
    @Test
    fun metricsShortcutShowsFrameStatistics() {
        val context = instrumentation.targetContext
        val intent = Intent(context, WebActivity::class.java).putExtra(WebActivity.EXTRA_METRICS, true)
        val scenario = ActivityScenario.launch<WebActivity>(intent)
        waitForTitle(scenario)
        startAStage(scenario)
        waitFor(scenario, "frame statistics", 15) { "fps" in js(scenario, "document.getElementById('fps').textContent") }
        waitFor(scenario, "the memory line", 10) { "wasm" in metricsText(scenario).orEmpty() }
        assertTrue(metricsText(scenario)!!, Regex("""app \d+ MB .* wasm \d+\.\d MB""").containsMatchIn(metricsText(scenario)!!))
    }

    @Test
    fun playSurvivesGoingToTheBackground() {
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        waitForTitle(scenario)
        startAStage(scenario)
        Thread.sleep(2000)
        assertTrue("a stage is on screen", screenHasPicture())

        scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(1000)
        assertEquals("the page is hidden", "\"hidden\"", js(scenario, "document.visibilityState"))
        Thread.sleep(1000)
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor(scenario, "the page visible again", 10) { js(scenario, "document.visibilityState") == "\"visible\"" }
        Thread.sleep(2000)

        assertTrue("still in the stage: ${status(scenario)}", status(scenario).startsWith("stage "))
        assertTrue("the stage is drawn again", screenHasPicture())
    }

    /** The renderer process dies (here on purpose): a new WebView, back at the title without the disc image. */
    @Test
    fun theGameComesBackWhenItsRendererDies() {
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        waitForTitle(scenario)
        var before: Any? = null
        scenario.onActivity { before = it.web; it.web.loadUrl("chrome://crash") }
        waitFor(scenario, "a new WebView", 20) {
            var now: Any? = null
            scenario.onActivity { now = it.web }
            now !== before
        }
        waitFor(scenario, "the title menu again", 30) { status(scenario) == "menu: title" }
        assertEquals("game data kept", "\"stored\"", js(scenario, "mbStats.mode"))
    }

    /** Tilt steering in a WebView: the page's sensor events arrive, so the game offers the choice. */
    @Test
    fun tiltSensorEventsReachThePage() {
        val scenario = ActivityScenario.launch(WebActivity::class.java)
        waitForTitle(scenario)
        assertEquals("tilt offered", "true", js(scenario, "'DeviceOrientationEvent' in window && navigator.maxTouchPoints > 0"))
        js(scenario, "window.addEventListener('deviceorientation', e => { if (e.beta !== null) window.tiltSeen = true })")
        waitFor(scenario, "orientation events", 10) { js(scenario, "window.tiltSeen === true") == "true" }
    }

    // ---- helpers -------------------------------------------------------------------------------------

    /**
     * The title menu, from the game data stored by importsTheDiscImageAndKeepsIt (which runs before:
     * FixMethodOrder). Without it the page asks for the disc image instead, and the test is skipped.
     */
    private fun waitForTitle(scenario: ActivityScenario<WebActivity>) {
        waitFor(scenario, "the title menu or the pick button", 30) {
            status(scenario) == "menu: title" || js(scenario, "!document.getElementById('pick').disabled") == "true"
        }
        assumeTrue("no game data: run importsTheDiscImageAndKeepsIt first", status(scenario) == "menu: title")
    }

    /** From the title with Course play highlighted: Course play -> Beginner -> start, Enter until a stage runs. */
    private fun startAStage(scenario: ActivityScenario<WebActivity>) {
        var presses = 0
        while (!status(scenario).startsWith("stage ") && presses++ < 8) {
            press(scenario, "Enter")
            Thread.sleep(1500)
        }
        waitFor(scenario, "a stage", 20) { status(scenario).startsWith("stage ") }
    }

    /**
     * A key pressed and let go on the game's canvas. Not `input keyevent`: those key events carry no scan
     * code, so in a WebView their `KeyboardEvent.code` is empty, and the game (winit) reads the physical key
     * from it. A real keyboard has scan codes; the system "back" is a real key event (menuSystemBack...).
     */
    private fun press(scenario: ActivityScenario<WebActivity>, key: String) {
        for (type in listOf("keydown", "keyup")) {
            js(scenario, "document.getElementById('mb-canvas').dispatchEvent(" +
                "new KeyboardEvent('$type', { key: '$key', code: '$key', bubbles: true }))")
            Thread.sleep(150)
        }
    }

    /**
     * A JavaScript expression evaluated in the page, as JSON ("null" when it has none). The WebView answers
     * on the main thread, so the test thread waits for it here.
     */
    private fun js(scenario: ActivityScenario<WebActivity>, expression: String): String {
        val result = AtomicReference("null")
        val done = CountDownLatch(1)
        scenario.onActivity {
            it.web.evaluateJavascript(expression) { value ->
                result.set(value ?: "null")
                done.countDown()
            }
        }
        done.await(5, TimeUnit.SECONDS)
        return result.get()
    }

    /** What the game shows ("menu: title", "stage 1 ..."), or "" before the engine runs. */
    private fun status(scenario: ActivityScenario<WebActivity>): String {
        val json = js(scenario, "window.mbPerf ? mbPerf.status() : ''")
        return if (json.startsWith("\"")) json.substring(1, json.length - 1) else ""
    }

    private fun refused(scenario: ActivityScenario<WebActivity>): List<String> {
        var list = emptyList<String>()
        scenario.onActivity { list = it.refused.toList() }
        return list
    }

    private fun metricsText(scenario: ActivityScenario<WebActivity>): String? {
        var text: String? = null
        scenario.onActivity { text = it.metrics?.text?.toString() }
        return text
    }

    /** Tap a page element by its id, where it is on screen, as a finger would (the file input needs a real tap). */
    private fun tapElement(scenario: ActivityScenario<WebActivity>, id: String) {
        val box = js(scenario, "(() => { const r = document.getElementById('$id').getBoundingClientRect(); " +
            "return [r.left + r.width / 2, r.top + r.height / 2].map(v => Math.round(v * devicePixelRatio)).join(' ') })()")
        val (x, y) = box.trim('"').split(' ').map(String::toInt)
        val origin = IntArray(2)
        scenario.onActivity { it.web.getLocationOnScreen(origin) }
        shell("input tap ${origin[0] + x} ${origin[1] + y}")
    }

    /** Whether the screen shows a picture rather than one flat colour: many colours in a coarse sample. */
    private fun screenHasPicture(): Boolean {
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return false
        val colors = HashSet<Int>()
        for (y in 0 until shot.height step shot.height / 40) {
            for (x in 0 until shot.width step shot.width / 20) colors.add(shot.getPixel(x, y))
        }
        shot.recycle()
        return colors.size > 50
    }

    /** Run a command as the shell user and wait for it (no shell: no quotes, pipes or redirection). */
    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes() }

    private fun findImage() = find {
        val name = it.text?.toString()?.lowercase() ?: return@find false
        name.endsWith(".rvz") || name.endsWith(".iso") || name.endsWith(".gcm")
    }

    private fun pickerShown() =
        instrumentation.uiAutomation.rootInActiveWindow?.packageName?.contains("documentsui") == true

    /** The first node of the active window (depth first) that matches. */
    private fun find(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (match(node)) return node
            for (i in 0 until node.childCount) search(node.getChild(i))?.let { return it }
            return null
        }
        return search(instrumentation.uiAutomation.rootInActiveWindow)
    }

    /** Tap the middle of a node (the picker's list reacts to touches, not to the accessibility click). */
    private fun click(node: AccessibilityNodeInfo) {
        val bounds = Rect().also(node::getBoundsInScreen)
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
    }

    private fun <T> waitForNode(seconds: Int, get: () -> T?): T? {
        val until = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < until) {
            get()?.let { return it }
            Thread.sleep(250)
        }
        return null
    }

    /** Wait until `done`, failing early when the page shows its fatal error. */
    private fun waitFor(scenario: ActivityScenario<WebActivity>, what: String, seconds: Int, done: () -> Boolean) {
        val until = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < until) {
            if (js(scenario, "(e => e && !e.hidden)(document.getElementById('fatal'))") == "true") {
                fail("the page stopped: ${js(scenario, "document.getElementById('fatal-text').textContent")}")
            }
            if (done()) return
            Thread.sleep(200)
        }
        fail("no $what after ${seconds}s (status: ${status(scenario)})")
    }
}
