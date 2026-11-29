# Port silnika gry 3D na system Android

Celem pracy jest zbadanie, jak w praktyce przebiega proces przenoszenia aplikacji na platformę mobilną, na
przykładzie projektu w języku Rust wykorzystującego bibliotekę [wgpu](https://wgpu.rs/) jako wieloplatformowe
API graficzne wspierające m.in. Vulkan oraz WebAssembly.

## Wymagania

Obowiązkowe:

- Zbudowanie aplikacji w formie pakietu APK możliwego do zainstalowania na telefonie.
- Uruchomienie gry natywnie przez API Vulkan, a w razie problemów w komponencie WebView.
- Wczytanie danych gry z obrazu płyty wybranego z pamięci telefonu.
- Obsługa sterowania dotykiem na ekranie telefonu.
- Odtwarzanie dźwięków i muzyki z gry.

Opcjonalne:

- Uruchomienie gry zarówno natywnie przez API Vulkan, jak i w komponencie WebView.
- Porównanie możliwości i wydajności obu sposobów uruchomienia.
- Integracja żyroskopu jako alternatywnej opcji sterowania w grze.
- Wykorzystanie systemu plików Androida do przechowywania danych z obrazu gry.
- Wykorzystanie systemu plików Androida do zapisu stanu rozgrywki.

## Postęp

| Data | Postęp |
|---|---|
| 2026-10-07 | Rozpoczęcie prac nad silnikiem gry `monkey-ball-rs` |
| 2026-10-26 | Uzupełnienie README |
| 2026-11-02 | Projekt w Android Studio z silnikiem gry jako submodułem, budowanym z poziomu Gradle; aplikacja z aktywnością `GameActivity` |
| 2026-11-02 | Pierwsze uruchomienie na emulatorze: grafika przez Vulkan (OpenGL ES w razie problemów), wczytanie danych gry z obrazu płyty, sterowanie dotykiem, dźwięk |
| 2026-11-02 | Testy automatyczne uruchamiane z Android Studio; poprawki działania na Androidzie (paski systemowe, przycisk wstecz, powrót z tła, ponowne otwarcie) i pomiar wydajności |
| 2026-11-09 | Sterowanie żyroskopem (przechylenie telefonu) jako opcja w grze; obraz nie obraca się podczas sterowania; testy automatyczne |
| 2026-11-15 | Pomiar wydajności na telefonie: statystyki na ekranie, włączane skrótem „Play with metrics” |
| 2026-11-17 | Przycisk zerowania żyroskopu działa także przytrzymany: wystarczy przechylić telefon i puścić |
| 2026-11-29 | Druga aplikacja: ta sama gra w komponencie WebView (WebAssembly i WebGL2), do porównania z wersją natywną |
| 2026-11-29 | Poprawki po niezależnym przeglądzie kodu; czas importu w pomiarach obu aplikacji |
| 2026-11-29 | Import w WebView z kopii pliku (około 6 s zamiast ponad minuty); nakładka klatek mieści się na ekranie telefonu (silnik 1.1.2) |
| 2026-11-29 | Pomiary obu aplikacji na telefonie (Samsung Galaxy S23) i na emulatorze |
| 2026-11-30 | WebView usuwa kopię obrazu płyty (około 500 MB) pozostawioną, gdy system zakończył aplikację |

## Porównanie

Aplikacja natywna (Vulkan, OpenGL ES jako zapas) i aplikacja WebView (WebAssembly; WebGL2 albo WebGPU), wydanie 1.0.0. Mediana z 3 pomiarów; etap Beginner 1, kulka stoi, odczyt po 30 s. Szczegóły, zakresy i metoda: PROGRESS.md, kroki 29 (telefon) i 30 (emulator).

**Telefon Samsung Galaxy S23** (ekran 120 Hz; odczyt z nakładki „Play with metrics”):

| | natywna (Vulkan) | WebView (WebGPU) |
|---|---|---|
| import obrazu płyty | 0,9 s | 4,0 s |
| FPS | 119,5 | 119,3 |
| klatka p99 / najgorsza | 10,5 / 17,0 ms | 9,0 / 39,1 ms |
| pamięć (PSS aplikacji) | 355 MB | 228 MB + proces renderera (niewidoczny dla aplikacji) |

**Emulator Pixel_9** (Android 17, ekran 60 Hz; adb, logcat, `dumpsys`, `top`, nagranie ekranu):

| | natywna, Vulkan | natywna, OpenGL ES | WebView (WebGL2) |
|---|---|---|---|
| import obrazu płyty | 1,0 s | | 5,3 s |
| start do menu | 0,66 s | | 1,25 s |
| FPS | 60,0 | 52,0 | 59,9 |
| klatka p99 / najgorsza | 19,0 / 21,6 ms | 26,3 / 27,5 ms | 22,4 / 35,6 ms |
| pamięć (TOTAL PSS, z rendererem WebView) | 62,5 MB | 57,6 MB | 263,3 MB |
| CPU (procent jednego rdzenia) | 16 % | 96 % | 83 % |
| plik APK | 16,4 MB | | 1,7 MB |
| aplikacja / dane po imporcie | 17,1 / 144 MB | | 1,9 / 149 MB |

Obie aplikacje trzymają częstotliwość ekranu; aplikacja natywna ma równiejsze klatki, szybszy import i start, i zużywa kilka razy mniej pamięci i CPU. WebView ma 10 razy mniejszy plik APK, bo grafikę i dźwięk daje system. OpenGL ES na emulatorze jest wolny przez translator emulatora (dlatego zmierzony tylko tam).
