package com.mvv.proxy.engine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Random;

/**
 * DNS внутри туннеля. Для доменов, которые должны идти через прокси, отдаём «поддельный» адрес
 * из 198.18.0.0/16 и запоминаем домен. Настоящий адрес тогда определяет сам прокси-сервер,
 * поэтому имена этих сайтов не уходят в DNS провайдера.
 */
final class Dns {
    static volatile int port = 53;          // менять можно только в тестах
    static final int FAKE_PREFIX = 0xC6120000;   // 198.18.0.0

    private static final Random RANDOM = new Random();

    private Dns() {}

    static boolean isFake(int ip) { return (ip >>> 16) == (FAKE_PREFIX >>> 16); }

    static final class Query {
        int id, flags, qtype, qclass, qEnd;
        String name;
        byte[] raw;
    }

    static Query parse(byte[] d, int off, int len) {
        if (len < 12) return null;
        if (Net.u16(d, off + 4) < 1) return null;
        int end = off + len;
        int p = off + 12;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (p >= end) return null;
            int l = d[p] & 0xff;
            if (l == 0) { p++; break; }
            if ((l & 0xC0) != 0 || p + 1 + l > end) return null;
            if (sb.length() > 0) sb.append('.');
            sb.append(new String(d, p + 1, l, StandardCharsets.ISO_8859_1).toLowerCase(java.util.Locale.ROOT));
            p += 1 + l;
        }
        if (p + 4 > end) return null;
        Query q = new Query();
        q.raw = Arrays.copyOfRange(d, off, off + len);
        q.id = Net.u16(q.raw, 0);
        q.flags = Net.u16(q.raw, 2);
        q.name = sb.toString();
        q.qtype = Net.u16(d, p);
        q.qclass = Net.u16(d, p + 2);
        q.qEnd = p + 4 - off;
        return q;
    }

    /** Ответ на запрос. ip == 0 — ответ без записей (NOERROR). */
    static byte[] reply(Query q, int ip, int ttl) {
        int ans = ip != 0 ? 16 : 0;
        byte[] r = new byte[q.qEnd + ans];
        System.arraycopy(q.raw, 0, r, 0, q.qEnd);
        Net.p16(r, 2, 0x8000 | (q.flags & 0x0100) | 0x0080);   // ответ, RD из запроса, RA
        Net.p16(r, 4, 1);
        Net.p16(r, 6, ip != 0 ? 1 : 0);
        Net.p16(r, 8, 0);
        Net.p16(r, 10, 0);
        if (ip != 0) {
            int o = q.qEnd;
            r[o] = (byte) 0xC0; r[o + 1] = 0x0C;      // имя — ссылка на вопрос
            Net.p16(r, o + 2, 1);                      // тип A
            Net.p16(r, o + 4, 1);                      // класс IN
            Net.p32(r, o + 6, ttl);
            Net.p16(r, o + 10, 4);
            Net.p32(r, o + 12, ip);
        }
        return r;
    }

    /** Передаёт запрос настоящим DNS-серверам и возвращает первый ответ. */
    static byte[] forward(byte[] query, int len, List<InetAddress> servers, Protector prot) {
        if (servers == null) return null;
        for (InetAddress s : servers) {
            DatagramSocket ds = null;
            try {
                ds = new DatagramSocket();
                prot.guard(ds);
                ds.setSoTimeout(2500);
                ds.connect(new InetSocketAddress(s, port));
                ds.send(new DatagramPacket(query, 0, len));
                byte[] buf = new byte[4096];
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                ds.receive(dp);
                return Arrays.copyOf(buf, dp.getLength());
            } catch (IOException e) {
                // пробуем следующий сервер
            } finally {
                if (ds != null) ds.close();
            }
        }
        return null;
    }

    private static byte[] buildQuery(String name) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int id = RANDOM.nextInt(0x10000);
        o.write(id >> 8); o.write(id);
        o.write(0x01); o.write(0x00);          // RD
        o.write(0); o.write(1);                // QDCOUNT
        o.write(0); o.write(0); o.write(0); o.write(0); o.write(0); o.write(0);
        for (String label : name.split("\\.")) {
            byte[] b = label.getBytes(StandardCharsets.ISO_8859_1);
            o.write(b.length);
            o.write(b, 0, b.length);
        }
        o.write(0);
        o.write(0); o.write(1);                // A
        o.write(0); o.write(1);                // IN
        return o.toByteArray();
    }

    private static int skipName(byte[] r, int p) {
        while (p < r.length) {
            int l = r[p] & 0xff;
            if (l == 0) return p + 1;
            if ((l & 0xC0) == 0xC0) return p + 2;
            p += 1 + l;
        }
        return r.length;
    }

    /** Определяет IPv4-адрес имени напрямую, минуя VPN. null — не вышло. */
    static InetAddress resolveA(String name, List<InetAddress> servers, Protector prot) {
        byte[] q = buildQuery(name);
        byte[] r = forward(q, q.length, servers, prot);
        if (r == null || r.length < 12) return null;
        int an = Net.u16(r, 6);
        int pos = skipName(r, 12) + 4;
        for (int i = 0; i < an; i++) {
            pos = skipName(r, pos);
            if (pos + 10 > r.length) return null;
            int type = Net.u16(r, pos), rdlen = Net.u16(r, pos + 8);
            pos += 10;
            if (pos + rdlen > r.length) return null;
            if (type == 1 && rdlen == 4) {
                try { return InetAddress.getByAddress(Arrays.copyOfRange(r, pos, pos + 4)); }
                catch (IOException e) { return null; }
            }
            pos += rdlen;
        }
        return null;
    }

    /** Адрес сервера: IP-литерал разбирается сразу, имя — через DNS, затем системным резолвером. */
    static InetAddress resolveHost(String host, List<InetAddress> servers, Protector prot) throws IOException {
        if (host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$") || host.indexOf(':') >= 0) return InetAddress.getByName(host);
        InetAddress a = resolveA(host, servers, prot);
        if (a != null) return a;
        return InetAddress.getByName(host);
    }

    /** Кольцевой пул поддельных адресов: самые старые записи перезаписываются первыми. */
    static final class FakeIps {
        private static final int SIZE = 65000;
        private final String[] byIndex = new String[SIZE + 1];
        private final HashMap<String, Integer> byName = new HashMap<>();
        private int next = 1;

        synchronized int forName(String name) {
            Integer existing = byName.get(name);
            if (existing != null) return FAKE_PREFIX | existing;
            int idx = next;
            next = next >= SIZE ? 1 : next + 1;
            String old = byIndex[idx];
            if (old != null) byName.remove(old);
            byIndex[idx] = name;
            byName.put(name, idx);
            return FAKE_PREFIX | idx;
        }

        synchronized String nameFor(int ip) {
            if (!isFake(ip)) return null;
            int idx = ip & 0xffff;
            return idx >= 1 && idx <= SIZE ? byIndex[idx] : null;
        }
    }
}
