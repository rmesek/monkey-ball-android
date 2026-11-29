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
| 2026-11-29 | Nakładka klatek mieści się na ekranie telefonu; poprawka strzałek w menu (silnik 1.1.2) |
| 2026-11-29 | Pomiary obu aplikacji na telefonie (Samsung Galaxy S23) i na emulatorze |
| 2026-11-30 | WebView bez obejść: wybrany plik trafia do strony bez kopii |

## Porównanie

Wydanie 1.0.0: aplikacja natywna `versionCode` 7, aplikacja WebView `versionCode` 6 (import) i 3 (pozostałe pomiary; kod strony i gry ten sam). Silnik `monkey-ball-rs` 1.1.2. Mediana z 3 pomiarów, etap Beginner 1, kulka stoi, odczyt po 30 s. Zakresy i metoda: PROGRESS.md, kroki 29–31.

**Telefon:** Samsung Galaxy S23, Adreno 740, ekran 120 Hz.

| | natywna (Vulkan) | WebView (WebGPU) |
|---|---|---|
| import obrazu płyty | 0,9 s | 104,3 s (1 pomiar) |
| FPS | 119,5 | 119,3 |
| klatka p99 / najgorsza | 10,5 / 17,0 ms | 9,0 / 39,1 ms |
| rozdzielczość rysowania | 1080 x 2340 | 720 x 1560 |
| pamięć (PSS aplikacji, bez renderera WebView) | 355 MB | 228 MB |

**Emulator:** Pixel_9 (Android 17, x86_64, 4 rdzenie, 2 GB RAM, 1080 x 2424, 60 Hz), emulator 37.3.10.0, Android System WebView 156.0.8078.47; komputer AMD Ryzen 9 7900X, 32 GB RAM, NVIDIA GeForce RTX 4080, Windows 11.

| | natywna, Vulkan | natywna, OpenGL ES | WebView (WebGL2) |
|---|---|---|---|
| import obrazu płyty | 1,0 s | | 56,9 s |
| start do menu | 0,66 s | | 1,25 s |
| FPS | 60,0 | 52,0 | 59,9 |
| klatka p99 / najgorsza | 19,0 / 21,6 ms | 26,3 / 27,5 ms | 22,4 / 35,6 ms |
| rozdzielczość rysowania | 1080 x 2424 | 1080 x 2424 | 822 x 1845 |
| pamięć (TOTAL PSS, z rendererem WebView) | 62,5 MB | 57,6 MB | 263,3 MB |
| CPU (procent jednego rdzenia) | 16 % | 96 % | 83 % |
| plik APK | 16,4 MB | | 1,7 MB |
| aplikacja / dane po imporcie | 17,1 / 144 MB | | 1,9 / 149 MB |
