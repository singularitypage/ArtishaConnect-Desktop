Artisha Connect Desktop для Linux x64

Установка:
- Debian/Ubuntu: sudo apt install ./artisha-connect_<версия>-1_amd64.deb
  (или sudo dpkg -i ..., затем sudo apt-get -f install при нехватке зависимостей).
- AppImage: chmod +x ArtishaConnect-Linux-<версия>-x86_64.AppImage и запустить.
  Если нет FUSE 2: APPIMAGE_EXTRACT_AND_RUN=1 ./ArtishaConnect-Linux-<версия>-x86_64.AppImage
- tar.gz: ./"Artisha Connect/bin/Artisha Connect"
- После установки из deb команда artisha-connect доступна в PATH,
  приложение есть в меню «Сеть».

Для TUN-режима запуск от root: sudo artisha-connect (или sudo "./Artisha Connect/bin/Artisha Connect").
Системный прокси настраивается автоматически в GNOME и KDE; в других окружениях используйте
локальный HTTP/SOCKS5 127.0.0.1:2080.
Автозапуск: Ещё → Система → Автозапуск с Linux.

Стекло и прозрачность:
- «Эксперим. настройки → Полупрозрачное стекло» включает полупрозрачное окно; панели становятся
  полупрозрачными.
- На Linux главное окно всегда создаётся непрозрачным (обычный depth 24). Это лечит пропадающие
  пустые кадры X11/XWayland, из-за которых окно целиком «мигало» рабочим столом. В обычном
  режиме внешний вид не меняется.
- Без выбранной картинки стекло использует равномерную прозрачность всего окна
  (_NET_WM_WINDOW_OPACITY); системного размытия фона в GNOME/Mutter нет.
- С выбранной картинкой она размывается внутри приложения и рисуется в непрозрачном окне;
  картинку можно выбрать файлом, перетащить в окно или вставить из буфера (Ctrl+V).
- KDE Plasma (KWin) может вернуть прежнее per-pixel ARGB-стекло с системным размытием:
  ARTISHA_ALLOW_PERPIXEL_GLASS=1 artisha-connect
  Это явный opt-in: на композиторах, где ARGB-окно Swing работает нестабильно, снова возможны
  пустые кадры.

Требования: Linux x86_64, glibc >= 2.14, libX11.so.6. Встроены Java 17 runtime,
ArtishaCore 1.0.0 (libartisha_core.so) и sing-box 1.14.10 (musl).
Пакет .deb дополнительно зависит от libasound2, libX11/libXext/libXi/libXrender/libXtst,
xdg-utils; рекомендует GTK 3, pkexec (polkit) или sudo.

Исходники и сборка: https://github.com/singularitypage/ArtishaConnect-Desktop
