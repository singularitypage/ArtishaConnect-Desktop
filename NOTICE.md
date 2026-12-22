# Сторонние компоненты Artisha Connect

Artisha Connect — самостоятельный Android-клиент. Он не является форком Hiddify и не использует его код или товарные знаки.

## Ядро VPN

- **sing-box / libbox v1.14.10** — © SagerNet contributors, лицензия **GNU GPL v3.0 or later**.
  - Исходный код: <https://github.com/SagerNet/sing-box/tree/v1.14.10>
  - Точная копия исходников: [`upstream/sing-box-1.14.10.tar.gz`](upstream/sing-box-1.14.10.tar.gz), commit `b6687472371b340a3eb800beeba34d899c5df659`.
  - AAR собран из официального исходника v1.14.10 с помощью `cmd/internal/build_libbox` (gomobile v0.1.13, Go 1.27.4, Android NDK 28.0.13004108) для ABI `arm64-v8a`, `armeabi-v7a`, `x86_64`; три официальных AAR объединены в один universal AAR без изменения `classes.jar` и `.so`.
  - SHA-256 universal AAR: `ecc25db885ca435b74502fc9a3484c9a7edffdbad9cf25e3ee193ef9b9d4def4`.
  - Текст лицензии ядра: [`app/src/main/assets/licenses/sing-box-LICENSE.txt`](app/src/main/assets/licenses/sing-box-LICENSE.txt).

## Маршрутизация

- **SagerNet rule-set** — скомпилированные наборы правил:
  - `geosite-category-ru.srs` (сохранён как `geosite-ru.srs`) — <https://github.com/SagerNet/sing-geosite>
  - `geosite-category-ads-all.srs` (сохранён как `geosite-ads.srs`) — <https://github.com/SagerNet/sing-geosite>
  - `geoip-ru.srs` — <https://github.com/SagerNet/sing-geoip>
  - Репозитории SagerNet распространяются под GPL-3.0; списки собраны из открытых источников, включая AdGuard.

## Интерфейс

- **Jetpack Compose / Material 3 / AndroidX** — © The Android Open Source Project, лицензия **Apache 2.0**.
- **CameraX 1.4.2** (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`) — © The Android Open Source Project, лицензия **Apache 2.0**; используется для предпросмотра камеры в QR-сканере.
- **ML Kit Barcode Scanning 17.3.0** — © Google LLC; офлайн-распознавание QR-кодов на устройстве, поставляется как `com.google.mlkit:barcode-scanning`, используется по условиям Google ML Kit / Google APIs Terms of Service (<https://developers.google.com/ml-kit/terms>). Изображение камеры не отправляется в сеть.
- **Kotlin и kotlinx.coroutines** — © JetBrains s.r.o., лицензия **Apache 2.0**.
- **SnakeYAML 2.2** — © SnakeYAML contributors, лицензия **Apache 2.0**; используется для чтения Clash/Mihomo YAML при импорте конфигураций. Исходники: <https://bitbucket.org/snakeyaml/snakeyaml>.
- **Флаги стран** — PNG-изображения с [flagcdn.com](https://flagcdn.com/) (проект Flagpedia), общественное достояние; поставляются локально в `res/drawable-nodpi/flag_*.png`.
- **Material Icons Extended** — © Google, лицензия **Apache 2.0**.
- **Шрифт Manrope** — © The Manrope Project Authors, лицензия **SIL Open Font License 1.1**; статические начертания 400–800 получены из вариативного шрифта Google Fonts.

## Тестовые зависимости (не входят в APK)

- JUnit 4 (EPL 1.0), Robolectric (Apache 2.0), Roborazzi (Apache 2.0), org.json (JSON License / BSD-style).

Artisha Connect в целом распространяется по лицензии **GNU GPL v3.0**; полный текст — в [`LICENSE`](LICENSE).
