package com.artisha.connect;

import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;

/**
 * End-to-end health probe for a freshly started connection. "sing-box started" is not enough:
 * a competing TUN can make every real request time out even though the local Clash API and the
 * TUN inbound are up. We only show CONNECTED after this probe actually gets an HTTP 204.
 */
final class ConnectionProbe {
    private ConnectionProbe() {}

    static final String URL = "http://cp.cloudflare.com/generate_204";

    static boolean isSuccess(int status) {
        return status == 204;
    }

    static boolean check(boolean tun, int mixedPort, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(URL);
            Proxy proxy = tun ? Proxy.NO_PROXY : new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", mixedPort));
            connection = (HttpURLConnection) url.openConnection(proxy);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(Math.max(300, Math.min(1500, timeoutMs)));
            connection.setReadTimeout(Math.max(500, timeoutMs));
            connection.setRequestProperty("Connection", "close");
            connection.setRequestProperty("Cache-Control", "no-cache");
            return isSuccess(connection.getResponseCode());
        } catch (Exception ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static String timeoutMessage(boolean tun) {
        return tun
                ? "TUN-интерфейс поднялся, но проверка интернета не прошла: пакеты не доходят до сервера. Возможен конфликт с другим VPN/TUN-адаптером — полностью закройте его и повторите подключение."
                : "Локальный прокси не пропускает трафик: проверка интернета не прошла. Проверьте выбранный сервер и подключение.";
    }
}
