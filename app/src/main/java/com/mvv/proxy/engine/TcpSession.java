package com.mvv.proxy.engine;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Одно TCP-соединение приложения. Движок сам играет роль «сервера» для приложения (рукопожатие,
 * подтверждения, окно), а данные пересылает во внешний сокет: к прокси или напрямую.
 */
final class TcpSession {
    private static final int SYN_RCVD = 0, ESTAB = 1, CLOSED = 2;
    private static final int MAX_MSS = 1400, RCV_WND = 65535;
    private static final byte[] FIN_MARK = new byte[0];
    private static final byte[] ABORT_MARK = new byte[0];
    private static final SecureRandom RANDOM = new SecureRandom();

    final long key;
    final String domain;          // не null — идём через прокси по имени
    final boolean viaProxy;
    final int dstIp, dstPort;

    private final TunEngine eng;
    private final int cIp, cPort;
    private int rcvNxt, sndNxt, sndUna, isn, mss;
    private int wnd = RCV_WND;
    private int state = SYN_RCVD;
    private boolean clientFin, finSent, finAcked;
    private int lastAdv = RCV_WND;
    private volatile long lastActive = System.currentTimeMillis();
    private Socket remote;
    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
    private final AtomicInteger queued = new AtomicInteger();

    TcpSession(TunEngine eng, long key, int cIp, int cPort, int dstIp, int dstPort,
               String domain, boolean viaProxy, int clientIsn, int clientMss) {
        this.eng = eng;
        this.key = key;
        this.cIp = cIp;
        this.cPort = cPort;
        this.dstIp = dstIp;
        this.dstPort = dstPort;
        this.domain = domain;
        this.viaProxy = viaProxy;
        this.rcvNxt = clientIsn + 1;
        this.isn = RANDOM.nextInt();
        this.sndNxt = isn + 1;
        this.sndUna = isn;
        this.mss = Math.min(MAX_MSS, clientMss > 0 ? clientMss : 536);
    }

    String describe() { return (domain != null ? domain : Net.ipString(dstIp)) + ":" + dstPort + (viaProxy ? " (прокси)" : " (напрямую)"); }

    long lastActive() { return lastActive; }

    void start() {
        synchronized (this) { sendSynAck(); }
        eng.execute(this::work);
    }

    private int adv() {
        int a = Math.max(0, RCV_WND - queued.get());
        lastAdv = a;
        return a;
    }

    private void sendSynAck() {
        eng.write(Net.tcp(dstIp, cIp, dstPort, cPort, isn, rcvNxt, Net.SYN | Net.ACK, RCV_WND, null, 0, 0, true, MAX_MSS));
    }

    private void sendAck() {
        eng.write(Net.tcp(dstIp, cIp, dstPort, cPort, sndNxt, rcvNxt, Net.ACK, adv(), null, 0, 0, false, 0));
    }

    /** Пакет от приложения. Вызывается из потока чтения туннеля, поэтому ничего не блокирует. */
    synchronized void onPacket(int flags, int seq, int ack, int win, byte[] b, int off, int len) {
        if (state == CLOSED) return;
        lastActive = System.currentTimeMillis();
        if ((flags & Net.RST) != 0) { closeNow(); return; }

        if (state == SYN_RCVD) {
            if ((flags & Net.SYN) != 0) { sendSynAck(); return; }          // повтор SYN
            if ((flags & Net.ACK) != 0 && ack == sndNxt) { state = ESTAB; sndUna = ack; notifyAll(); }
            else return;
        }

        if ((flags & Net.ACK) != 0) {
            if (Net.gt(ack, sndUna) && !Net.gt(ack, sndNxt)) sndUna = ack;
            wnd = win;
            if (finSent && ack == sndNxt) finAcked = true;
            notifyAll();
        }

        if (len > 0) {
            int skip = rcvNxt - seq;
            if (skip >= 0 && skip < len && !clientFin) {
                int n = len - skip;
                queue.add(Arrays.copyOfRange(b, off + skip, off + len));
                queued.addAndGet(n);
                rcvNxt += n;
            }
            sendAck();     // подтверждаем и новые, и повторные, и пришедшие не по порядку данные
        } else if ((flags & (Net.SYN | Net.FIN)) == 0 && (flags & Net.ACK) != 0 && seq == rcvNxt - 1) {
            sendAck();     // keep-alive от приложения
        }

        if ((flags & Net.FIN) != 0 && !clientFin && seq + len == rcvNxt) {
            rcvNxt++;
            clientFin = true;
            queue.add(FIN_MARK);
            sendAck();
        }
        if (clientFin && finSent && finAcked) closeNow();
    }

