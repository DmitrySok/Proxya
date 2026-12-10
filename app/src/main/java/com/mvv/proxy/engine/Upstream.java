package com.mvv.proxy.engine;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.SSLParameters;
import java.util.ArrayList;
import java.util.List;

/** Соединение с прокси-сервером: HTTP/HTTPS (CONNECT), SOCKS4 и SOCKS5 с логином и паролем. */
public final class Upstream {
    private Upstream() {}

    /**
     * Открывает туннель до цели через прокси. Цель — домен (host != null, имя разрешает сервер)
     * либо IPv4-адрес.
     */
    static Socket connect(Config.Server c, String host, int ip, int port, Protector prot, int timeoutMs) throws IOException {
        if (c == null || c.addr == null) throw new IOException("Адрес прокси-сервера не определён");
        Socket s = new Socket();
        boolean ok = false;
        try {
            prot.guard(s);
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(c.addr, c.port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            Socket t = s;
            if ("https".equals(c.scheme)) t = tls(s, c);
            if ("socks5".equals(c.scheme)) socks5(t, c, host, ip, port);
            else if ("socks4".equals(c.scheme)) socks4(t, host, ip, port);
            else httpConnect(t, c, host, ip, port);
            t.setSoTimeout(0);
            ok = true;
            return t;
        } finally {
            if (!ok) {
                try { s.close(); } catch (IOException ignored) { /* уже закрыт */ }
            }
        }
    }

    private static Socket tls(Socket s, Config.Server c) throws IOException {
        SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket ss = (SSLSocket) f.createSocket(s, c.host, c.port, true);
        configureTls(ss, c.host);
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(c.host, ss.getSession())) {
            throw new IOException("Сертификат прокси не подходит к адресу сервера");
        }
        return ss;
    }

    /** Enforce TLS 1.2+ and HTTPS hostname verification for every TLS socket. */
    private static void configureTls(SSLSocket socket, String hostname) throws IOException {
        List<String> enabled = new ArrayList<>();
        for (String protocol : socket.getSupportedProtocols()) {
            if ("TLSv1.3".equals(protocol) || "TLSv1.2".equals(protocol)) enabled.add(protocol);
        }
        if (enabled.isEmpty()) throw new IOException("TLS 1.2 or newer is unavailable");
        socket.setEnabledProtocols(enabled.toArray(new String[0]));
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
        socket.startHandshake();
    }

    private static int read(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("Прокси-сервер закрыл соединение");
        return b;
    }

    private static String dest(String host, int ip) { return host != null ? host : Net.ipString(ip); }

