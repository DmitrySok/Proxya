package com.mvv.proxy;

import android.util.Base64;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UserInfo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/** SSH helper with explicit SHA-256 host-key pinning. Passwords are never persisted. */
final class VpsSshClient {
    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int MAX_OUTPUT = 512 * 1024;

    private VpsSshClient() { }

    static String captureHostFingerprint(String host, int port) throws Exception {
        PinRepository pins = new PinRepository(null);
        Session session = null;
        try {
            JSch jsch = new JSch();
            jsch.setHostKeyRepository(pins);
            session = jsch.getSession("root", host, port);
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("PreferredAuthentications", "none");
            session.connect(6000);
        } catch (JSchException expectedNoPasswordAuth) {
            // The SSH transport handshake has completed; authentication is intentionally absent.
        } finally {
            if (session != null) session.disconnect();
        }
        String fingerprint = pins.capturedFingerprint();
        if (fingerprint == null)
            throw new IOException("Не удалось получить SSH-отпечаток. Проверьте адрес и порт.");
        return fingerprint;
    }

    static Result runScript(String host, int port, String username, char[] password,
                            String expectedFingerprint, String serverIp,
                            String script, int timeoutMs) throws Exception {
        if (password == null || password.length == 0)
            throw new IllegalArgumentException("Введите SSH-пароль.");
        if (expectedFingerprint == null || !expectedFingerprint.startsWith("SHA256:"))
            throw new IllegalArgumentException("Сначала подтвердите SSH-отпечаток сервера.");

        PinRepository pins = new PinRepository(expectedFingerprint);
        Session session = null;
        ChannelExec channel = null;
        BoundedOutputStream stdout = new BoundedOutputStream(MAX_OUTPUT);
        BoundedOutputStream stderr = new BoundedOutputStream(MAX_OUTPUT);
        try {
            JSch jsch = new JSch();
            jsch.setHostKeyRepository(pins);
            session = jsch.getSession(username, host, port);
            session.setPassword(new String(password));
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("PreferredAuthentications", "password");
            session.setServerAliveInterval(15000);
            session.connect(CONNECT_TIMEOUT_MS);

            channel = (ChannelExec) session.openChannel("exec");
            String command = "env PROXYA_SERVER_IP=" + shellQuote(serverIp) + " bash -s";
            channel.setCommand(command);
            channel.setInputStream(new ByteArrayInputStream(script.getBytes(StandardCharsets.UTF_8)));
            channel.setOutputStream(stdout);
            channel.setErrStream(stderr);
            channel.connect(CONNECT_TIMEOUT_MS);

            long deadline = System.currentTimeMillis() + timeoutMs;
            while (!channel.isClosed()) {
                if (Thread.currentThread().isInterrupted())
                    throw new InterruptedException("SSH operation cancelled");
                if (System.currentTimeMillis() > deadline)
                    throw new IOException("Время ожидания SSH-команды истекло.");
                Thread.sleep(100);
            }
            int exit = channel.getExitStatus();
            return new Result(exit, stdout.toStringUtf8(), stderr.toStringUtf8());
        } finally {
            Arrays.fill(password, '\0');
            if (channel != null) channel.disconnect();
            if (session != null) session.disconnect();
        }
    }

    private static String shellQuote(String value) {
        String safe = value == null ? "" : value;
        return "'" + safe.replace("'", "'\\''") + "'";
    }

    static final class Result {
        final int exitCode;
        final String stdout;
        final String stderr;

        Result(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }

        boolean isSuccess() { return exitCode == 0; }
    }

    private static final class PinRepository implements HostKeyRepository {
        private final String expected;
        private volatile String captured;

        PinRepository(String expected) { this.expected = expected; }

        @Override public int check(String host, byte[] key) {
            try {
                String fingerprint = fingerprint(key);
                captured = fingerprint;
                if (expected == null) return OK; // capture-only connection; no password or command
                return expected.equals(fingerprint) ? OK : CHANGED;
            } catch (Exception e) {
                return CHANGED;
            }
        }

        String capturedFingerprint() { return captured; }

        @Override public void add(HostKey hostkey, UserInfo userinfo) { }
        @Override public void remove(String host, String type) { }
        @Override public void remove(String host, String type, byte[] key) { }
        @Override public String getKnownHostsRepositoryID() { return "Proxya in-memory SSH pin"; }
        @Override public HostKey[] getHostKey() { return new HostKey[0]; }
        @Override public HostKey[] getHostKey(String host, String type) { return new HostKey[0]; }

        private static String fingerprint(byte[] key) throws Exception {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
            return "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP | Base64.NO_PADDING);
        }
    }

    private static final class BoundedOutputStream extends OutputStream {
        private final int limit;
        private final ByteArrayOutputStream data = new ByteArrayOutputStream();
        BoundedOutputStream(int limit) { this.limit = limit; }

        @Override public synchronized void write(int b) throws IOException {
            if (data.size() >= limit) throw new IOException("SSH output limit exceeded");
            data.write(b);
        }

        @Override public synchronized void write(byte[] b, int off, int len) throws IOException {
            if (data.size() + len > limit) throw new IOException("SSH output limit exceeded");
            data.write(b, off, len);
        }

        synchronized String toStringUtf8() {
            return new String(data.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
