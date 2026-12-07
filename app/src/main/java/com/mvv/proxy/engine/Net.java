package com.mvv.proxy.engine;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicInteger;

/** Разбор и сборка IPv4/TCP/UDP-пакетов. */
final class Net {
    static final int FIN = 0x01, SYN = 0x02, RST = 0x04, PSH = 0x08, ACK = 0x10;
    private static final AtomicInteger IP_ID = new AtomicInteger((int) (System.nanoTime() & 0xffff));

    static int u16(byte[] b, int o) { return ((b[o] & 0xff) << 8) | (b[o + 1] & 0xff); }
    static int i32(byte[] b, int o) {
        return ((b[o] & 0xff) << 24) | ((b[o + 1] & 0xff) << 16) | ((b[o + 2] & 0xff) << 8) | (b[o + 3] & 0xff);
    }
    static void p16(byte[] b, int o, int v) { b[o] = (byte) (v >> 8); b[o + 1] = (byte) v; }
    static void p32(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24); b[o + 1] = (byte) (v >>> 16); b[o + 2] = (byte) (v >>> 8); b[o + 3] = (byte) v;
    }

    /** a > b с учётом переполнения 32-битных номеров TCP. */
    static boolean gt(int a, int b) { return (a - b) > 0; }

    static int checksum(byte[] b, int off, int len, long s) {
        int i = off, end = off + len;
        while (i + 1 < end) { s += ((b[i] & 0xff) << 8) | (b[i + 1] & 0xff); i += 2; }
        if (i < end) s += (b[i] & 0xff) << 8;
        while ((s >>> 16) != 0) s = (s & 0xffff) + (s >>> 16);
        return (int) (~s & 0xffff);
    }

    static long pseudo(int src, int dst, int proto, int len) {
        return (long) (src >>> 16) + (src & 0xffff) + (dst >>> 16) + (dst & 0xffff) + proto + len;
    }

    private static void ipHeader(byte[] p, int proto, int src, int dst, int payloadLen) {
        p[0] = 0x45;
        p[1] = 0;
        p16(p, 2, 20 + payloadLen);
        p16(p, 4, IP_ID.incrementAndGet() & 0xffff);
        p16(p, 6, 0x4000);              // DF
        p[8] = 64;
        p[9] = (byte) proto;
        p32(p, 12, src);
        p32(p, 16, dst);
        p16(p, 10, checksum(p, 0, 20, 0));
    }

    static byte[] tcp(int src, int dst, int sport, int dport, int seq, int ack, int flags, int win,
                      byte[] data, int doff, int dlen, boolean mssOpt, int mss) {
        int optLen = mssOpt ? 4 : 0;
        int tcpLen = 20 + optLen + dlen;
        byte[] p = new byte[20 + tcpLen];
        ipHeader(p, 6, src, dst, tcpLen);
        int t = 20;
        p16(p, t, sport);
        p16(p, t + 2, dport);
        p32(p, t + 4, seq);
        p32(p, t + 8, ack);
        p[t + 12] = (byte) (((20 + optLen) / 4) << 4);
        p[t + 13] = (byte) flags;
        p16(p, t + 14, win);
        if (mssOpt) { p[t + 20] = 2; p[t + 21] = 4; p16(p, t + 22, mss); }
        if (dlen > 0) System.arraycopy(data, doff, p, t + 20 + optLen, dlen);
        p16(p, t + 16, checksum(p, t, tcpLen, pseudo(src, dst, 6, tcpLen)));
        return p;
    }

    static byte[] udp(int src, int dst, int sport, int dport, byte[] data, int off, int len) {
        int ulen = 8 + len;
        byte[] p = new byte[20 + ulen];
        ipHeader(p, 17, src, dst, ulen);
        p16(p, 20, sport);
        p16(p, 22, dport);
        p16(p, 24, ulen);
        System.arraycopy(data, off, p, 28, len);
        int c = checksum(p, 20, ulen, pseudo(src, dst, 17, ulen));
        p16(p, 26, c == 0 ? 0xffff : c);
        return p;
    }

    static InetAddress toAddress(int ip) throws UnknownHostException {
        return InetAddress.getByAddress(new byte[]{(byte) (ip >>> 24), (byte) (ip >>> 16), (byte) (ip >>> 8), (byte) ip});
    }

    static String ipString(int ip) {
        return (ip >>> 24) + "." + ((ip >>> 16) & 0xff) + "." + ((ip >>> 8) & 0xff) + "." + (ip & 0xff);
    }
}
