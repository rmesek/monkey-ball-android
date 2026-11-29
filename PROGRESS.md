# Dziennik postępu

Ten plik zbiera, krok po kroku, to, co zostało zrobione, jak i dlaczego, wraz z napotkanymi problemami i wynikami pomiarów.
Posłuży jako materiał do sprawozdania. Plan dalszych prac jest w [TODO.md](TODO.md).

## Wybrane podejście

Silnik `monkey-ball-rs` (Rust, wgpu) jest dołączony jako submoduł git na tagu `v1.1.2` (wcześniej `v1.0.0`, `v1.1.0` i `v1.1.1`). Aplikacja na Androida
to projekt Android Studio z aktywnością `GameActivity` (AndroidX Games). Silnik ładuje się jako biblioteka
natywna `libmonkeyball.so`, zbudowana z małego crate'a `native/`.

Rozważane warianty:

| Wariant | Ocena |
|---|---|
| `NativeActivity` (sam Rust) | Prawie bez kodu po stronie Androida; Android Studio służy wtedy tylko do pakowania. |
| **`GameActivity`** (wybrany) | Aktywność w Kotlinie, w której Android robi swoją część (wybór pliku, czujniki, cykl życia), a silnik działa bez zmian przez backend `android-game-activity` biblioteki winit. |
| Własny `SurfaceView` + JNI | Wymagałby napisania od nowa w Ruście pętli klatek i obsługi wejścia, bo sterownik silnika (`mb-driver`) jest oparty na winit. |
| WebView | Bez Rusta po stronie Androida, ale grafika idzie wtedy przez WebGL2, nie Vulkan. Powstanie na końcu jako osobna aplikacja do porównania. |

Założenia:
- **Minimum bibliotek zewnętrznych.** W Gradle jest tylko `androidx.games:games-activity` (wciąga `appcompat`). W Ruście dochodzą tylko `winit` (już używany przez silnik) i `jni` w wersji, którą i tak ma w drzewie zależności `cpal`.
- **SDK:** `compileSdk` i `targetSdk` 37, `minSdk` 26. Dolną granicę wyznacza AAudio, przez które `cpal` odtwarza dźwięk.

## Środowisko

| Narzędzie | Wersja |
|---|---|
| Android Studio | 2026.2.2 (build 262.10968.63) |
| Android Gradle Plugin / Gradle | 9.5.3 / 9.8.2 (od kroku 24; wcześniej 9.5.0 / 9.6.0, a od kroku 17 9.5.1 / 9.8.2) |
| Android SDK Platform | 37 |
| NDK | 30.0.16248370 |
| Rust | 1.100.0 (stable; na początku 1.98.1), targety `aarch64-linux-android` i `x86_64-linux-android` |
| cargo-ndk | 4.1.2 |
| monkey-ball-rs | v1.1.2 (`63ba1c5`; wcześniej v1.1.1 i v1.1.0, a na początku v1.0.0, `802f518`) |

## Krok 1: projekt Android Studio (etap 0)

- Gałąź `dev`. Submoduł `monkey-ball-rs` dodany przez `git submodule add` i ustawiony na `v1.0.0`.
- Projekt utworzony szablonem „No Activity” (Kotlin, Kotlin DSL), pakiet `io.github.rmesek.monkeyball`.
- NDK zainstalowane przez SDK Manager. Wersja ustawiona w `app/build.gradle.kts` (`ndkVersion`), żeby build nie zależał od tego, co akurat jest zainstalowane.
- Pusty projekt buduje się poleceniem `./gradlew assembleDebug`.

## Krok 2: silnik w APK (etap 1)