    private static void httpConnect(Socket s, Config.Server c, String host, int ip, int port) throws IOException {
        String target = dest(host, ip) + ":" + port;
        StringBuilder req = new StringBuilder();
        req.append("CONNECT ").append(target).append(" HTTP/1.1\r\nHost: ").append(target).append("\r\n");
        if (c.username != null && !c.username.isEmpty()) {
            String cred = c.username + ":" + (c.password == null ? "" : c.password);
            req.append("Proxy-Authorization: Basic ")
               .append(Base64.getEncoder().encodeToString(cred.getBytes(StandardCharsets.UTF_8))).append("\r\n");
        }
        req.append("Proxy-Connection: keep-alive\r\n\r\n");
        OutputStream o = s.getOutputStream();
        o.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
        o.flush();

        InputStream in = s.getInputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;                              // сопоставление \r\n\r\n
        while (state < 4) {
            int b = read(in);
            head.write(b);
            if (head.size() > 8192) throw new IOException("Слишком длинный ответ прокси");
            if ((b == '\r' && (state == 0 || state == 2)) || (b == '\n' && (state == 1 || state == 3))) state++;
            else state = (b == '\r') ? 1 : 0;
        }
        String first = new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
        first = first.substring(0, first.indexOf('\r'));
        String[] parts = first.split(" ", 3);
        int code = parts.length > 1 ? parseInt(parts[1]) : 0;
        if (code == 407) throw new IOException("Прокси: логин или пароль не подошли");
        if (code < 200 || code > 299) throw new IOException("Прокси отказал: " + first);
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static void socks4(Socket s, String host, int ip, int port) throws IOException {
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        r.write(4); r.write(1);
        r.write(port >> 8); r.write(port);
        if (host != null) { r.write(0); r.write(0); r.write(0); r.write(1); }   // SOCKS4a: имя передаём отдельно
        else { r.write(ip >>> 24); r.write(ip >>> 16); r.write(ip >>> 8); r.write(ip); }
        r.write(0);                                                              // пустой user id
        if (host != null) { byte[] h = host.getBytes(StandardCharsets.ISO_8859_1); r.write(h, 0, h.length); r.write(0); }
        OutputStream o = s.getOutputStream();
        o.write(r.toByteArray());
        o.flush();
        InputStream in = s.getInputStream();
        read(in);
        int status = read(in);
        for (int i = 0; i < 6; i++) read(in);
        if (status != 90) throw new IOException("SOCKS4: сервер отказал (код " + status + ")");
    }

    private static void socks5(Socket s, Config.Server c, String host, int ip, int port) throws IOException {
        OutputStream o = s.getOutputStream();
        InputStream in = s.getInputStream();
        boolean auth = c.username != null && !c.username.isEmpty();
        o.write(auth ? new byte[]{5, 2, 0, 2} : new byte[]{5, 1, 0});
        o.flush();
        if (read(in) != 5) throw new IOException("SOCKS5: неожиданный ответ сервера");
        int method = read(in);
        if (method == 2) {
            byte[] u = c.username.getBytes(StandardCharsets.UTF_8);
            byte[] p = (c.password == null ? "" : c.password).getBytes(StandardCharsets.UTF_8);
            if (u.length > 255 || p.length > 255) throw new IOException("SOCKS5: слишком длинный логин или пароль");
            ByteArrayOutputStream a = new ByteArrayOutputStream();
            a.write(1); a.write(u.length); a.write(u, 0, u.length); a.write(p.length); a.write(p, 0, p.length);
            o.write(a.toByteArray());
            o.flush();
            read(in);
            if (read(in) != 0) throw new IOException("SOCKS5: логин или пароль не подошли");
        } else if (method != 0) {
            throw new IOException("SOCKS5: способ авторизации не поддерживается");
        }
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        r.write(5); r.write(1); r.write(0);
        if (host != null) {
            byte[] h = host.getBytes(StandardCharsets.ISO_8859_1);
            r.write(3); r.write(h.length); r.write(h, 0, h.length);
        } else {
            r.write(1); r.write(ip >>> 24); r.write(ip >>> 16); r.write(ip >>> 8); r.write(ip);
        }
        r.write(port >> 8); r.write(port);
        o.write(r.toByteArray());
        o.flush();
        read(in);
        int rep = read(in);
        read(in);
        int atyp = read(in);
        if (rep != 0) throw new IOException("SOCKS5: сервер отказал (код " + rep + ")");
        int skip = atyp == 1 ? 4 : atyp == 4 ? 16 : atyp == 3 ? read(in) : 0;
        for (int i = 0; i < skip + 2; i++) read(in);
    }

    /** Результат проверки связи через прокси. */
    public static final class Probe {
        public boolean ok;
        public String ip = "", error = "", via = "";
        public int ms;
    }

    private static final Pattern IP_JSON = Pattern.compile("\"ip\"\\s*:\\s*\"([0-9a-fA-F:.]{3,45})\"");
    private static final Pattern IP_PLAIN = Pattern.compile("^[0-9a-fA-F:.]{3,45}$");

    /** HTTPS-запрос к сервису «мой IP» через прокси; при сбое — к запасному сервису. */
    public static Probe probe(Config.Server c, Protector prot) {
        String[][] targets = {{"api64.ipify.org", "/?format=json"}, {"icanhazip.com", "/"}};
        Probe result = new Probe();
        for (String[] t : targets) {
            long start = System.nanoTime();
            try {
                Socket tunnel = connect(c, t[0], 0, 443, prot, 5000);
                SSLSocket ss = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(tunnel, t[0], 443, true);
                try {
                    ss.setSoTimeout(5000);
                    configureTls(ss, t[0]);
                    OutputStream o = ss.getOutputStream();
                    o.write(("GET " + t[1] + " HTTP/1.1\r\nHost: " + t[0] + "\r\nConnection: close\r\nUser-Agent: mvv-proxy\r\n\r\n")
                            .getBytes(StandardCharsets.ISO_8859_1));
                    o.flush();
                    ByteArrayOutputStream body = new ByteArrayOutputStream();
                    InputStream in = ss.getInputStream();
                    byte[] buf = new byte[1024];
                    int n;
                    while (body.size() < 8192 && (n = in.read(buf)) > 0) body.write(buf, 0, n);
                    String text = new String(body.toByteArray(), StandardCharsets.ISO_8859_1);
                    int cut = text.indexOf("\r\n\r\n");
                    String payload = (cut >= 0 ? text.substring(cut + 4) : text).trim();
                    Matcher m = IP_JSON.matcher(payload);
                    String ip = m.find() ? m.group(1) : (IP_PLAIN.matcher(payload).matches() ? payload : "");
                    if (ip.isEmpty()) throw new IOException("Не удалось получить внешний IP");
                    result.ok = true;
                    result.ip = ip;
                    result.via = t[0];
                    result.ms = (int) ((System.nanoTime() - start) / 1000000L);
                    return result;
                } finally {
                    try { ss.close(); } catch (IOException ignored) { /* уже закрыт */ }
                }
            } catch (java.net.SocketTimeoutException e) {
                result.error = "Сервер не ответил вовремя.";
            } catch (IOException e) {
                result.error = e.getMessage() == null ? "Ошибка соединения." : e.getMessage();
            }
        }
        return result;
    }
}
