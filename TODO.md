# Plan zadań

Co i jak zostało zrobione: [PROGRESS.md](PROGRESS.md).

## Co zostało (stan na 2026-11-29)

Implementacja jest skończona: wydanie 1.0.0 na GitHubie (dwa APK), sprawdzone na emulatorze i na telefonie.
Pomiary są zebrane: porównanie w README, szczegóły w PROGRESS.md (krok 29: telefon, krok 30: emulator, krok 31: import WebView bez kopii pliku).
Został **raport** (sprawozdanie), gdy prowadzący poda wymagania: sekcja „Raport” na końcu.

Podejście: aplikacja w Kotlinie oparta na `GameActivity` z AndroidX Games. Silnik w Ruście (wgpu, Vulkan, GLES
jako fallback) jest dołączony jako biblioteka `libmonkeyball.so`. Wariant WebView powstanie na końcu jako
osobna aplikacja, czyli drugi moduł tego samego projektu Android Studio z własnym APK.

Zasady:
- Minimum bibliotek zewnętrznych:
  - Gradle: tylko `androidx.games:games-activity` (wciąga `appcompat` i `core`).
  - Rust: crate'y silnika, `winit` i `jni` (ta sama wersja, której już używają `cpal` i `winit`, więc nic nowego nie dochodzi).
- Konfiguracja: `compileSdk` i `targetSdk` 37, `minSdk` 26 (AAudio, z którego korzysta `cpal`).

## Układ repozytorium

```
monkey-ball-android/
  app/              aplikacja natywna (Kotlin, GameActivity)
  webview/          aplikacja WebView (etap 5)
  gradle/, settings.gradle.kts, build.gradle.kts, gradlew
  native/           crate Rust typu cdylib: android_main, Platform, funkcje JNI
  monkey-ball-rs/   submoduł z silnikiem na tagu v1.1.2
```

## Etap 0: środowisko

- [x] Android Studio: SDK Platform 37, NDK (Side by side), CMake niepotrzebny.
- [x] `rustup target add aarch64-linux-android x86_64-linux-android` (x86_64 dla emulatora).
- [x] `cargo install cargo-ndk`.
- [x] Gałąź `dev`, submoduł `monkey-ball-rs` na `v1.0.0`.

## Etap 1: pusty projekt i APK

- [x] Projekt „No Activity” w Kotlinie, z Gradle Kotlin DSL i katalogiem wersji.
- [x] `games-activity:4.4.0` w zależnościach, **bez** `prefab` (android-activity ma własną warstwę C).
- [x] `MainActivity : GameActivity` oraz `meta-data android.app.lib_name = monkeyball`, motyw `Theme.AppCompat.NoActionBar`.
- [x] `native/` z `android_main`, które uruchamia grę na ekranie importu (`LatePack` z `ImportScreen`).
- [x] Zadanie Gradle `cargoNdk` uruchamiane przed `preBuild` i budujące do `app/src/main/jniLibs/`.
- [x] APK instaluje się i uruchamia na emulatorze (testy `GameTest`) i na telefonie (APK debug instalowany ręcznie, bez USB; dźwięk i sterowanie kulką sprawdzone ręcznie).

## Etap 2: gra natywnie (wymagania obowiązkowe)

- [x] `Platform` w `native/`:
  - dane w `filesDir` (`app.internal_data_path()`),
  - `Host` z `remove_data`, bez `quit`,
  - `SlotStorage::new(FileStorage::new(dir))`.
- [x] Start jak `start()` w `mb-desktop/src/lib.rs`:
  - gotowy `game.pack` uruchamia menu,
  - w przeciwnym razie `LatePack` i `ImportScreen`.
- [x] Wybór obrazu płyty (z komunikatem przy złym pliku):
  1. `Command::PickImage` w Ruście wywołuje przez JNI metodę `pickImage()` z Kotlina.
  2. `OpenDocument("*/*")` zwraca deskryptor, `detachFd()` przekazuje go do `external fun nativeImagePicked(fd)`.
  3. Przy następnym `poll_input` deskryptor trafia do `Importer::open` i do `ImageSlot`.
  4. Błąd: dialog z powodem podanym przez silnik i ponowny wybór.
- [x] `Command::RemoveGameData`: zakończ grę i usuń `game.pack` (sprawdzone ręcznie na emulatorze).
- [x] Dźwięk: `audio_cpal` (AAudio), zawieszany w `on_visible(false)` (sprawdzone ręcznie na emulatorze i telefonie; trzaski po powrocie z tła były tylko na emulatorze).
- [x] Dotyk i przycisk wstecz: dotyk w menu i joystick w grze działają na emulatorze (sprawdzone ręcznie); systemowy wstecz cofa w grze (`nav_depth`), test `menuSystemBackStepsOutOfSubMenus`.
- [x] Ekran zawsze włączony (`FLAG_KEEP_SCREEN_ON`) i tryb immersive.
- [x] Wycięcia ekranu (`Platform::insets`): z Kotlina (`onApplyWindowInsets`), paski systemowe i wycięcie aparatu.
- [x] `dataExtractionRules` i `backup_rules`: `game.pack` przenoszony na nowy telefon, ale poza kopią w chmurze (limit 25 MB); zapisy wszędzie.
- [x] Odtwarzanie powierzchni po wyjściu z aplikacji i powrocie (test `playSurvivesGoingToTheBackground`) i po obrocie.
- [x] Fallback na GLES, gdy Vulkan nie działa (`Platform::backends`): Vulkan, gdy jest adapter, inaczej GLES; wymuszenie przez `debug.monkeyball.backend`.

