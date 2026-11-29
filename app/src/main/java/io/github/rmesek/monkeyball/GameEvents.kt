package io.github.rmesek.monkeyball

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the game (Rust) has reported in this process: the GPU it runs on, the game states it went through and
 * fatal errors. MainActivity fills it from the JNI calls; the instrumented tests (app/src/androidTest) wait
 * on it. One game runs per process, so process-wide state is the game's state.
 */
object GameEvents {
    /** The adapter description once the GPU is up, for example "Adreno (Vulkan, IntegratedGpu)". */
    @Volatile
    var adapter: String? = null

    /** The top game states in order: "import", "menu", "loading", "play"... */
    val states = CopyOnWriteArrayList<String>()

    /** "Back" steps to the title screen in the state on top (`Game::nav_depth`); 0 at the title. */
    @Volatile
    var navDepth: Int = 0

    /** Orientation samples sent to the game. */
    val tiltSamples = AtomicInteger()

    /** Fatal errors the game showed; the run ends after one. */
    val errors = CopyOnWriteArrayList<String>()

    /** Why a picked file cannot be used, as the dialog before the picker says it. */
    val messages = CopyOnWriteArrayList<String>()

    /** Seconds the import took (picked file to game data ready), once it is done. */
    @Volatile
    var importSeconds: String? = null

    /** The state on top now, or null before the first frame. */
    val state: String? get() = states.lastOrNull()
}