    /* ───────── поток: подключение и отправка данных наружу ───────── */

    private void work() {
        Socket s;
        try {
            s = eng.openRemote(this);
        } catch (Throwable e) {
            eng.log("не удалось подключиться: " + describe() + ": " + e.getMessage());
            abortWithRst();
            return;
        }
        synchronized (this) {
            if (state == CLOSED) { closeQuietly(s); return; }
            remote = s;
        }
        eng.execute(this::pump);
        try {
            OutputStream os = s.getOutputStream();
            for (;;) {
                byte[] b = queue.take();
                if (b == ABORT_MARK) break;
                if (b == FIN_MARK) {
                    try { s.shutdownOutput(); } catch (Exception ignored) { /* SSL-сокет так не умеет */ }
                    break;
                }
                os.write(b);
                os.flush();
                queued.addAndGet(-b.length);
                windowUpdate();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            abortWithRst();
        }
    }

    private synchronized void windowUpdate() {
        if (state == CLOSED) return;
        if (lastAdv < 8192 && adv() >= 24576) sendAck();
    }

    /* ───────── поток: данные снаружи → приложению ───────── */

    private void pump() {
        byte[] buf = new byte[16384];
        try {
            InputStream is = remote.getInputStream();
            int n;
            while ((n = is.read(buf)) >= 0) {
                if (n > 0 && !sendData(buf, n)) return;
            }
            sendFin();
        } catch (IOException e) {
            abortWithRst();
        }
    }

    private synchronized boolean sendData(byte[] buf, int n) {
        int pos = 0;
        while (pos < n) {
            long waitStart = System.currentTimeMillis();
            while (state != CLOSED && (state == SYN_RCVD || wnd - (sndNxt - sndUna) <= 0)) {
                if (System.currentTimeMillis() - waitStart > 120000) { abortWithRst(); return false; }
                try { wait(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            if (state == CLOSED) return false;
            int room = wnd - (sndNxt - sndUna);
            int seg = Math.min(Math.min(mss, n - pos), room);
            int flags = Net.ACK | (pos + seg == n ? Net.PSH : 0);
            eng.write(Net.tcp(dstIp, cIp, dstPort, cPort, sndNxt, rcvNxt, flags, adv(), buf, pos, seg, false, 0));
            sndNxt += seg;
            pos += seg;
            lastActive = System.currentTimeMillis();
        }
        return true;
    }

    private synchronized void sendFin() {
        long t0 = System.currentTimeMillis();
        while (state == SYN_RCVD && System.currentTimeMillis() - t0 < 5000) {
            try { wait(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
        if (state != ESTAB || finSent) return;
        eng.write(Net.tcp(dstIp, cIp, dstPort, cPort, sndNxt, rcvNxt, Net.FIN | Net.ACK, adv(), null, 0, 0, false, 0));
        sndNxt++;
        finSent = true;
        if (clientFin && finAcked) closeNow();
    }

    /* ───────── закрытие ───────── */

    synchronized void abortWithRst() {
        if (state == CLOSED) return;
        eng.write(Net.tcp(dstIp, cIp, dstPort, cPort, sndNxt, rcvNxt, Net.RST | Net.ACK, 0, null, 0, 0, false, 0));
        closeNow();
    }

    synchronized void closeNow() {
        if (state == CLOSED) return;
        state = CLOSED;
        queue.offer(ABORT_MARK);
        if (remote != null) closeQuietly(remote);
        eng.remove(key, this);
        notifyAll();
    }

    private static void closeQuietly(Socket s) {
        try { s.close(); } catch (IOException ignored) { /* уже закрыт */ }
    }
}