## Testy

- [x] Testy instrumentacyjne `app/src/androidTest/.../GameTest.kt`, uruchamiane z Android Studio albo `./gradlew connectedDebugAndroidTest` (orchestrator: każdy test w osobnym procesie).
- [x] Test złego pliku (`aFileThatIsNotTheGameIsRefused`); usuwanie danych gry sprawdzone ręcznie (kończy proces, więc i test).

## Etap 3: żyroskop (opcjonalne)

- [x] `SensorManager` z `TYPE_GAME_ROTATION_VECTOR` (bez kompasu), a gdy go nie ma, `TYPE_ROTATION_VECTOR`.
  - Z `getRotationMatrixFromVector` beta i gamma w stopniach jak w przeglądarce (`deviceTilt` w `Tilt.kt`, bez `getOrientation`) oraz obrót ekranu.
  - Wartości trafiają przez `external fun nativeTilt(...)` do `Mutex`, a w `poll_input` do `TiltSteering`.
  - `Caps::tilt` z `MainActivity.hasTiltSensor()`.
- [x] Gdy sterowanie żyroskopem jest włączone, ekran nie może się obracać w etapie: `requestedOrientation = SCREEN_ORIENTATION_LOCKED`, odblokowanie po wyjściu z etapu; w menu obrót działa, więc gracz wybiera orientację przed startem.
- [x] Testy `TiltTest` (kąty) i `tiltSteeringListensToTheSensorAndKeepsTheRotationInAStage`; kulka sterowana przechyleniem emulatora sprawdzona ręcznie.
- [x] Telefon: sterowanie przechyleniem w pionie i w poziomie (sprawdzone ręcznie).

## Etap 4: pomiary i porównanie

Wszystko, czego pomiary potrzebują, jest w wydaniu 1.0.0 obu aplikacji (natywna `versionCode` 7, WebView `versionCode` 3, silnik 1.1.2; krok 28; WebView `versionCode` 6 z kroku 31 jest bez kopii pliku: import mierzony na niej, reszta pomiarów na `versionCode` 3). Mierzyć tylko na tych APK (podpisane, z wydania na GitHubie).

Zasady:
- Zawsze ten sam etap: Beginner, etap 1, kulka stoi (bez dotykania ekranu), odczyt około 30 s od startu etapu.
- Każdy pomiar 3 razy, do tabeli mediana (przy imporcie i starcie także najmniejsza i największa wartość).
- Zapisać warunki: model i wersja Androida telefonu, wersja Android System WebView (Ustawienia → Aplikacje → Android System WebView), orientacja (pionowo), jasność i tryb oszczędzania energii wyłączony.
- Bez pomiaru baterii (zbyt zależny od profili wydajności telefonu) i bez eksportu do pliku.

Stan emulatora na start: obie aplikacje z wydania 1.0.0 zainstalowane, bez danych gry; obraz płyty w Downloads. Przed kolejnym pomiarem importu: `adb shell pm clear <pakiet>`.

**Emulator Pixel_9** (liczby względne; uruchamiany jako osobne okno: `emulator -avd Pixel_9`, nie w panelu Android Studio, bo panel spowalnia go mniej więcej o połowę, PROGRESS.md, krok 11):
- [x] Import: pierwszy start ze skrótu „Play with metrics”, wybór obrazu z Downloads; nakładka pokazuje `import N s` (natywny: od wybranego pliku do zapisanego `game.pack`; WebView: od wybranego pliku do zapisanej i sprawdzonej paczki). To samo w logcat: `import: stored, N s`.
- [x] Start do menu (dane gry już są): `adb shell am force-stop <pakiet>`, `adb logcat -c`, `adb shell am start -W -n <pakiet>/<aktywność>`; czas od linii `START u0` (`ActivityTaskManager`) do linii `state: menu` (natywny, tag `monkeyball`) albo `first frame after` (WebView, `CONSOLE`), z czasów w logcat. (`TotalTime` z `am start -W` mierzy tylko do pierwszego okna, nie do menu gry.) Aktywności: `io.github.rmesek.monkeyball/.MainActivity`, `io.github.rmesek.monkeyball.webview/.WebActivity`.
- [x] FPS, p50/p99 i najgorsza klatka: z nakładki po 30 s etapu (natywny: okno 5 s; WebView: ostatnie około 1000 klatek). Natywny także na GLES: `adb shell setprop debug.monkeyball.backend gl` (i `auto` z powrotem).
- [x] Pamięć w etapie (TOTAL PSS): `adb shell dumpsys meminfo io.github.rmesek.monkeyball`; dla WebView `adb shell dumpsys meminfo io.github.rmesek.monkeyball.webview` plus proces renderera (linia z `sandboxed_process` w `adb shell dumpsys meminfo`), razem.
- [x] CPU w etapie: `adb shell top -b -n 3 -d 5` (procesy gry i renderera).
- [x] Rozmiar: APK (16,4 MB i 1,7 MB) i miejsce po instalacji z danymi gry (Ustawienia → Aplikacje → Pamięć: aplikacja, dane).

