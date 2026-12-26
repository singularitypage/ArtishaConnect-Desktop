package com.artisha.connect;

import javax.swing.SwingUtilities;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Keeps one Artisha Connect UI process per desktop session. A second shortcut launch connects to
 * the loopback control socket, asks the existing window to restore/focus itself, and exits before
 * creating another JFrame, tray icon or engine instance.
 */
public final class SingleInstance {
    private static final int PORT = 48731;
    private static final Object LOCK = new Object();
    private static ServerSocket server;
    private static volatile Runnable restoreAction;

    private SingleInstance() {}

    /** Returns true only when an existing Artisha Connect instance acknowledged the request. */
    public static boolean notifyExisting() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 400);
            socket.setSoTimeout(1200);
            Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
            out.write("SHOW\n"); out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            return "ARTISHA".equals(in.readLine());
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Checks whether a primary instance already owns the loopback control socket without showing its window. */
    public static boolean exists() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 400);
            return true;
        } catch (Exception ignored) { return false; }
    }

    /** Binds the singleton socket and installs the callback that restores the existing window. */
    public static boolean becomePrimary(Runnable restore) {
        synchronized (LOCK) {
            if (server != null && !server.isClosed()) { restoreAction = restore; return true; }
            try {
                ServerSocket candidate = new ServerSocket();
                candidate.setReuseAddress(false);
                candidate.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 8);
                server = candidate;
                restoreAction = restore;
            } catch (Exception e) {
                notifyExisting();
                return false;
            }
        }
        Thread listener = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(1200);
                    BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                    if ("SHOW".equals(in.readLine())) {
                        out.write("ARTISHA\n"); out.flush();
                        Runnable action = restoreAction;
                        if (action != null) SwingUtilities.invokeLater(action);
                    }
                } catch (Exception e) {
                    if (server.isClosed()) break;
                }
            }
        }, "artisha-single-instance");
        listener.setDaemon(true);
        listener.start();
        return true;
    }

    public static void close() {
        try { if (server != null) server.close(); } catch (Exception ignored) {}
    }
}
