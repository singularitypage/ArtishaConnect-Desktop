Artisha Connect 1.1.0-beta для Linux x64

Запуск: ./"Artisha Connect/bin/Artisha Connect"
(или дважды щёлкните по этому файлу в файловом менеджере)

Для TUN-режима запуск от root: sudo "./Artisha Connect/bin/Artisha Connect"
Системный прокси настраивается автоматически в GNOME и KDE; в других окружениях используйте локальный HTTP/SOCKS5 127.0.0.1:2080.
Автозапуск: Ещё → Система → Автозапуск с Linux.

Требования: Linux x86_64, glibc >= 2.14. Встроены Java 17 runtime, ArtishaCore 1.0.0 (libartisha_core.so) и sing-box 1.14.10 (musl).
AppImage требует libfuse2; если её нет: APPIMAGE_EXTRACT_AND_RUN=1 ./ArtishaConnect-Linux-1.1.0-beta-x86_64.AppImage

Исходники и сборка: https://github.com/singularitypage/ArtishaConnect-Desktop
