package com.mvv.proxy;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.InflaterInputStream;

/** Decodes Amnezia's vpn://<base64url> envelope into the AWG client .conf. */
final class AwgProfileDecoder {
    private static final int MAX_DECODED_BYTES = 1024 * 1024;

    private AwgProfileDecoder() { }

    static String toConfig(String input) throws Exception {
        String value = input == null ? "" : input.trim();
        if (!value.startsWith("vpn://")) return value;
        String encoded = value.substring("vpn://".length()).trim();
        if (encoded.isEmpty()) throw new IOException("Пустая ссылка vpn://");

        byte[] packed = Base64.decode(encoded, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        if (packed.length < 5) throw new IOException("Повреждён заголовок vpn://");

        long expectedLength = ((packed[0] & 0xffL) << 24)
                | ((packed[1] & 0xffL) << 16)
                | ((packed[2] & 0xffL) << 8)
                | (packed[3] & 0xffL);
        if (expectedLength <= 0 || expectedLength > MAX_DECODED_BYTES)
            throw new IOException("Недопустимый размер vpn://");

        byte[] jsonBytes;
        try (InflaterInputStream inflater = new InflaterInputStream(
                new ByteArrayInputStream(packed, 4, packed.length - 4));
             ByteArrayOutputStream out = new ByteArrayOutputStream((int) expectedLength)) {
            byte[] buffer = new byte[8192];
            int total = 0, n;
            while ((n = inflater.read(buffer)) != -1) {
                total += n;
                if (total > MAX_DECODED_BYTES) throw new IOException("Слишком большой vpn://");
                out.write(buffer, 0, n);
            }
            jsonBytes = out.toByteArray();
        }
        if (jsonBytes.length != expectedLength)
            throw new IOException("Размер данных vpn:// не совпадает");

        JSONObject root = new JSONObject(new String(jsonBytes, StandardCharsets.UTF_8));
        JSONArray containers = root.optJSONArray("containers");
        if (containers == null) throw new IOException("В vpn:// нет списка контейнеров");

        for (int i = 0; i < containers.length(); i++) {
            JSONObject item = containers.optJSONObject(i);
            if (item == null) continue;
            JSONObject awg = item.optJSONObject("awg");
            if (awg == null) continue;

            String version = awg.optString("protocol_version", "");
            if (!version.isEmpty() && !version.toLowerCase().contains("3"))
                throw new IOException("Ссылка содержит не AmneziaWG 3.1");

            String lastConfigText = awg.optString("last_config", "");
            if (lastConfigText.isEmpty()) continue;
            JSONObject lastConfig = new JSONObject(lastConfigText);
            String config = lastConfig.optString("config", "");
            if (config.isEmpty()) continue;

            String lower = config.toLowerCase();
            if (!lower.contains("headerprotectionkey")
                    || !lower.contains("contentpaddingaddition")
                    || !lower.contains("randomtrailers")) {
                throw new IOException("В профиле отсутствуют параметры AmneziaWG 3.1");
            }
            return config;
        }
        throw new IOException("В vpn:// не найден профиль AmneziaWG");
    }
}