Co powstało:
- **`app/build.gradle.kts`:**
  - zależność `games-activity:4.4.0` (wersję podaje dokumentacja crate'a `android-activity` 0.6.1, z którego korzysta winit 0.30.13),
  - usunięte `material` i `core-ktx` z szablonu,
  - **bez** `prefab`, bo `android-activity` ma własną warstwę C dla GameActivity, a ta z AndroidX by z nią kolidowała.
- **Zadanie Gradle `cargoNdk`:**
  - uruchamiane przed `preBuild`, buduje `native/` poleceniem `cargo ndk --platform 26 -t arm64-v8a -t x86_64 ... build --release` do `app/src/main/jniLibs/`,
  - przycisk Run w Android Studio buduje więc też Rusta,
  - ścieżkę NDK przekazuje Gradle, więc nie trzeba ustawiać zmiennych środowiskowych.
- **Manifest:**
  - `MainActivity` z `meta-data android.app.lib_name = monkeyball`,
  - `configChanges`, dzięki którym obrót ekranu zmienia tylko rozmiar powierzchni, a nie tworzy aktywności od nowa,
  - `launchMode="singleTask"`.
- **Motyw** `Theme.AppCompat.NoActionBar` z czarnym tłem. Usunięte kolory i motyw nocny z szablonu.
- **`MainActivity.kt`:**
  - dziedziczy po `GameActivity` i trzyma ekran włączony,
  - `pickImage()` otwiera systemowy wybór dokumentu (`OpenDocument`, typ `*/*`, bo `.rvz` i `.gcm` nie mają typu MIME),
  - wybrany plik trafia do Rusta jako deskryptor (`detachFd()`) przez `external fun nativeImagePicked`.
- **`native/` (crate `cdylib`):**
  - `android_main` i implementacja `Platform` z `mb-driver`, wzorowana na wersji desktopowej,
  - dane gry (`game.pack`) i zapisy w katalogu wewnętrznym aplikacji,
  - przy pierwszym starcie ekran importu silnika (`ImportScreen`) prosi o obraz płyty,
  - Rust wywołuje `pickImage()` przez JNI; deskryptor wraca przez `Mutex` i jest otwierany w `poll_input`,
  - dźwięk wstrzymywany w tle, logi do logcat (tag `monkeyball`) przez `liblog` z NDK, bez dodatkowego crate'a.

Problemy i rozwiązania:
- AGP 9 nie ma już `android.ndkDirectory`. Ścieżkę NDK daje teraz `androidComponents.sdkComponents.ndkDirectory`.
- Gradle 9.6 oznacza `tasks.registering` jako przestarzałe. Użyte `tasks.register<Exec>`.
- Configuration cache (domyślnie włączony) nie pozwala na `doFirst` odwołujący się do skryptu. Ścieżka NDK jest odczytywana przy konfiguracji zadania jako zwykły napis.
- winit nie pozwala utworzyć drugiej pętli zdarzeń w tym samym procesie, a silnik inicjuje swoje tablice raz na proces. Android potrafi zachować proces po zamknięciu aktywności, dlatego `android_main` kończy proces po zakończeniu gry, a następny start jest czysty.

Wyniki:
- Silnik w wersji 1.0.0 skompilował się i zlinkował pod Androida za pierwszym razem, bez zmian w jego kodzie. Wcześniej był tylko sprawdzany (`clippy`) dla `aarch64-linux-android`, bez linkowania. Pierwsza kompilacja arm64 w trybie release trwała około 44 s.
- `clippy` dla `native/` nie zgłasza ostrzeżeń.
- `libmonkeyball.so`:

  | ABI | Rozmiar |
  |---|---|
  | arm64-v8a | 7,4 MB |
  | x86_64 | 8,2 MB |

  Biblioteka eksportuje `android_main` i `Java_..._nativeImagePicked`. Segmenty są wyrównane do 16 KB (wymóg Androida 15+ dla nowych aplikacji). Zależy tylko od bibliotek systemowych: `liblog`, `libandroid`, `libaaudio`, `libdl`, `libm`, `libc`.
- APK debug ma 19,3 MB.

Jeszcze nie sprawdzone w tym wpisie: uruchomienie (patrz następny krok).

## Krok 3: pierwsze uruchomienie na emulatorze, wybór backendu i smoke test

Pierwsze uruchomienie na emulatorze (Pixel 9, Android 17, API 37) kończyło się zamknięciem aplikacji. Z logcat:

```
E BufferQueueProducer ... connect: already connected (cur=1 req=1)
E libEGL eglCreateWindowSurface: native_window_api_connect ... failed (already connected to another API?)
E monkeyball panic: ... wgpu error: Validation Error ... In Surface::configure ... Invalid surface
```

Przyczyna:
- Sterownik silnika domyślnie tworzy instancję wgpu ze wszystkimi backendami (`Backends::all()`), a wgpu robi wtedy powierzchnię dla każdego z nich.
- Na Androidzie okno (`ANativeWindow`) przyjmuje tylko jednego producenta obrazu. Vulkan podłączył się pierwszy, EGL dostał błąd, a wybrana potem powierzchnia była nieważna.
- Na desktopie i w przeglądarce ten problem nie występuje.

Rozwiązanie (`native/src/lib.rs`, `Platform::backends`):
- Przed startem sterownika aplikacja sprawdza, czy urządzenie ma adapter Vulkan (osobna instancja wgpu tylko z Vulkanem, `enumerate_adapters`).
- Jeśli ma, gra działa tylko na Vulkanie, a jeśli nie, tylko na GLES. Spełnia to wymaganie „Vulkan, a w razie problemów inaczej”.
- Właściwość systemowa `debug.monkeyball.backend` (`vulkan` / `gl`) wymusza wybór. Ustawia się ją z komputera (`adb shell setprop`), co przyda się w testach i porównaniu wydajności.
- Doszły zależności `wgpu` i `pollster` w wersjach, których silnik już używa, więc nic nowego się nie kompiluje.

Testy do samodzielnego iterowania: `scripts/smoke-test.sh [auto|vulkan|gl] [sekundy]`.
- Buduje i instaluje APK.
- Uruchamia grę od czystego stanu (`pm clear`), więc pokazuje się ekran importu z wyborem pliku.
- Czeka, aż silnik zgłosi adapter GPU.
- Kończy się błędem przy panicu, błędzie albo śmierci procesu. Wypisuje log aplikacji.

Wyniki na emulatorze (Pixel 9, API 37, host z NVIDIA GeForce RTX 4080):

| Backend | Adapter | Wynik |
|---|---|---|
| auto, wybrał Vulkan | Goldfish GFXStream (NVIDIA GeForce RTX 4080), Vulkan, VirtualGpu | działa, otwiera się wybór pliku |
| wymuszony GL | Android Emulator OpenGL ES Translator, GL | działa |

Jeszcze nie sprawdzone w tym wpisie: telefon, dotyk, dźwięk, import obrazu płyty (patrz następny krok).

## Krok 4: import obrazu płyty i pierwsza rozgrywka na emulatorze

Obraz `Super Monkey Ball (USA).rvz` (475 MB) wgrany do `Download` na emulatorze. Systemowy wybór pliku
obsłużony z komputera: `uiautomator dump` podaje położenie pliku, a `adb shell input tap` w niego stuka.

Sprawdzone na emulatorze (Pixel 9, API 37, Vulkan przez GFXStream):

| Co | Wynik |
|---|---|
| Wybór pliku, przekazanie deskryptora do Rusta, `Importer::open` | działa: plik rozpoznany jako gra |
| Import do pamięci aplikacji | `files/game.pack`, 144 099 740 B; trwał poniżej 6 s (ekran importu zniknął przed pierwszym zrzutem po 6 s) |
| Menu tytułowe po imporcie | wyświetla się, czcionki i grafika z obrazu płyty |
| Dotyk w menu (`adb shell input tap`) | działa: PRACTICE → BEGINNER → 1 PLAIN |
| Etap 1 (PLAIN) | renderuje się w 3D: plansza, niebo, kulka, HUD (wynik, czas, banany), wirtualna gałka i pauza |
| Ponowny start | od razu menu, bez pytania o plik; `am start -W`: TotalTime 584 ms |
| Pamięć w trakcie etapu 1 (`dumpsys meminfo`) | TOTAL PSS 84,4 MB, z tego Native Heap 43,3 MB |

Znalezione problemy:
- Elementy przy górnej krawędzi (przycisk wstecz w menu, wynik w HUD) wchodzą pod pasek stanu. Gra nie
  zna jeszcze wcięć ekranu (`Platform::insets`). Do zrobienia w etapie 2.
- Pasek podpowiedzi w menu pokazuje klawisze (ARROWS / ENTER / ESC), bo emulator zgłasza klawiaturę
  sprzętową. Na telefonie bez klawiatury powinny być podpowiedzi dotykowe; do sprawdzenia.

Jeszcze nie sprawdzone: telefon, dźwięk (emulator otwiera strumień AAudio, ale odsłuchu nie było),
sterowanie kulką, gest wstecz, wyjście do tła i powrót, obrót ekranu.

## Krok 5: wcięcia ekranu (paski systemowe, wycięcie aparatu)

Problem: przy `targetSdk` 35+ okno zajmuje cały ekran, od krawędzi do krawędzi, pod paskiem stanu i paskiem nawigacji. Gra rysowała przycisk wstecz i wynik w HUD pod paskiem stanu.

Skąd wziąć wcięcia:
- `android-activity` 0.6 ich nie udostępnia.
- `AndroidApp::content_rect()` obejmuje cały ekran (logcat: `ContentRectChanged (0 0) (1080 2424)`).
- Klasa `GameActivity` sama implementuje `OnApplyWindowInsetsListener` (sprawdzone przez `javap` na `classes.jar` z `games-activity` 4.4.0).

Rozwiązanie:
- **Kotlin:** `MainActivity.onApplyWindowInsets` woła `super`, a potem przekazuje wcięcia `systemBars() | displayCutout()` w pikselach przez `external fun nativeInsets(...)`.
- **Rust:** cztery zmienne `AtomicU32` (zapis na wątku UI, odczyt na wątku gry). `Platform::insets` zwraca je co klatkę. Powierzchnia ma rozdzielczość okna, więc piksele okna to piksele powierzchni.

Narzędzie testowe `scripts/import-image.sh [część nazwy] [timeout]`:
- wybiera obraz płyty w systemowym pickerze (`uiautomator dump` i `input tap` w element z tekstem nazwy pliku),
- czeka, aż powstanie `game.pack`.

Razem ze `smoke-test.sh` daje pełny przebieg od czystej instalacji do menu, bez dotykania emulatora. Dwie pułapki napotkane przy pisaniu:
- ikona podglądu pliku ma nazwę w `content-desc`, więc trzeba dopasować atrybut `text`,
- `am start` aplikacji z `launchMode=singleTask` zamyka picker leżący nad nią.

Wyniki na emulatorze (zrzuty ekranu):
- **Pion:** przycisk wstecz i tytuł menu zaczynają się pod paskiem stanu (142 px). HUD etapu (SCORE, czas, BANANA) jest pod paskiem, a FLOOR nad paskiem gestów (63 px).
- **Poziom** (obrót w trakcie etapu przez `settings put system user_rotation 1`): bez awarii, HUD odsunięty od wycięcia aparatu po lewej.
- Smoke test (Vulkan) przechodzi, a `clippy` dla arm64 i x86_64 nie zgłasza ostrzeżeń.

## Krok 6: testy instrumentacyjne, przycisk wstecz, tryb immersive, kopia zapasowa

### Testy uruchamiane z Android Studio

Skrypty `adb` (`scripts/`) zostały, ale główne testy to teraz testy instrumentacyjne JUnit w
`app/src/androidTest/java/io/github/rmesek/monkeyball/GameTest.kt`.
- **Uruchamianie:** zielona strzałka przy klasie albo przy teście w Android Studio, albo `./gradlew connectedDebugAndroidTest` (raport HTML w `app/build/reports/androidTests/connected/`).
- **Jak testy widzą grę:** Rust zgłasza przez JNI do `MainActivity` gotowość GPU (`onGameReady`), zmianę stanu gry na wierzchu (`onGameState`: `import`, `menu`, `play`...), głębokość nawigacji (`onNavDepth`) i błędy (`onGameError`). `MainActivity` zapisuje to w obiekcie `GameEvents`, na który czekają testy.
- **Każdy test w osobnym procesie (Android Test Orchestrator).** winit pozwala na jedną pętlę zdarzeń na proces, a `android_main` kończy proces. Kilka testów w jednym procesie nie mogłoby więc uruchomić gry ponownie.
- **Picker systemowy:** obsługiwany przez `UiAutomation`, część Androida, bez UiAutomator czy Espresso. Wyszukiwanie elementów idzie przez drzewo dostępności, a stuknięcie przez `input tap`. `ACTION_CLICK` z dostępności nie działa na liście plików DocumentsUI: test czekał 180 s z otwartym pickerem.
- **Backend:** testy ustawiają `debug.monkeyball.backend` przez `UiAutomation.executeShellCommand("setprop ...")`.
- **Zależności testów** (nie trafiają do aplikacji): `androidx.test.ext:junit`, `androidx.test:runner` i `androidx.test:orchestrator`. Espresso i lokalne testy JUnit z szablonu usunięte.
- **Uwaga:** `connectedDebugAndroidTest` po zakończeniu odinstalowuje aplikację razem z jej danymi, więc import robi się na nowo przy każdym przebiegu (około 4 s na emulatorze).

| Test | Co sprawdza | Czas (emulator) |
|---|---|---|
| `firstStartAsksForTheDiscImage` | bez danych: GPU wstaje, ekran importu, otwiera się picker | 1,7 s |
| `importsTheDiscImageAndShowsTheMenu` | wybór obrazu w pickerze, `game.pack` > 100 MB, stany `import` → `menu` | 4,5 s |
| `laterStartsGoStraightToTheMenu` | z danymi: pierwszy stan to `menu` | 1,3 s |
| `menuSystemBackStepsOutOfSubMenus` | Enter → podmenu (`nav_depth` > 0), systemowy wstecz → tytuł, aktywność dalej RESUMED | 1,8 s |
| `startsOnGles` / `startsOnVulkan` | wymuszony backend, adapter zgłasza `(Gl, ...)` / `(Vulkan, ...)` | 1,1 s |

Wynik: 6 z 6 testów przechodzi. Testy, które potrzebują obrazu płyty, są pomijane (a nie oblane), gdy obrazu nie ma na urządzeniu.

### Systemowy przycisk wstecz

Przy targetSdk 37 (predictive back) przycisk wstecz nie trafia do gry jako klawisz: AppCompat zamykał aktywność nawet z podmenu.

Rozwiązanie wzorowane na wersji przeglądarkowej:
- Silnik podaje `Game::nav_depth`, czyli liczbę kroków do ekranu tytułowego.
- Rust zgłasza ją do Kotlina, a `OnBackPressedCallback` jest włączony tylko przy głębokości większej od zera.
- Wtedy wstecz trafia do gry (`nativeBack`) jako jedno naciśnięcie `Cancel`.
- Na ekranie tytułowym wstecz działa jak w każdej aplikacji i ją zamyka.

### Tryb immersive

`WindowInsetsControllerCompat.hide(systemBars())`, z pokazywaniem pasków na chwilę po przeciągnięciu od krawędzi. Wcięcia z poprzedniego wpisu działają dalej: przy ukrytych paskach zostaje tylko wycięcie aparatu.

### Kopia zapasowa

Przy przenoszeniu na nowy telefon (`device-transfer`) aplikacja przenosi wszystko, razem z `game.pack`, więc na nowym telefonie nie trzeba importować ponownie.

Kopia w chmurze (`cloud-backup` oraz `backup_rules.xml` dla Androida 11 i starszych) pomija `game.pack`. Auto Backup ma limit 25 MB na aplikację, a po jego przekroczeniu przestaje robić kopię całej aplikacji, razem z zapisami gry.

Niedokończony import (`game.pack.tmp`) jest pomijany wszędzie.

### Komunikat przy złym pliku

Ekran importu nie ma czcionek, dopóki nie dostanie obrazu, więc o złym pliku mówi aktywność: toast (`showMessage`), a potem ponowny wybór. Sprawdzone w kroku 7.

## Krok 7: domknięcie etapu 2 (tło, zły plik, usuwanie danych gry)

Nowe testy instrumentacyjne:

| Test | Co sprawdza | Czas (emulator) |
|---|---|---|
| `aFileThatIsNotTheGameIsRefused` | w `Download` powstaje 2 MB losowych danych jako `.iso`; po wybraniu go: komunikat dla gracza, picker otwiera się ponownie, stan zostaje `import`, `game.pack` nie powstaje | 5,0 s |
| `playSurvivesGoingToTheBackground` | etap 1 uruchomiony klawiszem Enter; aktywność zatrzymana i wznowiona (`ActivityScenario.moveToState`); po powrocie stan `play`, bez błędów, a zrzut ekranu (`UiAutomation.takeScreenshot`) pokazuje obraz, a nie jednolity kolor | 12,6 s |

Wynik: 8 z 8 testów przechodzi, cały przebieg trwa około minuty razem z buildem.

Wyjście do tła i powrót to pierwsza sytuacja, w której silnik traci powierzchnię: wcześniej żadna platforma mu jej nie odbierała. Logcat z testu to potwierdza: `NativeWindowDestroyed`, potem `NativeWindowCreated` z innym adresem okna. Sterownik tworzy nową powierzchnię wgpu przy `resumed`, zachowuje urządzenie, renderer i stan gry, a etap rysuje się dalej.

Pułapki przy pisaniu testów:
- **Bez powłoki.** `UiAutomation.executeShellCommand` nie uruchamia powłoki: komenda jest dzielona po spacjach, nie ma przekierowania `>` ani cudzysłowów. Plik testowy tworzy więc `dd if=/dev/urandom of=...`, a nie `head > plik`.
- **Indeksowanie pliku.** Plik utworzony z powłoki trzeba zgłosić do indeksu mediów (`content call --uri content://media/external/file --method scan_file`), inaczej picker go nie pokaże.
- **Czekanie na komendę.** Wynik `executeShellCommand` trzeba przeczytać do końca, żeby poczekać na zakończenie komendy.
- **Kolejność testów.** Test złego pliku usuwa `game.pack`, więc musi się wykonać przed importem. Kolejność jest alfabetyczna (`@FixMethodOrder`), stąd nazwa zaczynająca się od `a`.

Usuwanie danych gry sprawdzone ręcznie na emulatorze. Nie ma na to testu automatycznego, bo gra kończy wtedy proces, a razem z nim proces testu.
1. Options → REMOVE GAME DATA → „TAP AGAIN TO CONFIRM” → ponowne stuknięcie.
2. Gra się zamyka (tak jak na desktopie), w logu jest `game data removed`, a w `files/` nie ma już `game.pack`.
3. Następny start pokazuje ekran importu i otwiera picker.

Ekran opcji pokazuje „GAME DATA: 137 MB” (144 099 740 B) i „KEPT WITH THE SAVES IN THE APP'S STORAGE”.

Rust loguje też każdą zmianę stanu gry (`state: import`, `state: menu`, `state: play`), co ułatwia czytanie logcat.

## Krok 8: uproszczenie

Usunięte skrypty `scripts/smoke-test.sh` i `scripts/import-image.sh` (kroki 3 i 5). Robiły to samo co testy
instrumentacyjne `GameTest`, czyli start gry na obu backendach i import obrazu przez picker, ale tylko z linii
poleceń i przez `adb`. Testy JUnit uruchamia się z Android Studio, więc druga droga była zbędna.

## Krok 9: pełna głośność na telefonie

Silnik ustawia domyślnie muzykę i efekty na 80, co pasuje do komputera. Na emulatorze gra była za cicha.
Na telefonie głośność reguluje się przyciskami systemu, więc gra startuje z obiema wartościami na 100.

Silnik się nie zmienia. `native/src/lib.rs` przy pierwszym starcie, gdy nie ma jeszcze zapisu (klucz
`profile`), zapisuje profil domyślny z głośnościami 100. Późniejsze zmiany w opcjach gry zostają, bo zapis
już istnieje. Wyjątek: „Erase save data” w opcjach usuwa zapis i od razu przywraca ustawienia silnika (80).
Jeśli gra przed zamknięciem coś zapisze (np. ukończony etap), 80 zostaje. Jeśli nie, następny start znów
ustawi 100.

Test `importsTheDiscImageAndShowsTheMenu` sprawdza teraz, że pierwszy zapis zawiera
`setting music_volume 100` i `setting sfx_volume 100`. 8 z 8 testów przechodzi.

## Krok 10: wydajność na emulatorze

Gra na emulatorze wydawała się trochę wolna. Do sprawdzenia `native/src/lib.rs` co 5 s gry zapisuje w logcat
linię `perf:` z czasami klatek. Liczy je `PerfStats` silnika, to samo, czego używa desktop.

Pomiar: etap 1 (Beginner), około 25 s, emulator Pixel 9 (API 37, wyświetlacz 60 Hz) na komputerze z
NVIDIA GeForce RTX 4080. Pierwsze 5 s pominięte, bo obejmują ładowanie etapu.

| Wariant | FPS | Klatka p50 / p99 / najgorsza | Aktualizacja gry (śr.) | Renderowanie (śr.) |
|---|---|---|---|---|
| Emulator, Vulkan (GFXStream) | 59,6–60,0 | 16,7 / 19–28 / 20–35 ms | 0,21–0,28 ms | 16,4 ms |
| Emulator, GLES (OpenGL ES Translator) | 25–27,5 | 35–39 / 44–52 / 54–59 ms | 3,9 ms | 32–36 ms |
| Desktop, ten sam komputer, Vulkan (monitor 240 Hz) | 238,7 | 4,19 (śr.) / 4,47 / 51,6 ms | – | – |

Wnioski:
- **Vulkan na emulatorze trzyma 60 FPS**, czyli tyle, ile odświeża wyświetlacz emulatora. Czas „renderowania” około 16,4 ms to w większości czekanie na vsync (tryb `Fifo`), a nie praca GPU. Aktualizacja gry (fizyka, logika, HUD) zajmuje około 0,25 ms na klatkę, więc procesor ma ogromny zapas.
- **p99 do 28 ms** to pojedyncze zacięcia. Na emulatorze typowe, bo obraz przechodzi przez warstwę GFXStream do GPU komputera i z powrotem do okna emulatora.
- **GLES na emulatorze jest dwa razy wolniejszy.** Emulator tłumaczy GLES na OpenGL komputera, a silnik po każdym wysłaniu pracy do GPU czeka na jej zakończenie (`glFinish`, opisane w dokumentacji silnika jako świadomy wybór dla WebGL). To wariant zapasowy, używany tylko bez Vulkana.
- **Port nie ma problemu z wydajnością**, który byłby widoczny na emulatorze. Odczucie „trochę wolno” to najpewniej sam emulator: 60 Hz zamiast 240 Hz monitora i dodatkowe opóźnienie wyświetlania. Rzeczywiste liczby da dopiero telefon (etap 4).

Build release (`./gradlew assembleRelease`) składa się. APK bez podpisu ma 16,4 MB.

## Krok 11: „blady” obraz

Objaw: po otwarciu aplikacji kolory gry były czasami mniej nasycone. Przy zimnym starcie, powrocie z tła i
w przejściach menu nie dało się tego wywołać. Pojawiło się po tym, jak testy zostawiły otwarty picker,
a Ty wybrałeś w nim plik.

Diagnoza:
- Tło menu miało kolor (35, 47, 85) zamiast (5, 18, 61). To dokładnie gra przykryta białą warstwą o krycie około 12%.
- `dumpsys SurfaceFlinger`: w stanie bladym okno aktywności, które leży nad powierzchnią gry (`SurfaceView`), miało treść na całym ekranie. W normalnym stanie jest całe przezroczyste i nie trafia do kompozycji.
- `dumpsys activity`: okno zawiera tylko `GameActivity$InputEnabledSurfaceView` i ten widok ma fokus.
- Odtworzenie za każdym razem: gra w tle, dowolny klawisz (urządzenie przechodzi w tryb klawiatury, wychodzi z trybu dotyku), powrót do gry.

Przyczyna: od Androida 8 system rysuje nad widokiem z fokusem półprzezroczyste podświetlenie
(`defaultFocusHighlight`), gdy urządzenie jest w trybie klawiatury. Widok gry ma fokus (potrzebny do
klawiszy) i zajmuje cały ekran, więc podświetlenie przykrywało całą grę. Na emulatorze tryb klawiatury
włączają klawiatura komputera i `adb shell input keyevent`, z którego korzystają testy. Stąd „czasami”.

Poprawka: jedna linia w `MainActivity.onCreate`, `mSurfaceView.defaultFocusHighlightEnabled = false`.
Sprawdzone ręcznie: bez poprawki obraz był blady za każdym razem, z poprawką dwa razy z rzędu prawidłowy.

Test automatyczny nie pomógł. Ten sam przebieg w teście instrumentacyjnym (także z
`setInTouchMode(false)`) przechodził również bez poprawki, bo w środowisku testowym efekt się nie
pojawia. Test, który niczego nie wykrywa, został usunięty.

Przy okazji widać było osobną rzecz. Instalacja nowej wersji przy otwartej aplikacji (Run w Android Studio)
potrafi odtworzyć starą aktywność w nowym procesie i zostawić czarny ekran. Dotyczy to tylko
reinstalacji w trakcie pracy, nie zwykłego używania. Ponowne uruchomienie pomaga.

## Krok 12: zawieszenie po wyjściu i ponownym otwarciu

Objaw: po wyjściu z gry i ponownym otwarciu zostawał ekran powitalny z logo Androida.

Diagnoza z logcat:
- Po wyjściu przyciskiem wstecz z ekranu tytułowego aktywność dostaje `Destroy`, a wątek gry `APP_CMD_DESTROY`, ale gra działa dalej.
- System zgłasza `Activity stop timeout` i `top resumed state loss timeout`: główny wątek aplikacji jest zablokowany.

Przyczyna:
- **winit 0.30** na Androidzie ignoruje `Destroy` (w jego kodzie: „TODO: forward onDestroy notification to application”).
- **Sterownik silnika** sprawdza `Platform::wants_exit` tylko podczas rysowania klatki, a po `Destroy` okna już nie ma.
- **Skutek:** `android_main` się nie kończy, a `GameActivity.onDestroy` czeka na wątek gry. Proces wisi, a następne otwarcie trafia do niego i nie może narysować aktywności.

Poprawka (bez zmian w silniku): `MainActivity.onDestroy` kończy proces (`exitProcess(0)`), zanim
GameActivity zacznie czekać.
- To ta sama zasada, co dotąd: jedna gra na proces, która zapisuje postęp na bieżąco.
- Następne otwarcie dostaje świeży proces.
- Zmiany konfiguracji (obrót itd.) nie niszczą aktywności dzięki `configChanges` w manifeście.

Sprawdzone ręcznie, trzy razy z rzędu: wstecz na ekranie tytułowym, proces kończy się od razu, ponowne
otwarcie pokazuje menu. Testu automatycznego nie ma, bo zakończenie procesu aplikacji kończy też proces
testu, który w nim działa. Istniejące 8 testów przechodzi.

## Krok 13: ponowny pomiar wydajności przed pull requestem

Gra na emulatorze wydawała się wolniejsza niż na początku. Ten sam pomiar co w kroku 10 (etap 1, Vulkan,
linie `perf:` co 5 s):

| Kiedy | FPS | Klatka p50 / p99 | Aktualizacja gry | Renderowanie |
|---|---|---|---|---|
| Krok 10 (commit `2622ef8`) | 60 | 16,7 / 19–28 ms | 0,25 ms | 16,4 ms |
| Teraz, ten sam kod Rust | 24–25 | 35–43 / 72–74 ms | 8–10 ms | 31–33 ms |
| Teraz, bez linii z podświetleniem fokusu (A/B) | 24–25 | 35–42 / 74 ms | 8,7–9,7 ms | 31–32 ms |
| Po restarcie systemu emulatora (pierwsze minuty) | 16–19 | 48–57 / 109–160 ms | 9–25 ms | 37–45 ms |
| 2 minuty po restarcie | 26–27 | 36–43 / 62–80 ms | 8,6–10 ms | 27–29 ms |
| **Emulator w osobnym oknie** (poza panelem Android Studio), 2 minuty po starcie | **60** | 16,6 / 18,4–18,7 ms | 0,15–0,17 ms | 16,5 ms |

Co wiadomo:
- **Kod gry się nie zmienił:** od commita `2622ef8` (pomiar z 60 FPS) zmienił się tylko `MainActivity.kt` (16 linii). `native/` jest bez zmian.
- **Podświetlenie fokusu nie jest przyczyną:** pomiar A/B z tą linią i bez niej daje to samo.
- **Wyświetlacz emulatora** cały czas ma 60 Hz.
- **Pętla w powłoce emulatora** (300 000 iteracji, niezależna od gry) trwała 414 ms przed restartem, 973 ms tuż po restarcie i 429 ms dwie minuty później. Szybkość emulatora mocno się waha, a wraz z nią czas aktualizacji gry.
- **Komputer** był obciążony w około 20%.

Wniosek: spadek z 60 do około 25 FPS wynika z emulatora, a nie z portu. Potwierdza to ostatni wiersz tabeli.
Ten sam APK w emulatorze uruchomionym jako osobne okno (`emulator -avd Pixel_9`) wraca do stałych 60 FPS
z aktualizacją gry 0,16 ms. W panelu Running Devices Android Studio pobiera każdą klatkę z GPU emulatora,
żeby ją pokazać, i to spowalnia emulator mniej więcej o połowę.

Do pomiarów i do grania na emulatorze lepiej używać osobnego okna emulatora (w Device Manager: „Launch in a
tool window” wyłączone albo uruchomienie z linii poleceń). Wiarygodne liczby da dopiero telefon (etap 4).

## Krok 14: wyjaśnienie przed wyborem pliku

Przy pierwszym starcie od razu otwierał się systemowy wybór pliku, bez słowa, czego gra potrzebuje. Gra nie
może tego napisać sama, bo czcionki ma dopiero z obrazu płyty.

Teraz `MainActivity.pickImage` pokazuje najpierw krótki dialog (`AlertDialog` z AppCompat, bez nowych
bibliotek):
- „Choose the game file”: obraz płyty Super Monkey Ball, np. `Super Monkey Ball (USA).rvz`, czyli kopia płyty GameCube (RVZ, ISO albo GCM).
- „Choose file” otwiera picker. „Cancel” zamyka grę, jak wcześniej anulowanie pickera.
- Gdy wybrany plik nie jest grą, ten sam dialog ma tytuł „This file cannot be used”, a jako treść powód podany przez silnik (np. „This file is not a GameCube disc image. Supported: …”). Wcześniej był to toast, który ucinał tekst do dwóch linii.
- Toast został tylko dla błędów krytycznych (`onGameError`).

Testy przechodzą przez dialog (przycisk „Choose file”). Test złego pliku sprawdza dialog z powodem.
Po otwarciu pickera testy czekają 1,5 s, bo stuknięcia w trakcie animacji otwierania przepadają. 8 z 8
testów przechodzi.

Banany przy napisie MONKEY BALL: silnik rysuje je tylko wtedy, gdy obok napisu jest miejsce. W pionie napis
zajmuje prawie całą szerokość, więc ich nie ma. W poziomie są, jak na desktopie (sprawdzone zrzutem).
To zachowanie silnika, nie błąd portu. Decyzja: gra zostaje w obu orientacjach, bez blokady w manifeście.

## Krok 15: sprawdzenie ręczne na emulatorze i APK na telefon

- Dźwięk cichnie, gdy aplikacja jest w tle, i wraca po powrocie. Po powrocie słychać chwilami trzaski. Emulator często tak gra, więc rozstrzygnie dopiero telefon.
- Joystick w grze działa. Aktywuje się tylko w lewej dolnej części ekranu: tak jest w silniku (`Layout::stick_zone` w `mb-app/src/ui.rs`, w poziomie lewe 45% szerokości, w pionie lewe 55% dolnych 40%). To nie błąd portu.
- Poprawione ostrzeżenia IntelliJ: `onDestroy` celowo bez `super.onDestroy()` (to ono czeka na wątek gry), `@SuppressLint("MissingSuperCall")` z wyjaśnieniem; nieużywane parametry; pisownia „canceled”.
- Na telefon idzie APK debug (`app/build/outputs/apk/debug/app-debug.apk`), instalowany ręcznie z pliku, bez debugowania USB. Kod Rusta jest w nim i tak budowany w profilu release, więc wydajność odpowiada wersji wydanej. APK ma biblioteki dla `arm64-v8a` (telefon) i `x86_64` (emulator).

## Krok 16: telefon

APK debug zainstalowany ręcznie na telefonie działa bez zastrzeżeń: grafika, dźwięk (bez trzasków po powrocie
z tła, więc te były winą emulatora) i sterowanie kulką. Etapy 1 i 2 są zamknięte.

Strefa joysticka (lewa dolna część ekranu) zostaje bez zmian: wynika z silnika, a zmiana wymagałaby zmian w
`monkey-ball-rs`, których port nie robi.

## Krok 17: żyroskop (etap 3)

Silnik ma już całe sterowanie przechyleniem, napisane dla przeglądarki:
- opcję „Controls: stick / tilt” i zakres przechylenia w menu, widoczne tylko przy `Caps::tilt`,
- polecenia `Command::Tilt { enabled, range_deg }` (start menu i każda zmiana opcji) oraz `Command::CalibrateTilt` (start etapu, przycisk „+” w grze),
- `TiltSteering`, czyli zamianę kątów na kierunek z martwą strefą i kalibracją.

Port dostarcza więc tylko kąty z czujnika i blokuje obrót ekranu, tak jak strona WWW (`web/main.js`) dostarcza zdarzenia `deviceorientation`.

Co powstało:
- **Kotlin, `MainActivity`:**
  - `hasTiltSensor()` jest wołane z Rusta raz, przed startem gry, i ustawia `Caps::tilt`.
  - `setTilt(on)` jest wołane z Rusta, gdy menu zmienia sposób sterowania. Rejestruje lub wyrejestrowuje słuchacza czujnika i ustawia `requestedOrientation` na `SCREEN_ORIENTATION_LOCKED` (zostaje bieżący obrót) albo `UNSPECIFIED`.
  - Czujnik: `TYPE_GAME_ROTATION_VECTOR`, a gdy go nie ma, `TYPE_ROTATION_VECTOR`. Wariant „game” nie używa kompasu: gra potrzebuje tylko kierunku „w dół”, a magnes w pobliżu nie obróci wtedy odczytu.
  - Czujnik działa tylko przy aktywności na wierzchu (`onResume` / `onPause`), więc w tle nie zużywa baterii.
- **Kotlin, `Tilt.kt`:**
  - `deviceTilt` liczy z macierzy obrotu (`getRotationMatrixFromVector`) kąty beta i gamma tak samo jak Chromium dla `deviceorientation`.
  - `getOrientation` odpadło, bo jego pitch kończy się na ±90°: telefon przechylony za pion sterowałby w złą stronę.
  - Obrót ekranu (`Display.rotation` × 90) idzie razem z kątami, bo `TiltSteering` sam zamienia osie w poziomie.
- **Rust, `native/src/lib.rs`:**
  - `nativeTilt` zapisuje ostatnią próbkę w `Mutex`.
  - `poll_input` przekazuje ją do `TiltSteering`, obsługuje oba polecenia i co klatkę wpisuje osie `TiltX`/`TiltY` do wejścia gry.
  - Wywołania JNI mają teraz wspólną funkcję `with_activity`.
- Nowych bibliotek nie ma.

Testy (15 z 15 przechodzi):

| Test | Co sprawdza |
|---|---|
| `TiltTest` (6 testów, bez uruchamiania gry) | kąty `deviceTilt` dla znanych obrotów: płasko, przód/tył, lewo/prawo, oba naraz, za pionem, ekranem w dół |
| `tiltSteeringListensToTheSensorAndKeepsTheRotation` | Options → Controls (klawisze w menu): włączone przechylenie, zablokowany obrót, próbki z czujnika; w tle brak próbek, po powrocie znowu są; po wyłączeniu obrót odblokowany i brak próbek |

Sprawdzone ręcznie na emulatorze (czujniki ustawiane z komputera: `adb emu sensor set acceleration`):
- Options pokazuje „CONTROLS TILT” i „TILT RANGE 25 DEG”. W etapie zamiast gałki jest przycisk „+” (kalibracja).
- Emulator w pozycji wyjściowej: kulka stoi (00 mph).
- Emulator przechylony o 45° do przodu: kulka sama jedzie prosto do mety (GOAL, 16,65 s).
- Obrót systemu do poziomu przy włączonym przechyleniu: gra zostaje w pionie. Po wyłączeniu przechylenia przechodzi w poziom, a po ponownym włączeniu zostaje w poziomie.
- W logcat są linie `tilt steering: true/false`, bez błędów.

Jeszcze nie sprawdzone: telefon, a w szczególności kierunki sterowania w poziomie. Na emulatorze sprawdzony był tylko pion.

Przy okazji: Android Studio podniósł AGP do 9.5.1 i Gradle do 9.8.2. Lint zgłasza tylko nowsze wersje (Gradle 9.9.0, games-activity 4.4.2); ostrzeżeń w kodzie nie ma. Ostrzeżenie Gradle o przestarzałym `Configuration.setVisible` pochodzi z AGP, nie z naszego skryptu.

## Krok 18: obrót ekranu w menu przy sterowaniu przechyleniem

Na telefonie sterowanie przechyleniem działa w pionie i w poziomie. Brakowało jednak sposobu na zmianę orientacji: obrót był zablokowany od chwili wybrania „Controls: tilt”, także w menu.

Teraz blokada obowiązuje tylko w etapie:
- Rust (`after_update` w `native/src/lib.rs`) woła `setTilt(true)`, gdy przechylenie jest wybrane i na wierzchu jest stan `play`, a `setTilt(false)` po wyjściu z etapu.
- W menu czujnik jest wyłączony, a ekran obraca się jak zwykle. Gracz ustawia telefon tak, jak chce grać, i dopiero wtedy wchodzi do etapu.
- Pauza należy do etapu, więc w pauzie obrót dalej jest zablokowany. Gra pauzuje się sama, gdy przechodzi w tło, więc po powrocie obrót jest dalej zablokowany, a gracz wraca do menu pauzy.
- Kalibracja na starcie etapu i na „GO” zostaje bez zmian, więc pierwsze odczyty po włączeniu czujnika ustawiają poziom.

| Test | Co sprawdza |
|---|---|
| `tiltSteeringListensToTheSensorAndKeepsTheRotationInAStage` | przechylenie wybrane w menu: obrót wolny i brak odczytów; w etapie: obrót zablokowany i odczyty z czujnika, w tle brak odczytów, po powrocie znowu są (gra w pauzie); po wyjściu z etapu przez pauzę: obrót wolny i brak odczytów; po powrocie do gałki etap bez blokady |

## Krok 19: przegląd kodu aplikacji

Przegląd kodu Kotlin, Rust (`native/`) i konfiguracji pod kątem dobrych praktyk Androida, bez zmian w silniku.

Poprawione:
- **Awaria przy zakończeniu gry.** Anulowanie wyboru pliku przy pierwszym starcie i „Remove game data” kończą `android_main` przez zakończenie procesu. `std::process::exit` uruchamiał destruktory statyczne bibliotek, a jeden z nich zwalniał referencję JNI z cudzym `JNIEnv`. W wersji debug (CheckJNI) kończyło się to SIGABRT i raportem awarii. Teraz `_exit(0)` z bionic: proces kończy się od razu, bez raportu („exited cleanly (0)”). Wszystko, co trzeba zachować, jest wtedy już zapisane.
- **Reguła R8** (`rules.keep`) zachowywała tylko metody `void`, a `hasTiltSensor()` zwraca `boolean`. Dziś R8 i tak nie zmienia klas aplikacji (`packageScope` obejmuje tylko androidx i kotlin), ale reguła zachowuje teraz wszystkie publiczne metody `MainActivity`. Usunięte komentarze z szablonu.
- Usunięta nieużywana przestrzeń nazw `tools` w manifeście.

Bez zmian, bo są proste i zgodne z praktykami: jedna aktywność `GameActivity`, wywołania JNI w obie strony bez dodatkowych bibliotek, czujnik tylko w etapie i tylko na wierzchu, `OnBackPressedCallback` zależny od `nav_depth`, `dataExtractionRules`, `FLAG_KEEP_SCREEN_ON`, immersive przez `WindowInsetsControllerCompat`.

## Krok 20: uproszczenie przed prezentacją

Cel: kod łatwiejszy do przeczytania i wyjaśnienia, bez zmian w działaniu.

- **Z Kotlina do Rusta: jedna skrzynka zamiast czterech zmiennych statycznych.** Funkcje `native*` (wybrany plik, wstecz, wcięcia ekranu, próbka przechylenia) tylko zostawiają wiadomość w `INBOX` (`Mutex<Inbox>`), a wątek gry odbiera ją raz na klatkę w `poll_input` i `insets`. Wcześniej były to `PICKED`, `BACK`, `INSETS` i `TILT`, każda innego typu (`Mutex`, `AtomicBool`, tablica `AtomicU32`).
- **Z Rusta do Kotlina: jedna funkcja `call(app, metoda, Arg)` zamiast pięciu.** `Arg` (`None`, `Int`, `Bool`, `Text`) wyznacza sygnaturę JNI, a błąd wywołania jest logowany w jednym miejscu. Osobno zostaje tylko `has_tilt_sensor`, jedyna metoda zwracająca wartość.
- **Dwa wyjścia z procesu opisane w jednym miejscu** (komentarz przy `MainActivity.onDestroy`): koniec aktywności kończy proces w Kotlinie, koniec gry w Ruście (`_exit` w `android_main`).
- `GameEvents.tilt` usunięte: dublowało stan aktywności. Test sprawdza blokadę obrotu (`requestedOrientation`), czyli to, co widzi gracz. Komentarz w `MainActivity` mówi, które metody służą tylko testom.
- `info()` zastąpione przez `game_data_line()`, wspólne dla startu i końca importu.
- `.idea/deploymentTargetSelector.xml` i `.idea/deviceManager.xml` poza repozytorium (zmieniały się przy każdym wyborze urządzenia).
- **Niestabilny test** `tiltSteeringListensToTheSensorAndKeepsTheRotationInAStage`: klawisze wysyłane bez przerwy, zanim ekran opcji się otworzył, czasem ginęły. Ten sam błąd występował na kodzie sprzed zmian. Teraz `pressKeys` z przerwami. Wszystkie 15 testów przeszło trzy razy z rzędu na emulatorze Pixel 9; `clippy -D warnings` i lint bez uwag do kodu.

## Krok 21: statystyki klatek na ekranie telefonu (etap 4)

Telefon tylko uruchamia gotowy APK: bez USB, adb, logcat i Profilera. Dlatego pomiar na telefonie odczytuje się z ekranu, a szczegółowe porównanie wariantu natywnego i WebView powstanie na emulatorze, gdzie narzędzia działają (liczby względne, nie wartości z telefonu). Bez pomiaru baterii (zbyt zależny od profili wydajności telefonu) i bez eksportu raportu do pliku.

- **Włączanie: skrót aplikacji** (przytrzymanie ikony → „Play with metrics”), `res/xml/shortcuts.xml` i `meta-data android.app.shortcuts` w manifeście. Skrót uruchamia `MainActivity` z dodatkiem `metrics=true`. Zwykłe uruchomienie nic nie pokazuje, więc gotowy APK nie wyświetla pomiarów, dopóki gracz o nie nie poprosi. Silnik (submoduł) bez zmian: opcja w menu gry wymagałaby zmian w `monkey-ball-rs`, a właściwość systemowa wymaga adb.
- **Rust** (`on_frame`): podsumowanie co 5 s gry, te same liczby co w logcat (`perf:`, format linii bez zmian), trafia też do `MainActivity.onPerf` jako kilka linii z nazwą GPU.
- **Kotlin** (`Metrics.kt`, `MetricsOverlay`): `TextView` na dole ekranu, dodany przez `addContentView` tylko przy włączonych pomiarach; dopisuje pamięć aplikacji (PSS, `Debug.getMemoryInfo`). Pamięć jest odczytywana w wątku UI, nie w wątku gry, żeby odczyt nie pojawił się jako wolna klatka w samych pomiarach.
- Test `metricsShortcutShowsFrameStatistics` (start z dodatkiem jak ze skrótu, etap, statystyki z GPU i pamięcią) oraz sprawdzenie w `laterStartsGoStraightToTheMenu`, że zwykły start nie pokazuje nakładki. 16 testów zielonych na emulatorze; skrót sprawdzony ręcznie w launcherze emulatora.

## Krok 22: przegląd rozwiązanych problemów i dobrych praktyk

Przegląd, czy wcześniejsze poprawki usuwają przyczyny, a nie objawy, i porównanie z typowymi praktykami Rust/Android.

**Poprawione: zamknięcie gry przy zmianie ustawień systemu.**
- Objaw (odtworzony na emulatorze): zmiana rozmiaru czcionki przy otwartej grze zamykała ją całkowicie (`app died, no saved state`).
- Przyczyna: `configChanges` w manifeście obejmowało obrót, rozmiar i `uiMode`, ale nie język, rozmiar i grubość czcionki, kierunek tekstu i kilka innych. Taka zmiana odtwarza aktywność, a `onDestroy` kończy proces (krok 12).
- Poprawka: `configChanges` wymienia teraz wszystkie zmiany znane platformie. Gra nie używa zasobów Androida zależnych od języka czy czcionki, więc nic nie musi się przeładować.
- Sprawdzone: ten sam proces po zmianie czcionki, języka aplikacji i trybu nocnego; 16 testów zielonych.

**Dokładna przyczyna awarii z kroku 19.** Ślad stosu: `android_main` → `exit` → `__cxa_finalize` → destruktor statyczny → `DeleteGlobalRef`. To globalny `s_gameTextInput` z Android Games SDK (kompilowanego przez `android-activity`), który trzyma `JNIEnv` wątku głównego. `exit()` działa więc tylko na wątku głównym (tak kończy `MainActivity.onDestroy`), a na wątku gry trzeba `_exit`. Android i tak zwykle kończy procesy aplikacji bez destruktorów (SIGKILL).

**Zgodne z praktykami:** `cargo-ndk` uruchamiany z Gradle przed każdym buildem; biblioteki `.so` wyrównane do stron 16 KB (`llvm-readelf`: segmenty `LOAD` z wyrównaniem `0x4000`, domyślnie od NDK r28); bez paniki przez granicę FFI (funkcje `native*` nie mają czego spanikować, błędy JNI są logowane); testy logiki na hoście w CI silnika (`cargo xtask ci`).

**Świadomie inaczej:**
- Bez Compose: interfejs gry rysuje silnik (wspólny z desktopem i przeglądarką), a Kotlin obsługuje tylko to, co wymaga Androida.
- Bez UniFFI: wątek i pętlę gry ma Rust, który woła aktywność; Kotlin wysyła tylko 4 proste wiadomości. UniFFI dodałby generator kodu i bibliotekę JNA. Ręczna warstwa JNI ma około 120 linii w dwóch miejscach (`Inbox`, `call`).
- Debug buduje obie architektury, a projekt Android nie ma własnego CI: obie rzeczy dodałyby konfigurację, a aplikacji nie upraszczają.

**Po przeglądzie przed prezentacją: lokalne referencje JNI.** Wątek gry nigdy nie wraca do Javy, więc lokalne referencje, które tworzy, nie są zwalniane same. `call(..., Arg::Text)` tworzył jedną na każdy napis wysłany do aktywności (zmiana stanu gry, podsumowanie `perf:` co 5 s). Objawów nie było, ale teraz napis jest zwalniany od razu (`env.auto_local`). `clippy -D warnings` bez uwag, 16 testów zielonych na emulatorze (debug, CheckJNI).

**Wersja 0.1.1** (`versionCode` 2): wydanie 0.1.0 z poprawką lokalnych referencji JNI, podpisane tym samym kluczem, więc instaluje się jako aktualizacja z zachowaniem danych gry i zapisów.

## Krok 23: silnik v1.1.0, wersja 0.2.0

**Przytrzymany przycisk zerowania.** Przy sterowaniu przechyłem przycisk z krzyżykiem zeruje teraz pozycję w każdej klatce, dopóki jest wciśnięty: można przechylić telefon do wygodnej pozycji i puścić przycisk, bez klikania po każdej zmianie. Krótkie stuknięcie działa jak wcześniej.
- Zmiana jest w silniku (`monkey-ball-rs` v1.1.0, `mb-app/src/play.rs`: `held` zamiast `pressed`), nie w porcie. Dzięki temu natywna aplikacja i przyszła wersja WebView zachowują się tak samo, a `native/` pozostaje bez zmian: obsługuje już `Command::CalibrateTilt`.
- W silniku: test na prawdziwym stanie gry (na starym kodzie pada od drugiej przytrzymanej klatki) i wszystkie bramki, łącznie z testem w przeglądarce.
- Tutaj: submoduł na `v1.1.0`, `clippy -D warnings` bez uwag, 16 testów zielonych na emulatorze. Samego przytrzymania przy przechylaniu nie da się sprawdzić bez telefonu.

**Wersja 0.2.0** (`versionCode` 3): nowe zachowanie dla gracza i nowy silnik, więc wersja minor, nie poprawka. Podpisana tym samym kluczem instaluje się jako aktualizacja.

## Krok 24: porządki przed WebView

- **AGP 9.5.3:** Android Studio podniósł wtyczkę z 9.5.1 (przez 9.5.2). Gradle zostaje 9.8.2. Build, `clippy -D warnings` i testy na emulatorze przechodzą.
- **Tabela „Środowisko”** pokazuje aktualne wersje: Rust 1.100, silnik v1.1.0, AGP 9.5.3.
- **Dokumentacja silnika** (`monkey-ball-rs`, osobny commit na `main`, bez nowego tagu): `PLAN.md`, `ARCHITECTURE.md` i `README.md` nie twierdzą już, że nic nie działało na telefonie. Wersja natywna działa na emulatorze i telefonie; WebView jeszcze nie powstał. Submoduł zostaje na `v1.1.0`, bo kod silnika się nie zmienił.

## Krok 25: aplikacja WebView (etap 5)

Druga aplikacja w tym samym projekcie: moduł `webview/`, osobny APK „Monkey Ball Web” (`io.github.rmesek.monkeyball.webview`), który można zainstalować obok wersji natywnej. Gra to strona z silnika (`cargo xtask build-web`: WebAssembly 4,0 MB i WebGL2), bez zmian i bez Rusta po stronie aplikacji.

**Budowanie.** Jak `cargoNdk` w `app/`: zadanie `buildSite` uruchamia `cargo xtask build-web` w submodule, a `copySite` (`Sync`) kopiuje `monkey-ball-rs/target/site` do `webview/src/main/assets/site` (w `.gitignore`) przed każdym buildem. APK release bez podpisu ma 1,7 MB (natywny 16,4 MB): strona w APK jest skompresowana, a WebView należy do systemu.

**`WebActivity`** (`ComponentActivity`, jedyna biblioteka `androidx.activity`), według `monkey-ball-rs/docs/ANDROID_WEBVIEW.md`:
- Pliki strony podaje `shouldInterceptRequest` pod adresem `https://appassets.androidplatform.net/site/` (około 20 linii, bez `androidx.webkit`). Adres https daje bezpieczny kontekst, więc strona zapisuje dane gry (144 MB) w swoim prywatnym systemie plików i przy następnym starcie nie pyta o obraz płyty. Każdy inny adres dostaje pustą odpowiedź 404, więc aplikacja niczego nie pobiera z sieci.
- `<input type="file">` strony otwiera systemowy picker dokumentów (`*/*`, jak w wersji natywnej).
- `onPause`/`onResume` przekazywane do WebView: strona jest ukryta, etap pauzuje, dźwięk milknie.
- `onRenderProcessGone`: nowy WebView i ponowne załadowanie strony; gra wraca do menu bez pytania o obraz.
- Ekran zawsze włączony, tryb immersive, `configChanges` jak w `app/` (obrót nie przeładowuje strony). Wcięcia ekranu obsługuje sama strona (`env(safe-area-inset-*)`); na emulatorze (WebView 145) HUD omija wycięcie aparatu w pionie i w poziomie.
- Kopia zapasowa: `app_webview/` (dane gry i zapisy strony) poza kopią w chmurze, przeniesienie na nowy telefon z wszystkim. Zapisów nie da się tam oddzielić od danych gry, więc w chmurze nie ma też zapisów.
- Skrót „Play with metrics” ładuje stronę z `?fps=1`: statystyki klatek liczy ten sam `PerfStats` silnika co w wersji natywnej (u góry, ze strony). Na dole aplikacja co 5 s dopisuje pamięć: swój proces (PSS) i pamięć WebAssembly gry.

**Problemy po drodze:**
- *Przycisk wstecz.* Pierwsza wersja używała `WebView.canGoBack()`, odświeżanego w `doUpdateVisitedHistory`. WebView nie zgłosił wpisu historii, który strona dodaje przez `history.pushState`, więc „wstecz” z podmenu zamykało aplikację (wykrył to test). Teraz „wstecz” woła `mbBack()` strony: krok wstecz w grze albo, na ekranie tytułowym, wyjście z aplikacji.
- *Klawisze w testach.* `adb shell input keyevent` wysyła zdarzenia bez kodu skanowania, więc w WebView `KeyboardEvent.code` jest pusty, a silnik (winit) rozpoznaje klawisze właśnie po nim. Gra ich nie widziała, choć docierały do strony (sprawdzone przez DevTools WebView). Prawdziwa klawiatura ma kody skanowania; testy wysyłają klawisze jako zdarzenia JavaScript z polem `code`.
- *Service worker* strony (do pracy offline w przeglądarce) nie rejestruje się, bo WebView pobiera jego skrypt poza `shouldInterceptRequest`. Strona to przewiduje (komunikat w konsoli), a w aplikacji nie jest potrzebny.

**Różnice wobec wersji natywnej, wynikające z WebView:**
- Grafika tylko przez WebGL2 (na emulatorze tłumaczony na OpenGL ES), nie Vulkan.
- Pamięci procesu renderera WebView (WebAssembly, WebGL) aplikacja nie może zmierzyć: to osobny, izolowany proces. Na telefonie widać więc tylko pamięć WebAssembly podaną przez stronę; pełną pamięć da `dumpsys meminfo` na emulatorze.
- Przy sterowaniu przechyleniem obraz nadal się obraca: wersja natywna blokuje obrót w etapie, a strona nie może tego zrobić w WebView (`screen.orientation.lock` działa tylko w trybie pełnoekranowym przeglądarki). Wymagałoby to mostu JavaScript-Kotlin (`addJavascriptInterface`), którego przewodnik silnika celowo unika. Na telefonie wystarczy wyłączyć autoobrót.

**Testy** (`webview/src/androidTest/.../WebTest.kt`, 8, zielone na emulatorze Pixel 9, API 37): bezpieczny kontekst, WebGL2 i brak żądań poza aplikacją; import z pickera i zapamiętane dane gry; start prosto do menu; systemowy „wstecz”; skrót z pomiarami; powrót z tła w etapie; śmierć renderera (`chrome://crash`); zdarzenia żyroskopu na stronie. Na emulatorze etap 1 w WebView: 58,5 FPS, p99 26–34 ms (pierwszy rzut oka, nie pomiar).

**Pełny przebieg przed wydaniem:** lint obu modułów (tylko znane nowsze wersje bibliotek, celowo pominięte), 16 testów aplikacji natywnej i 8 testów WebView zielonych. Jeden test natywny (`aFileThatIsNotTheGameIsRefused`) raz nie doczekał się otwarcia pickera; przy powtórce przeszedł, a jego kod się nie zmienił.

**Wersja 0.3.0.** Aplikacja natywna `versionCode` 4 (bez zmian w działaniu, ta sama wersja w obu APK), aplikacja WebView `versionCode` 1.

**Telefon (podpisane APK 0.3.0, sprawdzone ręcznie).** Obie aplikacje działają. Jedyna różnica, jaką widać: import obrazu płyty w WebView trwa około 2 minut (na emulatorze 54–77 s). To koszt jednorazowy, bo dane gry zostają zapamiętane. Przyczynę zmierzył krok 28: wolne było czytanie pliku z adresu `content://` w WebView; od wersji z kroku 28 aplikacja podaje stronie kopię pliku i import trwa kilka sekund.

## Krok 26: przegląd kodu, czas importu, wersja 1.0.0

**Silnik v1.1.1.** Wydanie samej dokumentacji, bez zmian w kodzie od 1.1.0: `ANDROID_WEBVIEW.md` opisuje, co pokazał emulator (przycisk wstecz przez `mbBack()`, klawisze z `adb` bez `code`), a `PLAN.md`, `ARCHITECTURE.md` i README mówią, że obie wersje aplikacji działają. Bramki silnika zielone (550 testów, wasm 4 005 575 B z budżetu 4 127 298, 93 sprawdzenia w Chrome 158). Submoduł na `v1.1.1`.

**Niezależny przegląd kodu** (osobny agent, bez kontekstu tej pracy, tylko czytanie kodu). Błędów powodujących awarię w zwykłym użyciu nie znalazł. Poprawione:
- *Błąd krytyczny bez komunikatu.* Po błędzie (np. utrata urządzenia graficznego) aktywność pokazuje toast, ale `android_main` kończył proces (`_exit`) od razu, więc toast mógł nie zdążyć i gra po prostu znikała. Teraz proces czeka 3,5 s (czas toastu) przed końcem.
- *Drugi dialog wyboru pliku w trakcie importu.* Gdy system zabił proces przy otwartym pickerze, odtworzona aktywność dostawała wynik pickera przed pierwszą klatką gry, a ekran importu i tak prosił o obraz: dialog otwierał się nad trwającym importem, a „Cancel” kończył grę w połowie. Teraz prośba z tej samej klatki, w której obraz już przyszedł, jest pomijana (`native/src/lib.rs`, `poll_input`).
- *WebView po śmierci renderera w tle.* Nowy WebView nie był wstrzymany, więc strona mogła grać muzykę za inną aplikacją. Teraz startuje wstrzymany, gdy aktywność nie jest na wierzchu.
- *WebView niszczony, gdy był jeszcze w widoku* (`onNewIntent`, `onDestroy`), i niebezpieczne rzutowanie przy śmierci renderera: jedna funkcja `dropPage()` najpierw odłącza, potem niszczy.
- *Testy WebView bez danych gry* czekały 30 s i padały; teraz są pomijane jak w `GameTest`.
- *Dokumentacja:* „toast” przy złym pliku to od kroku 14 dialog (TODO, `GameEvents`).

Świadomie bez zmian: brak przejścia na GLES w trakcie gry, gdy Vulkan się zgłasza, ale powierzchnia nie działa (żadne urządzenie tego nie pokazało, a zmiana dotyczyłaby sterownika silnika).

**Czas importu w pomiarach.** Obie aplikacje pokazują w nakładce „Play with metrics” linię `import N s` po pierwszym imporcie i zapisują ją w logcat (`import: stored, N s`): od wybranego pliku do gotowych danych gry. Pierwszy odczyt na emulatorze: **natywnie 1,0 s, w WebView 55,8 s**. Przyczynę i poprawkę opisuje krok 28 (czytanie pliku z adresu `content://`; z kopii pliku import trwa około 6 s).

**Procedura pomiarów** jest w TODO.md, etap 4: co, gdzie i jakim poleceniem mierzyć.

**Sprawdzone:** `clippy -D warnings` bez uwag, lint obu modułów (tylko znane nowsze wersje bibliotek), 16 testów natywnych i 8 testów WebView zielonych na emulatorze, linia `import` w obu nakładkach sprawdzona ręcznie.

**Wersja 1.0.0** obu aplikacji (natywna `versionCode` 5, WebView `versionCode` 2).

## Krok 27: awaria pomiarów w wydaniu natywnym, 1.0.0 wydana ponownie

**Objaw (zgłoszony z telefonu):** aplikacja natywna 1.0.0 uruchomiona skrótem „Play with metrics” zamykała się. Odtworzone na emulatorze na tym samym APK: gra działała do pierwszego podsumowania pomiarów (5 s etapu), a wtedy wątek UI padał: `java.lang.IllegalAccessError: Class kotlin.collections.b extended by class y5 is inaccessible`.

**Przyczyna:** nowa linia z kroku 26 w `MetricsOverlay.show` składała tekst przez `listOfNotNull(...).joinToString(...)`. Build release przepuszcza biblioteki Kotlina przez optymalizację R8 (`packageScope` w `app/build.gradle.kts`), a ta przeniosła używane przez to wywołanie klasy tak, że aplikacja nie mogła do nich sięgnąć. W buildzie debug (bez R8) wszystko działało, więc testy instrumentacyjne, które budują debug, tego nie wykryły.

**Poprawka:** zwykłe łączenie napisów (`"$import
$stats"`), bez kolekcji Kotlina. Wersja WebView 1.0.0 z pomiarami przeszła import i etap bez awarii, więc jej kod zostaje bez zmian.

**Sprawdzone:** build release poprawionej wersji podpisany kluczem debug Android Studio, na emulatorze: import (1,0 s), etap, ponad 25 s pomiarów bez awarii, nakładka z czasem importu, klatkami i pamięcią. WebView 1.0.0 (podpisany APK z wydania): import 53,7 s, etap około 60 FPS, nakładka działa. Testy natywne: 16 zielonych.

**Wniosek na przyszłość:** przed wydaniem uruchamiać build release (z R8), a nie tylko debug, przez ścieżki, które zmieniły się w kodzie Kotlina.

**Wydanie 1.0.0 zastąpione poprawionym** (wydanie było na GitHubie niecałą godzinę): aplikacja natywna nadal nazywa się 1.0.0, ale ma `versionCode` 6, więc instaluje się jako aktualizacja na pierwszy APK 1.0.0 (`versionCode` 5) z zachowaniem danych gry i zapisów. WebView zostaje przy pierwszym APK 1.0.0 (`versionCode` 2), bo jego kod się nie zmienił. Tag `v1.0.0` wskazuje commit z poprawką. Pod nazwą 1.0.0 istniały przez chwilę dwa różne APK natywne, więc w pomiarach podawać `versionCode` 6 albo sumę SHA-256 pliku z wydania.


## Krok 28: import w WebView z kopii pliku, nakładka na wąskim ekranie, 1.0.0 wydana ponownie

**Import w WebView.** Import obrazu płyty trwał w WebView 73–80 s na emulatorze i około 2 minut na telefonie (natywnie około 1 s). Opis przyczyn z kroków 25 i 26 (WebAssembly bez SIMD, sprawdzenie paczki, zapis do OPFS) był domysłem i okazał się błędny. Pomiar na emulatorze (Pixel_9, ten sam plik RVZ 497 MB):

| Wariant | Kopia pliku | Import na stronie | Razem |
|---|---|---|---|
| Plik z pickera podany stronie jako `content://` (1.0.0) | – | 79,8 s; z rozgrzanym cache plików 73,2 s | 73–80 s |
| Kopia do cache aplikacji zwykłym strumieniem | 15,4 s | 8,9 s | 24 s |
| Kopia do cache z deskryptora pliku (`FileChannel.transferTo`) | 1,4–1,6 s | 4,8–4,9 s | około 6 s |

Strona czyta obraz kawałkami po około 1 MB (`Blob.slice` i `FileReaderSync` w workerze). Z adresu `content://` każdy taki odczyt w WebView był bardzo wolny. Osobna sesja zmierzyła to dokładniej na emulatorze: każdy odczyt (`Blob.slice`) dokumentu `content://` kosztuje w WebView stałe 40–70 ms, niezależnie od miejsca w pliku (początek i koniec tak samo) i prawie niezależnie od rozmiaru (4 KB: 55 ms, 1 MB: 56 ms, 64 MB: 430 ms, czyli około 150 MB/s), więc to stały koszt każdego odczytu, a nie czytanie pliku od początku. `am trace-ipc` dla 20 odczytów pokazał około 1380 wywołań binder, prawie wszystkie z `org.chromium.base.ContentUriUtils`: przy każdym odczycie Chromium sprawdza, czy dokument istnieje (otwiera deskryptor i pyta dostawcę), czyta jego rozmiar i datę i otwiera go od nowa, około 66 wywołań między procesami na odczyt. Chrome 158 na Androidzie zachowuje się tak samo, bo to ten sam kod Chromium (pełny import na emulatorze 55,3 s); Firefox (silnik Gecko) jest szybki, najpewniej dlatego, że sam kopiuje wybrany plik (niepotwierdzone w jego kodzie). Z pliku w pamięci aplikacji strona importuje w 5 s, tak jak przeglądarka na komputerze (1,3 s w dokumentacji silnika). WebAssembly, sprawdzenie paczki i zapis do OPFS kosztują razem tylko te kilka sekund.

**Poprawka** (`WebActivity.copyToCache`): po wyborze pliku aplikacja kopiuje go w tle do `cache/picked/` (pod nazwą dokumentu, którą strona pokazuje) i podaje stronie `file://` tej kopii. Działa przy wyłączonym `allowFileAccess`. Gdy kopia się nie uda (na przykład brak miejsca), strona dostaje dokument jak wcześniej. Kopia znika razem z aktywnością, bo bez zapisanych danych gry strona czyta z niej przez całą sesję. Nakładka „Play with metrics” pokazuje `import N s (copy M s)`: N liczone od wybranego pliku, razem z kopią, tak jak w aplikacji natywnej.

**Nakładka klatek na wąskim ekranie.** Na telefonie górna nakładka strony (`?fps=1`) wychodziła poza ekran, bo element miał `white-space: pre`. Poprawka jest w silniku (wersja 1.1.2): linie zawijają się w szerokości ekranu, a test przeglądarki silnika sprawdza to na ekranie wielkości telefonu. Ten sam silnik opisuje też kopię pliku w poradniku `docs/ANDROID_WEBVIEW.md`.

**Dwie poprawki silnika przy okazji (też 1.1.2).** Wygaszone strzałki przewijania listy w menu (w obu aplikacjach) miały jasne poziome paski: strzałka składa się z siedmiu pasków, które nachodziły na siebie o pół piksela, a przy przezroczystym kolorze nakładka była jaśniejsza. Teraz paski stykają się na pełnych pikselach. Test przeglądarki silnika włącza emulację fokusu (`Emulation.setFocusEmulationEnabled`), bo kliknięcie innego okna w trakcie testu pauzowało grę i psuło przebieg.

**Sprawdzone na emulatorze:**
- testy `WebTest`: 8 zielonych; test importu sprawdza czas poniżej 30 s, kopię w cache i jej usunięcie po zamknięciu aktywności;
- lint;
- build release (R8) podpisany kluczem debug: import 6,7 s (w tym kopia 1,6 s), menu i nakładka bez awarii.

**Wydanie 1.0.0 zastąpione ponownie,** całe, bo 1.0.0 ma być wersją do pomiarów. WebView ma `versionCode` 3, aplikacja natywna `versionCode` 7. Obie są zbudowane z silnikiem 1.1.2, więc poprawione strzałki ma też aplikacja natywna (jej własny kod się nie zmienił). Obie instalują się jako aktualizacja na wcześniejsze APK 1.0.0. W pomiarach podawać `versionCode` albo sumę SHA-256 pliku z wydania.

## Krok 29: pomiary na telefonie (Samsung Galaxy S23)

APK z wydania 1.0.0 (natywna `versionCode` 7, WebView `versionCode` 3), każda aplikacja zmierzona 3 razy, każdy pomiar po nowym imporcie. Odczyt z nakładki „Play with metrics” na etapie Beginner 1, kulka stoi, około 30 s od startu etapu, pionowo. W tabeli mediana, w nawiasie najmniejsza i największa wartość.

| | natywna (Vulkan, Adreno 740) | WebView (WebGPU) |
|---|---|---|
| import (w WebView razem z kopią pliku) | 0,9 s (0,9–0,9) | 4,0 s (4,0–4,6) |
| w tym kopia pliku do pamięci aplikacji | – | 0,9 s (0,8–1,0) |
| FPS | 119,5 (119,5–119,9) | 119,3 (118,9–119,5) |
| klatka p99 | 10,5 ms (10,5–10,7) | 9,0 ms (8,9–9,1) |
| najgorsza klatka | 17,0 ms (12,5–17,2) | 39,1 ms (38,3–54,5) |
| update (średnio) | 0,18 ms (0,18–0,19) | 0,20 ms (0,20–0,21) |
| render (średnio; patrz niżej) | 8,12 ms (8,09–8,13) | 0,70 ms (0,67–0,71) |
| wywołania rysowania | 184 | 184 |
| pamięć: PSS aplikacji | 355 MB (352–358) | 228 MB (200–236) |
| pamięć WebAssembly | – | 18,1 MB |

Sprawdzenie na WebView `versionCode` 4 (krok 30, ta sama strona gry): import 4,0 s (kopia 0,7 s), 119,2 FPS, średnio 8,39 ms, p99 9,0 ms, najgorsza 40,4 ms, długich klatek 2 z 1024, PSS aplikacji 227 MB, WebAssembly 18,1 MB, czyli w zakresie trzech pomiarów powyżej.

Dodatkowo z nakładki: klatka natywnie p50 8,3 ms (8,3–8,4); w WebView średnio 8,38 ms (8,37–8,41), długich klatek 2 z 1024 (1–3), płótno 720 x 1560 w skali 1,00. Start do menu, rozmiary po instalacji i zużycie CPU są mierzone tylko na emulatorze.

**Wnioski:**
- Import po poprawce z kroku 28: w WebView 4,0 s zamiast około 2 minut przed poprawką; natywnie 0,9 s.
- Obie aplikacje trzymają 120 Hz ekranu. W WebView p99 jest nawet niższe, ale pojedyncze klatki dochodzą do 38–55 ms (1–3 na 1024); natywnie najgorsza to 12,5–17,2 ms.
- Na S23 strona w WebView rysuje przez WebGPU (`BrowserWebGpu`), nie przez WebGL2, jak zakładały dokumentacja i notatki wydania (WebGL2 był na emulatorze).
- Trzy liczby nie są porównywalne wprost:
  - `render` natywny liczy od `get_current_texture()` do `present()` (`mb-driver`), razem z czekaniem na wolny obraz z łańcucha wymiany, stąd około 8 ms przy 120 Hz; w WebView to tylko przygotowanie poleceń;
  - WebView rysuje w 720 x 1560, a aplikacja natywna w pełnej rozdzielczości ekranu;
  - PSS WebView nie obejmuje procesu renderera, w którym działa strona.

## Krok 30: pomiary na emulatorze

**Warunki.** Emulator Pixel_9 (Android 17, obraz `google_apis_playstore` x86_64, 4 rdzenie, 2 GB RAM, ekran 1080 x 2424 przy 60 Hz, emulator 37.3.10.0), uruchomiony jako osobne okno. Komputer: AMD Ryzen 9 7900X, 32 GB RAM, NVIDIA GeForce RTX 4080, Windows 11. Android System WebView 156.0.8078.47. APK z wydania 1.0.0 (natywna `versionCode` 7, WebView `versionCode` 3), zainstalowane od zera. Każdy pomiar 3 razy; w tabelach mediana, w nawiasie najmniejsza i największa wartość. Polecenia i skrypty: adb, logcat, `dumpsys`, `top`, nagranie ekranu (`screenrecord`) i ffmpeg.

**Import** (`pm clear`, start ze skrótu „Play with metrics”, obraz z Downloads; natywnie linia `import: stored` w logcat, w WebView nakładka):

| | natywna | WebView |
|---|---|---|
| import | 1,0 s (0,7–1,0) | 5,3 s (5,1–6,7) |
| w tym kopia pliku | – | 1,1 s (1,0–1,7) |

**Start do menu** (dane gry już są; `am force-stop`, ekran główny, `am start -W`, nagranie ekranu 1080 x 2424 i analiza klatek: od pierwszej klatki z otwierającym się oknem aplikacji do pierwszej klatki gry z tytułem i do menu w pełni widocznego, bo gra rozjaśnia menu z czerni):

| | natywna | WebView |
|---|---|---|
| pierwsza klatka gry | 0,49 s (0,46–0,55) | 1,25 s (1,23–1,51) |
| menu w pełni widoczne | 0,66 s (0,63–0,70) | 1,25 s (1,23–1,51) |
| `TotalTime` z `am start -W` (do pierwszej klatki okna) | 502 ms (476–512) | 589 ms (558–815) |

WebView najpierw pokazuje na około pół sekundy stronę startową („Loading the engine...”), potem od razu całe menu, stąd obie liczby równe.

**Etap** (Beginner 1, kulka stoi, start ze skrótu „Play with metrics”; po 30 s etapu: natywnie ostatnia linia `perf:` z logcat, okno 5 s; w WebView nakładka strony, ostatnie 1024 klatki; `dumpsys meminfo`; `top`, druga próbka po 5 s, procent jednego rdzenia):

| | natywna, Vulkan | natywna, OpenGL ES | WebView (WebGL2) |
|---|---|---|---|
| FPS | 60,0 (60,0–60,0) | 52,0 (51,5–53,6) | 59,9 (59,2–60,0) |
| klatka p50 (WebView: średnio) | 16,6 ms (16,6–16,7) | 18,2 ms (17,7–18,3) | 16,68 ms (16,66–16,90) |
| klatka p99 | 19,0 ms (18,6–19,5) | 26,3 ms (25,3–27,9) | 22,4 ms (21,7–28,9) |
| najgorsza klatka | 21,6 ms (20,4–23,5) | 27,5 ms (26,4–38,4) | 35,6 ms (22,8–45,0) |
| update (średnio) | 0,17 ms (0,17–0,18) | 2,39 ms (2,33–2,42) | 0,13 ms |
| render (średnio) | 16,45 ms (16,44–16,46) | 16,80 ms (16,29–16,99) | 0,94 ms (0,91–0,97) |
| wywołania rysowania | 184 | 184 | 184 |
| pamięć: TOTAL PSS aplikacji | 62,5 MB (62,5–62,7) | 57,6 MB (57,2–57,7) | 93,6 MB (93,6–93,7) |
| pamięć: proces renderera WebView | – | – | 169,7 MB (169,4–169,9) |
| pamięć razem | 62,5 MB | 57,6 MB | 263,3 MB (263,2–263,4) |
| CPU aplikacji | 16,0 % (15,4–16,0) | 95,8 % (95,4–96,8) | 54,4 % (49,4–63,6) |
| CPU renderera WebView | – | – | 27,8 % (27,6–28,4) |
| CPU razem | 16,0 % | 95,8 % | 82,8 % (77,2–91,2) |

Grafika: natywnie Vulkan przez `Goldfish GFXStream (NVIDIA GeForce RTX 4080)`, OpenGL ES przez `Android Emulator OpenGL ES Translator`; strona w WebView dostała WebGL2 (ten sam translator), a nie WebGPU jak na telefonie. Płótno WebView 822 x 1845 (skala 1,00), aplikacja natywna rysuje w 1080 x 2424. W WebView długich klatek 5 z 1024 (0–20).

**Rozmiary** (Ustawienia → Aplikacje → Pamięć i pamięć podręczna, po imporcie; Settings liczy w MB dziesiętnych):

| | natywna | WebView |
|---|---|---|
| plik APK | 16,4 MB (16 388 033 B) | 1,7 MB (1 668 820 B) |
| aplikacja po instalacji | 17,13 MB | 1,93 MB |
| dane użytkownika (dane gry i zapisy) | 144 MB | 149 MB |

**Wady znalezione przy pomiarach.** Pamięć podręczna WebView miała 506 MB: kopia obrazu płyty z kroku 28 jest usuwana w `onDestroy`, a po zatrzymaniu procesu przez system (tu `am force-stop`) `onDestroy` nie jest wywoływane, więc kopia zostaje do następnego wyboru pliku. System może wyczyścić pamięć podręczną przy braku miejsca, ale do tego czasu zajmuje ona około 500 MB.

**Poprawka (WebView `versionCode` 5, nadal wersja 1.0.0).** Pierwsza poprawka (`versionCode` 4) usuwała pozostawioną kopię dopiero przy następnym starcie; na telefonie (S23) zamknięcie aplikacji przez przesunięcie w widoku ostatnich aplikacji kończy proces bez `onDestroy`, więc kopia (aplikacja zajmowała wtedy 649 MB) zostawała do następnego otwarcia. Kopia jest potrzebna tylko do końca importu, więc teraz znika od razu, gdy strona zapisze dane gry: strona wypisuje wtedy do konsoli `import: stored, N s` (po uruchomieniu gry z zapisanych danych i zatrzymaniu workera importu), a `WebChromeClient.onConsoleMessage` usuwa kopię. Zostaje tylko wtedy, gdy strona nie mogła zapisać danych gry i gra z pliku przez całą sesję (`import: live`). Poza tym kopia znika przy każdej nowej stronie (start aktywności, także po zakończeniu procesu przez system, nowy renderer, przeładowanie skrótem metryk), w `onDestroy` i przy następnym wyborze pliku. Testy `WebTest` (8 zielonych): test importu czeka, aż kopia zniknie po zapisie danych gry; `laterStartsGoStraightToTheMenu` zostawia kopię przed startem i sprawdza, że znika. Sprawdzone w buildzie release (R8) podpisanym kluczem debug: zaraz po imporcie, przy wciąż działającej grze, pamięć podręczna 385 kB. Pomiary z kroków 29 i 30 były na `versionCode` 3; poprawka nie dotyka niczego, co mierzyły.

**Wnioski (emulator):**
- Import: natywnie około 1 s, w WebView około 5 s (z tego około 1 s to kopia pliku).
- Start do menu: natywnie około 0,5–0,7 s, w WebView około 1,25 s (strona ładuje i kompiluje moduł WebAssembly).
- Wydajność: Vulkan trzyma 60 FPS najrówniej (p99 19,0 ms); WebView też 60 FPS, ale z wyższym p99 (22,4 ms) i pojedynczymi klatkami do 45 ms; OpenGL ES na emulatorze nie trzyma 60 FPS (52) i zajmuje cały rdzeń, bo translator OpenGL ES emulatora kosztuje dużo CPU (`update` 2,4 ms wobec 0,17 ms).
- Pamięć: WebView zużywa około 4 razy więcej (263 MB wobec 62,5 MB), głównie w procesie renderera; sama gra w WebAssembly to około 19 MB.
- CPU: WebView około 5 razy więcej niż natywny Vulkan (83 % wobec 16 % rdzenia); proces aplikacji WebView liczy też wątek GPU przeglądarki, który WebView uruchamia w procesie aplikacji.
- Rozmiar: APK WebView jest 10 razy mniejszy (silnik graficzny i dźwięk daje system); po imporcie dane obu aplikacji są podobne (144 i 149 MB).
- `render` natywny i webowy znaczą co innego (krok 29), a rozdzielczość rysowania jest różna (1080 x 2424 wobec 822 x 1845).

## Krok 31: WebView bez obejść, 1.0.0 wydana ponownie

**Decyzja.** Aplikacja WebView ma pokazywać WebView takie, jakie jest, z tym, co robi każda aplikacja z WebView, bez obejść cudzych błędów. Kopia wybranego pliku (kroki 28–30) i jej usuwanie zostały wycofane. Zostały standardowe mechanizmy: strona pod adresem https z plików APK (bezpieczny kontekst, dane gry w prywatnym systemie plików strony), wybór pliku przez systemowy picker dokumentów, przycisk wstecz przez `mbBack()` strony, pauza strony razem z aktywnością (bez muzyki w tle), nowa strona po śmierci procesu renderera, pełny ekran, ekran włączony, blokada innych adresów, skrót „Play with metrics”. Kod `WebActivity` jest taki jak przed krokiem 28 (`cc645a9`), poza komentarzem przy wyborze pliku; WebView `versionCode` 6, nadal wersja 1.0.0.

**Długi import to cecha przeglądarki, nie błąd gry ani portu.** Strona czyta obraz płyty kawałkami (`Blob.slice`), tak samo w przeglądarce na komputerze, gdzie import trwa 1,3 s. Na Androidzie Chromium, czyli silnik przeglądarki w WebView i w Chrome, przy każdym odczycie dokumentu `content://` od nowa sprawdza i otwiera dokument (około 66 wywołań między procesami, 40–70 ms na odczyt; krok 28). Chrome na Androidzie importuje tak samo wolno (55,3 s na emulatorze). Ani silnik gry, ani kod aplikacji nie mają na to wpływu; aplikacja natywna czyta ten sam plik prosto z deskryptora i importuje w około 1 s.

**Import w wariancie bez kopii:**
- emulator (build release z R8 podpisany kluczem debug, 3 pomiary, nakładka „Play with metrics”): 56,9 s (55,7–59,7);
- telefon Samsung Galaxy S23: 104,3 s, jeden pomiar (zrzut ekranu z 2026-11-29, WebView 1.0.0 `versionCode` 2, ta sama ścieżka bez kopii).

Wartości importu WebView w krokach 29 i 30 (4,0 s na telefonie, 5,3 s na emulatorze) dotyczą wariantu z kopią (`versionCode` 3–5). Pozostałe pomiary z tych kroków (klatki, pamięć, CPU, start, rozmiar) kopia nie zmieniała, bo działała tylko podczas importu; tabela w README podaje import bez kopii.

**Sprawdzone:** testy `WebTest` 8 zielonych (test importu 68,8 s; za pierwszym razem nie przeszedł, bo ekran emulatora wygasł w trakcie testów i picker się nie otworzył); lint bez uwag; build release z R8: trzy importy i nakładka bez awarii.
