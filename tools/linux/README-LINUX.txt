Artisha Connect Desktop для Linux x64

Запуск: ./"Artisha Connect/bin/Artisha Connect"
(или один раз щёлкните по AppImage / распакуйте tar.gz)

Для TUN-режима запуск от root: sudo "./Artisha Connect/bin/Artisha Connect"
Системный прокси настраивается автоматически в GNOME и KDE; в других окружениях используйте локальный HTTP/SOCKS5 127.0.0.1:2080.
Автозапуск: Ещё → Система → Автозапуск с Linux.

Стекло и прозрачность:
- «Эксперим. настройки → Полупрозрачное стекло» включает прозрачное окно и размытый фон.
- В KDE Plasma (KWin, X11 или XWayland) фон за окном размывается системно.
- В GNOME/Mutter и других композиторах без поддержки blur-подсказки окно остаётся прозрачным, но без системного размытия — это ограничение композитора.
- Своя картинка фона размывается внутри приложения на любом Linux-композиторе; её можно выбрать файлом, перетащить или вставить из буфера (Ctrl+V).
- История версий и правила сайтов доступны так же, как в Windows-версии.

Требования: Linux x86_64, glibc >= 2.14, libX11.so.6. Встроены Java 17 runtime, ArtishaCore 1.0.0 (libartisha_core.so) и sing-box 1.14.10 (musl).
AppImage требует libfuse2; если её нет: APPIMAGE_EXTRACT_AND_RUN=1 ./ArtishaConnect-Linux-*-x86_64.AppImage

Исходники и сборка: https://github.com/singularitypage/ArtishaConnect-Desktop
