package com.artisha.connect;

import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end health probe for a freshly started connection. "sing-box started" is not enough:
 * a competing TUN or a dead outbound can make every real request time out. We only show CONNECTED
 * after this probe actually gets an HTTP 204.
 *
 * Every attempt has a hard wall-clock bound: connect/read timeouts alone do not bound DNS
 * resolution in HttpURLConnection, so the request runs on a daemon worker and the caller only
 * waits for the remaining health budget. A stuck DNS lookup can never keep CONNECTING for
 * tens of seconds.
 */
final class ConnectionProbe {
    private ConnectionProbe() {}

    static final String URL = "http://cp.cloudflare.com/generate_204";
    static final int TOTAL_BUDGET_MS = 3000;

    static final class Result {
        final boolean success;
        final int status;
        final String failure;
        final long elapsedMs;

        Result(boolean success, int status, String failure, long elapsedMs) {
            this.success = success;
            this.status = status;
            this.failure = failure == null ? "" : failure;
            this.elapsedMs = elapsedMs;
        }

        String detail() {
            if (success) return "HTTP " + status + " за " + elapsedMs + " мс";
            if (!failure.isEmpty()) return failure + " (" + elapsedMs + " мс)";
            return (status > 0 ? "HTTP " + status : "нет ответа") + " (" + elapsedMs + " мс)";
        }
    }

    static boolean isSuccess(int status) {
        return status == 204;
    }

    /** Bounded probe; never returns later than timeoutMs (apart from scheduler jitter). */
    static Result probe(boolean tun, int mixedPort, int timeoutMs) {
        long startedNanos = System.nanoTime();
        int budget = Math.max(1, timeoutMs);
        AtomicReference<Result> outcome = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(URL);
                Proxy proxy = tun ? Proxy.NO_PROXY : new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", mixedPort));
                connection = (HttpURLConnection) url.openConnection(proxy);
                connection.setInstanceFollowRedirects(false);
                int connect = Math.max(200, Math.min(700, budget / 2));
                connection.setConnectTimeout(connect);
                connection.setReadTimeout(Math.max(200, budget - connect));
                connection.setRequestProperty("Connection", "close");
                connection.setRequestProperty("Cache-Control", "no-cache");
                int status = connection.getResponseCode();
                long elapsed = (System.nanoTime() - startedNanos) / 1_000_000L;
                outcome.set(new Result(isSuccess(status), status, status == 204 ? "" : "HTTP " + status, elapsed));
            } catch (Throwable ex) {
                long elapsed = (System.nanoTime() - startedNanos) / 1_000_000L;
                String name = ex.getClass().getSimpleName();
                String text = ex.getMessage();
                String failure = text == null || text.isEmpty() ? name : name + ": " + text;
                if (failure.length() > 240) failure = failure.substring(0, 240);
                outcome.set(new Result(false, 0, failure, elapsed));
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "artisha-health-probe");
        worker.setDaemon(true);
        worker.start();
        try {
            worker.join(budget);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            long elapsed = (System.nanoTime() - startedNanos) / 1_000_000L;
            return new Result(false, 0, "проверка прервана", elapsed);
        }
        Result result = outcome.get();
        if (result == null || worker.isAlive()) {
            long elapsed = (System.nanoTime() - startedNanos) / 1_000_000L;
            return new Result(false, 0, "нет ответа за " + budget + " мс", elapsed);
        }
        return result;
    }

    static boolean check(boolean tun, int mixedPort, int timeoutMs) {
        return probe(tun, mixedPort, timeoutMs).success;
    }

    static String timeoutMessage(boolean tun) {
        return tun
                ? "TUN-интерфейс поднялся, но проверка интернета не прошла: ответа нет за " + (TOTAL_BUDGET_MS / 1000) + " с. Возможен конфликт с другим VPN/TUN-адаптером — полностью закройте его и повторите подключение."
                : "Локальный прокси не пропускает трафик: проверка интернета не прошла. Проверьте выбранный сервер и подключение.";
    }

    static String timeoutMessage(boolean tun, String detail) {
        String base = timeoutMessage(tun);
        if (detail == null || detail.isBlank()) return base;
        return base + " Последняя попытка: " + detail + ".";
    }
}