**Telefon** (tylko gotowe APK, odczyt z ekranu):
- [x] Import: nakładka `import N s` przy pierwszym starcie ze skrótu „Play with metrics” (po odinstalowaniu albo wyczyszczeniu danych aplikacji).
- [x] FPS, p99, pamięć: nakładka po 30 s etapu (natywny: PSS całej aplikacji; WebView: PSS aplikacji i pamięć WebAssembly, bez procesu renderera, którego aplikacja nie widzi).
- Start do menu, rozmiary i CPU tylko na emulatorze (pomiary na telefonie zajmują za dużo czasu).

Telefon: Samsung Galaxy S23, wyniki w PROGRESS.md, krok 29.

Emulator: wyniki w PROGRESS.md, krok 30. Start do menu mierzony nagraniem ekranu zamiast logcat (WebView w wydaniu nie pisze konsoli do logcat).

**Wyniki:** tabela porównania w README (sekcja „Porównanie”: wiersz na miarę, kolumny natywny Vulkan, natywny GLES, WebView; osobno emulator i telefon) i opis w PROGRESS.md (nowy krok: warunki, liczby, wnioski).

## Na później

- [x] Czasami „blady” obraz po otwarciu aplikacji: podświetlenie fokusu Androida nad widokiem gry (PROGRESS.md, krok 11).

## Etap 5: osobna aplikacja WebView (na koniec)

- [x] Moduł `webview/` z własnym `applicationId` (`io.github.rmesek.monkeyball.webview`, nazwa „Monkey Ball Web”), bez zależności od `native/`. Jedyna biblioteka: `androidx.activity` (ta sama wersja, którą `appcompat` wnosi do aplikacji natywnej).
- [x] Gradle: `buildSite` (`cargo xtask build-web` w submodule) i `copySite` (`target/site` do `webview/src/main/assets/site`, poza gitem) przed każdym buildem.
- [x] `WebActivity`: `shouldInterceptRequest` serwuje `assets/site` pod `https://appassets.androidplatform.net/` (bez `androidx.webkit`); każdy inny adres dostaje pustą odpowiedź 404.
- [x] Zgodnie z `monkey-ball-rs/docs/ANDROID_WEBVIEW.md`:
  - `onShowFileChooser` z pickerem dokumentów (`*/*`),
  - przycisk wstecz przez `mbBack()` strony,
  - `onPause`/`onResume`,
  - `onRenderProcessGone` (nowy WebView, gra wraca do menu),
  - ekran włączony, tryb immersive, `configChanges` jak w aplikacji natywnej,
  - `app_webview` poza kopią w chmurze.
- [x] Skrót „Play with metrics”: strona z `?fps=1` i linia pamięci od aplikacji.
- [x] Testy `WebTest` (8) na emulatorze.
- [x] Telefon: sprawdzenie ręczne APK 0.3.0 (import, zapamiętane dane gry, dźwięk, dotyk, żyroskop); import trwał około 2 minut (poprawione w kroku 28: kopia pliku, około 6 s na emulatorze).
- [x] Pomiary i porównanie obu wariantów: etap 4 powyżej.

## Raport

- [ ] Materiał: PROGRESS.md (kroki 1–31 i pomiary), README (wymagania, postęp, porównanie), dokumentacja silnika (`monkey-ball-rs/docs`).
- [ ] Wymagania z README po kolei: co zrobione i jak sprawdzone (wszystkie obowiązkowe i opcjonalne są spełnione; porównanie po pomiarach).
- [ ] Wnioski z porównania: wydajność, pamięć, rozmiar, czas importu (natywnie około 1 s, WebView 57 s na emulatorze i 104 s na telefonie przez sposób czytania plików w Chromium, nie przez grę ani port; z kopią pliku 4–5 s; kroki 28 i 31), możliwości (Vulkan i GLES wobec WebGL2, blokada obrotu przy żyroskopie, pomiar pamięci renderera).
- [ ] Problemy i ich rozwiązania (PROGRESS.md: m.in. kroki 11, 12, 19, 22, 25, 27, 28, 31).

