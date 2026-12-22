# Artisha Connect · Rust core 0.3.0 (экспериментально)

Rust-ядро входит в APK и используется при наличии `libartisha_core.so`. При любой ошибке загрузки/вызова Kotlin-реализация остаётся fallback; на JVM/Robolectric (где `.so` недоступна) тесты идут по Kotlin-ветке. В версии **1.8.0-experimental** (versionCode 15) ядро остаётся экспериментальным и показывает предупреждение при первом запуске.

## Что перенесено в Rust

- `models.rs` — `Profile`, `Subscription`, `AppSettings` (включая `auto_select_server`, `kill_switch`, `show_memory_usage`), режимы и вычисляемые подписи.
- `subscription.rs` — разбор sing-box JSON/S-UI, base64-бандлов, share-ссылок VLESS/VMess/Trojan/Hysteria2/TUIC/Shadowsocks/AnyTLS; стабильные ID; чистка тегов, TLS/Reality, транспорты.
- `config.rs` — сборка sing-box-конфига: TUN, DNS, selector/urltest, smart/global, rule-set; **с 0.3.0** — `autoSelectServer` (`selector.default=auto`, `interval=3m`), WireGuard-endpoint’ы в отдельном массиве `endpoints`, полный набор настроек. Kotlin-обходы для авто-выбора/endpoints удалены.
- `xray.rs` — Xray JSON outbounds (`protocol` + `settings` + `streamSettings`) для VLESS/VMess/Trojan/Shadowsocks/SOCKS/HTTP: TLS/Reality, uTLS, ws/grpc/http/httpupgrade.
- `wireguard.rs` — wg-quick `.conf` (`[Interface]` + `[Peer]`), несколько peer’ов, IPv6, MTU, PresharedKey, keepalive.
- `updates.rs` — валидация `latest.json` (`versionName`, `versionCode`, HTTPS-url, SHA-256, размеры, notes до 4000), разбор `Subscription-Userinfo`/`Profile-Update-Interval`, редакция логов/URL.
- `formatters.rs` — `format_timer`, `format_bytes`, `format_speed`, маскирование URL, чистка имени, SHA-256 строк.

## JNI-мост (7 методов)

`com.artisha.vpn.rust.RustCore` → `libartisha_core`:

- `nativeVersion()` → `artisha-core-rs 0.3.0 (experimental)`;
- `nativeParseText(input, sourceId)` → JSON `{ok:true, profiles:[...]}` (sing-box JSON, Xray JSON, WireGuard .conf, share-ссылки, base64);
- `nativeBuildConfig(selectedId, profilesJson, settingsJson, ruleDir)` → JSON `{ok:true, config}`;
- `nativeParseUpdateManifest(json)` → `{ok:true, manifest:{...}}` либо `{ok:false, error}`;
- `nativeParseRemoteMetadata(userinfo, updateInterval)` → JSON метаданных квоты;
- `nativeRedactLog(message)` → строка с `••••`;
- `nativeSha256File(path)` → hex SHA-256 файла (потоково) либо пустая строка при I/O-ошибке.

Kotlin-вызовы идут через `core/RustBridge.kt`; JNI-исключения и ошибки Rust возвращают `null`, после чего работает прежний Kotlin-код. `RustBridge` теперь также используется в `UpdateManifestParser`, `UpdateHashes`, `SubscriptionParser.parseRemoteMetadata` и `VpnRuntime.redact`.

## Проверки

```text
cargo test --workspace
19 passed; 0 failed   (12 parity.rs + 7 extended.rs)
```

- `tests/parity.rs` — 12 тестов паритета с Kotlin: S-UI-подписка, 7 профилей, категории QUIC/Reality/TLS, стабильные ID, share-ссылки, base64, smart/global-конфиги, форматтеры и маскирование URL.
- `tests/extended.rs` — 7 тестов: auto-select (`default=auto`, `interval=3m`), WireGuard в `endpoints`, Xray VLESS Reality+WS, WireGuard `.conf`, манифест обновлений, метаданные подписок, редакция секретов и URL.
- `scripts/jni-host-probe.ps1` — проверен на JDK 17: `JNI_PROBE_OK`, в том числе auto-select в nativeBuildConfig, манифест, метаданные, редакция и SHA-256 файла.
- Сборка Android `.so`: `scripts/build-android.ps1`, NDK 28, три ABI; библиотеки скопированы в `app/src/main/jniLibs/` (arm64 666 664 Б, armv7 463 880 Б, x86_64 759 888 Б).
- На реальном Android-устройстве JNI и откат по OTA не проверялись — устройства нет. JNI проверен на хостовой JVM, Kotlin-ветка — Robolectric/JUnit.

## Что осталось в Kotlin (сознательно, в этой экспериментальной версии)

- Clash/Mihomo YAML и Clash JSON `proxies` — сложный конвертер (~400 строк) с SnakeYAML; отложен из-за объёма и риска паритета.
- Дополнительные share-схемы `hysteria://`, SOCKS, SSH, HTTP/HTTPS-прокси.
- `ServerLocations` (таблица стран/городов) и сетевой `fetch` подписок (HTTPS/gzip/redirects).
- JSON-кодеки `AppRepository` для SharedPreferences.
- Compose-UI, `VpnService`, уведомления, Quick Settings, камера/QR, установка APK.

## Сборка

```powershell
$env:PATH = "$HOME\.cargo\bin;<путь к winlibs>\mingw64\bin;$env:PATH"
cd rust
cargo test --workspace
.\scripts\build-android.ps1
.\scripts\jni-host-probe.ps1
```

Хостовая сборка использует MinGW-w64 (UCRT POSIX) на Windows; Android-таргеты: `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`; NDK 28.0.13004108, API 24.
