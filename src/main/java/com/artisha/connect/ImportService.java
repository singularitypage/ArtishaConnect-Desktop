package com.artisha.connect;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Imports local text or a remote subscription via the Rust parser. */
public final class ImportService {
    private ImportService() {}

    public static final class Downloaded {
        public final String text;
        public final String userinfo;
        public final String updateInterval;
        public Downloaded(String text, String userinfo, String updateInterval) {
            this.text = text; this.userinfo = userinfo; this.updateInterval = updateInterval;
        }
    }

    public static Models.Subscription importInput(String rawInput, String customTitle) throws Exception {
        String input = rawInput == null ? "" : rawInput.trim();
        if (input.isEmpty()) throw new IllegalArgumentException("Вставьте ссылку на подписку, конфиг или выберите файл");
        boolean remote = input.regionMatches(true, 0, "https://", 0, 8) || input.regionMatches(true, 0, "http://", 0, 7);
        if (remote && input.regionMatches(true, 0, "http://", 0, 7)) {
            throw new IllegalArgumentException("Подписка должна начинаться с https:// — она содержит секретный ключ");
        }
        String title = customTitle == null ? "" : customTitle.trim();
        Models.Subscription sub = new Models.Subscription();
        if (remote) {
            Downloaded d = download(input);
            sub.id = "sub-" + CoreService.sha256Hex(input).substring(0, 12);
            sub.url = input;
            sub.local = false;
            sub.title = title.isEmpty() ? CoreService.suggestTitle(input) : title;
            sub.profiles = CoreService.parseText(d.text, sub.id);
            Models.RemoteMeta meta = CoreService.parseRemoteMetadata(d.userinfo, d.updateInterval);
            sub.usedBytes = meta.usedBytes; sub.totalBytes = meta.totalBytes; sub.expiresAt = meta.expiresAt;
            sub.updateIntervalHours = meta.updateIntervalHours;
        } else {
            sub.id = "local-" + CoreService.sha256Hex(input).substring(0, 12);
            sub.url = null; sub.local = true;
            sub.title = title.isEmpty() ? "Мой профиль" : title;
            sub.profiles = CoreService.parseText(input, sub.id);
            sub.updateIntervalHours = 0;
        }
        sub.updatedAt = System.currentTimeMillis();
        return sub;
    }

    public static Downloaded download(String url) throws Exception {
        // Providers often sniff User-Agent and either deny generic clients or return different
        // payloads (Happ/Incy, v2rayNG, Clash). Try the app UA first, then retry only on an
        // access-style response with common subscription clients. This is what makes a link
        // like an external Happ subscription return data instead of HTTP 403.
        String[] agents = {
            "ArtishaConnectPC/1.0.0 (sing-box 1.14.10)",
            "Happ",
            "v2rayNG/1.9.30",
            "Clash/1.18.0"
        };
        int lastCode = 0;
        for (String agent : agents) {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            try {
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestMethod("GET");
                connection.setRequestProperty("User-Agent", agent);
                connection.setRequestProperty("Accept", "application/json, application/yaml, text/yaml, text/plain, */*");
                connection.setRequestProperty("Cache-Control", "no-cache");
                int code = connection.getResponseCode();
                if (code >= 200 && code < 300) {
                    if (connection.getURL().getProtocol().equalsIgnoreCase("http")) throw new IllegalArgumentException("Подписка перенаправлена на незащищённый HTTP");
                    byte[] bytes = readLimited(connection.getInputStream(), 5 * 1024 * 1024);
                    if (bytes.length >= 2 && (bytes[0] & 0xff) == 0x1f && (bytes[1] & 0xff) == 0x8b) {
                        bytes = readLimited(new GZIPInputStream(new java.io.ByteArrayInputStream(bytes)), 5 * 1024 * 1024);
                    }
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    String userinfo = connection.getHeaderField("Subscription-Userinfo");
                    String interval = connection.getHeaderField("Profile-Update-Interval");
                    return new Downloaded(text, userinfo == null ? "" : userinfo, interval == null ? "" : interval);
                }
                lastCode = code;
                if (code != 403 && code != 406 && code != 451) {
                    throw new IllegalArgumentException("Сервер подписки ответил HTTP " + code);
                }
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalArgumentException("Не удалось загрузить подписку: " + (e.getMessage() == null ? "ошибка сети" : e.getMessage()));
            } finally {
                connection.disconnect();
            }
        }
        throw new IllegalArgumentException("Сервер подписки ответил HTTP " + lastCode +
            ". Это может быть защита провайдера по адресу, стране или User-Agent. Подключите рабочий VPN и повторите импорт, либо вставьте содержимое подписки (ссылку или JSON) файлом.");
    }

    private static byte[] readLimited(InputStream input, int max) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int total = 0;
            while (true) {
                int n = in.read(buf);
                if (n < 0) break;
                total += n;
                if (total > max) throw new IllegalArgumentException("Ответ подписки слишком большой (лимит 5 МБ)");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
