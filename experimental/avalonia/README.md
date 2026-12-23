# Artisha Connect Lab — 2.0.0-experimental (Avalonia)

Экспериментальная UI-сборка ПК-клиента на **Avalonia 11.3 / .NET 8 / C#**. Она не заменяет стабильную Java Swing-версию: данные копируются в отдельную папку, используются отдельные порты **2081** (mixed) и **19100** (Clash API), поэтому можно держать обе сборки рядом.

## Что уже работает

- Загрузка подписок и профилей из копии `desktop-data.json` стабильного клиента (оригинал не изменяется).
- Импорт HTTPS-подписок и конфигов (VLESS, VMess, Trojan, Hysteria2, TUIC, WireGuard, sing-box JSON) через Rust artisha-core 0.3.0 и новый C-ABI мост `artisha_ffi.dll`.
- Сборка sing-box-конфига Rust-ядром, пост-обработка в C# (mixed inbound, Clash API, packet_encoding, process rules, TUN IPv4/Mtu).
- Реальное подключение через sing-box 1.14.10: системный прокси Windows или TUN (Wintun, нужен запуск от администратора).
- Таргетные порты 2081/19100 — можно запускать одновременно со стабильным клиентом (2080/19099).
- Главная со статусом, таймером и трафиком через Clash API; выбор профиля; импорт; защита (routing/ads/auto); журнал; настройки читаются из данных стабильного клиента.
- Тёмный интерфейс, кастомная строка заголовка, навигация, страница «О сборке» с технологическим стеком.
- CLI: `--self-test` (Rust FFI + sing-box check PROXY/TUN), `--smoke-connect` (живой запуск), `--render <dir> --demo` (скриншоты).
- `ARTISHA_LAB_DATA` — необязательный путь к папке данных для тестов; `ARTISHA_LAB_SKIP_PROXY=1` — только для QA в песочнице.

## Ограничения experimental

- Пока это прототип и **не** полная замена 1.0.x: нет трея, автообновления, управления процессами, UAC-перезапуска, полного набора настроек.
- Это отдельная сборка; она не публикуется в стабильный OTA-канал `latest.json`.
- TUN-режим в новой оболочке подготовлен по той же схеме, что в Java-версии, но для него нужны права администратора.

## Сборка

```powershell
# 1) Rust C-ABI мост (нужен cargo)
cargo build --manifest-path native/Cargo.toml --release --offline

# 2) Avalonia app (нужен .NET 8 SDK)
dotnet build ArtishaConnectLab.csproj -c Release
dotnet run --project ArtishaConnectLab.csproj -- --self-test
```

Версия: **2.0.0-experimental** · UI: Avalonia 11.3.24 · .NET 8 · C# 12 · Core: artisha-core 0.3.0 · sing-box 1.14.10.
