package com.mvv.proxy.engine;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Читает IP-пакеты из туннеля телефона и пропускает их по правилам:
 * DNS подменяется, TCP пересылается через прокси или напрямую, остальной UDP (в том числе QUIC)
 * отбрасывается, чтобы приложения перешли на TCP, который можно проксировать. IPv6 не поддерживается.
 */
public final class TunEngine {
    public interface Log { void log(String message); }

    private static final int MAX_SESSIONS = 1200;
    private static final long IDLE_MS = 10L * 60 * 1000;

    private final InputStream in;
    private final OutputStream out;
    private final Protector protector;
    private final Log logger;
    private final Dns.FakeIps fake = new Dns.FakeIps();
    private final ConcurrentHashMap<Long, TcpSession> sessions = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    private final ExecutorService pool;
    private volatile Config config;
    private volatile List<InetAddress> dnsServers;
    private volatile boolean stopped;

    public TunEngine(InputStream in, OutputStream out, Protector protector, Log logger) {
        this.in = in;
        this.out = out;
        this.protector = protector;
        this.logger = logger;
        final AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(null, r, "mvv-net-" + n.incrementAndGet(), 256 * 1024);
                t.setDaemon(true);
                return t;
            }
        });
    }

    public void setConfig(Config c) { this.config = c; }
    public void setDnsServers(List<InetAddress> servers) { this.dnsServers = servers; }
    public int sessionCount() { return sessions.size(); }

    /** Работает, пока не закроют туннель или не вызовут stop(). */
    public void run() {
        byte[] buf = new byte[65536];
        long lastSweep = System.currentTimeMillis();
        try {
            while (!stopped) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n == 0) {
                    try { Thread.sleep(5); } catch (InterruptedException e) { break; }
                    continue;
                }
                try { handle(buf, n); } catch (RuntimeException e) { log("ошибка пакета: " + e); }
                long now = System.currentTimeMillis();
                if (now - lastSweep > 30000) { sweep(now); lastSweep = now; }
            }
        } catch (IOException e) {
            if (!stopped) log("туннель закрыт: " + e.getMessage());
        } finally {
            shutdown();
        }
    }

    public void stop() {
        stopped = true;
        shutdown();
    }

    private void shutdown() {
        stopped = true;
        for (TcpSession s : sessions.values()) s.closeNow();
        pool.shutdownNow();
    }

    private void sweep(long now) {
        for (TcpSession s : sessions.values()) if (now - s.lastActive() > IDLE_MS) s.closeNow();
    }

    /* ───────── пакеты ───────── */

    private void handle(byte[] b, int n) {
        if (((b[0] & 0xf0) >> 4) != 4) return;                 // IPv6 и мусор отбрасываем
        int ihl = (b[0] & 0x0f) * 4;
        if (ihl < 20 || n < ihl) return;
        int total = Net.u16(b, 2);
        if (total > n || total < ihl) return;
        if ((Net.u16(b, 6) & 0x3fff) != 0) return;             // фрагменты не поддерживаются
        int proto = b[9] & 0xff;
        int src = Net.i32(b, 12), dst = Net.i32(b, 16);
        if (proto == 17) handleUdp(b, ihl, total, src, dst);
        else if (proto == 6) handleTcp(b, ihl, total, src, dst);
    }

    private void handleUdp(byte[] b, int ihl, int total, final int src, final int dst) {
        if (total - ihl < 8) return;
        final int sp = Net.u16(b, ihl);
        int dp = Net.u16(b, ihl + 2), ulen = Net.u16(b, ihl + 4);
        if (dp != 53 || ulen < 8 || ihl + ulen > total) return;   // всё, кроме DNS, отбрасываем
        final byte[] payload = Arrays.copyOfRange(b, ihl + 8, ihl + ulen);
        execute(new Runnable() {
            @Override public void run() { dns(src, sp, dst, payload); }
        });
    }

    private void dns(int cIp, int cPort, int sIp, byte[] payload) {
        Config cfg = config;
        Dns.Query q = Dns.parse(payload, 0, payload.length);
        if (q == null) return;
        boolean proxied = cfg != null && cfg.server != null && q.qclass == 1 && Router.proxyForHost(q.name, cfg);
        byte[] reply;
        if (q.qclass == 1 && q.qtype == 28) {
            reply = Dns.reply(q, 0, 60);                          // AAAA: IPv6 не поддерживается
        } else if (proxied) {
            reply = q.qtype == 1 ? Dns.reply(q, fake.forName(q.name), 30) : Dns.reply(q, 0, 30);
        } else {
            reply = Dns.forward(payload, payload.length, dnsServers, protector);
        }
        if (reply != null) write(Net.udp(sIp, cIp, 53, cPort, reply, 0, reply.length));
    }

    private void handleTcp(byte[] b, int ihl, int total, int src, int dst) {
        if (total - ihl < 20) return;
        int sp = Net.u16(b, ihl), dp = Net.u16(b, ihl + 2);
        int seq = Net.i32(b, ihl + 4), ack = Net.i32(b, ihl + 8);
        int thl = ((b[ihl + 12] & 0xf0) >> 4) * 4;
        if (thl < 20 || ihl + thl > total) return;
        int flags = b[ihl + 13] & 0x3f;
        int win = Net.u16(b, ihl + 14);
        int dlen = total - ihl - thl;
        long key = ((dst & 0xffffffffL) << 32) | ((long) dp << 16) | sp;

        TcpSession s = sessions.get(key);
        if (s != null) {
            s.onPacket(flags, seq, ack, win, b, ihl + thl, dlen);
            return;
        }
        if ((flags & Net.SYN) != 0 && (flags & Net.ACK) == 0) {
            newSession(b, ihl, thl, key, src, sp, dst, dp, seq, ack, flags, dlen);
        } else if ((flags & Net.RST) == 0) {
            rstFor(src, sp, dst, dp, flags, seq, ack, dlen);
        }
    }

    private void newSession(byte[] b, int ihl, int thl, long key, int src, int sp, int dst, int dp,
                            int seq, int ack, int flags, int dlen) {
        if (sessions.size() >= MAX_SESSIONS) { rstFor(src, sp, dst, dp, flags, seq, ack, dlen); return; }
        Config cfg = config;
        String domain = fake.nameFor(dst);
        boolean viaProxy;
        if (domain != null) viaProxy = true;
        else if (Dns.isFake(dst)) { rstFor(src, sp, dst, dp, flags, seq, ack, dlen); return; }   // запись о домене уже вытеснена
        else viaProxy = Router.proxyForIp(dst, cfg);
        if (viaProxy && (cfg == null || cfg.server == null)) viaProxy = false;

        int mss = 0;                                           // MSS из опций SYN
        for (int i = ihl + 20; i + 1 < ihl + thl; ) {
            int kind = b[i] & 0xff;
            if (kind == 0) break;
            if (kind == 1) { i++; continue; }
            int len = b[i + 1] & 0xff;
            if (len < 2) break;
            if (kind == 2 && len == 4 && i + 3 < ihl + thl) mss = Net.u16(b, i + 2);
            i += len;
        }
        TcpSession s = new TcpSession(this, key, src, sp, dst, dp, domain, viaProxy, seq, mss);
        sessions.put(key, s);
        s.start();
    }

    private void rstFor(int cIp, int cPort, int sIp, int sPort, int flags, int seq, int ack, int dlen) {
        if ((flags & Net.ACK) != 0) {
            write(Net.tcp(sIp, cIp, sPort, cPort, ack, 0, Net.RST, 0, null, 0, 0, false, 0));
        } else {
            int a = seq + dlen + (((flags & Net.SYN) != 0) ? 1 : 0) + (((flags & Net.FIN) != 0) ? 1 : 0);
            write(Net.tcp(sIp, cIp, sPort, cPort, 0, a, Net.RST | Net.ACK, 0, null, 0, 0, false, 0));
        }
    }

    /* ───────── для сессий ───────── */

    Socket openRemote(TcpSession s) throws IOException {
        Config cfg = config;
        if (s.viaProxy && cfg != null && cfg.server != null) {
            try {
                return Upstream.connect(cfg.server, s.domain, s.dstIp, s.dstPort, protector, 10000);
            } catch (IOException e) {
                if (cfg.blockOnFail) throw e;
                log("прокси недоступен (" + e.getMessage() + "), открываем напрямую: " + s.describe());
            }
        }
        InetAddress target;
        if (s.domain != null) {
            target = Dns.resolveA(s.domain, dnsServers, protector);
            if (target == null) throw new IOException("не удалось определить адрес " + s.domain);
        } else {
            target = Net.toAddress(s.dstIp);
        }
        Socket k = new Socket();
        try {
            protector.guard(k);
            k.setTcpNoDelay(true);
            k.connect(new InetSocketAddress(target, s.dstPort), 10000);
            return k;
        } catch (IOException e) {
            try { k.close(); } catch (IOException ignored) { /* уже закрыт */ }
            throw e;
        }
    }

    void execute(Runnable r) {
        try { pool.execute(r); } catch (RuntimeException e) { /* движок остановлен */ }
    }

    void write(byte[] packet) {
        synchronized (writeLock) {
            try { out.write(packet); }
            catch (IOException e) { if (!stopped) log("запись в туннель: " + e.getMessage()); }
        }
    }

    void remove(long key, TcpSession s) { sessions.remove(key, s); }

    void log(String m) { if (logger != null) logger.log(m); }
}
