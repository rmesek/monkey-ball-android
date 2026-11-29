plugins {
    alias(libs.plugins.android.application)
}

// The second app: the engine's web site (WebAssembly and WebGL2) in a WebView, for comparison with the native
// app (app/). No Rust of its own and nothing from native/: the game is the site `cargo xtask build-web` builds.
android {
    namespace = "io.github.rmesek.monkeyball.webview"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Its own app next to the native one: both can be installed at once.
        applicationId = "io.github.rmesek.monkeyball.webview"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // As in app/: each instrumented test in a process of its own.
    testOptions {
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// The game: the engine's site, built in the submodule (into monkey-ball-rs/target/site) and copied unchanged
// into src/main/assets/site before every build. Cargo decides what needs rebuilding.
val engine = rootProject.file("monkey-ball-rs")
val buildSite = tasks.register<Exec>("buildSite") {
    workingDir = engine
    commandLine("cargo", "xtask", "build-web")
}
val copySite = tasks.register<Sync>("copySite") {
    dependsOn(buildSite)
    from(engine.resolve("target/site"))
    into(file("src/main/assets/site"))
}
tasks.named("preBuild") { dependsOn(copySite) }

dependencies {
    // ComponentActivity: the document picker's result and the system "back"; brings androidx.core (insets).
    implementation(libs.androidx.activity)
    // Instrumented tests only, as in app/.
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestUtil(libs.androidx.test.orchestrator)
}
