package com.mvv.proxy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Задержка до сервера: время установки TCP-соединения (без учёта DNS). */
final class Pinger {
    private Pinger() {}

    static final int FAIL = -1;

    static int tcp(String host, int port, int timeoutMs) {
        InetAddress addr;
        try {
            addr = InetAddress.getByName(host);
        } catch (IOException e) {
            return FAIL;
        }
        Socket s = new Socket();
        try {
            long t0 = System.nanoTime();
            s.connect(new InetSocketAddress(addr, port), timeoutMs);
            return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
        } catch (IOException e) {
            return FAIL;
        } finally {
            try { s.close(); } catch (IOException ignored) { /* закрыт */ }
        }
    }
}
