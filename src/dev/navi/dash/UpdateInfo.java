package dev.navi.dash;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Mac mini の受け取り口に置かれた「更新」の中身（所長の希望、2026-12-04）。
 * GET {hub}/v1/update/latest は、1行に1つ「名前=値」：versionCode、versionName、sha256、size、notes。
 * GET {hub}/v1/update/apk でアプリ本体。どちらも合言葉が要る。
 * Android の部品を使わないので、Mac でテストできる。
 */
final class UpdateInfo {
    final int versionCode;
    final String versionName, sha256, notes;
    final long size;

    UpdateInfo(int versionCode, String versionName, String sha256, long size, String notes) {
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.sha256 = sha256;
        this.size = size;
        this.notes = notes;
    }

    /** 形が違えば null。sha256 は64文字の16進、大きさは 200MB まで。 */
    static UpdateInfo parse(String text) {
        int code = -1;
        long size = -1;
        String name = null, sha = null, notes = "";
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
            try {
                switch (k) {
                    case "versionCode": code = Integer.parseInt(v); break;
                    case "versionName": name = v; break;
                    case "sha256": sha = v.toLowerCase(java.util.Locale.ROOT); break;
                    case "size": size = Long.parseLong(v); break;
                    case "notes": notes = v.length() > 200 ? v.substring(0, 200) : v; break;
                    default: break;
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (code <= 0 || name == null || !name.matches("[0-9A-Za-z.+-]{1,32}")) return null;
        if (sha == null || !sha.matches("[0-9a-f]{64}") || size <= 0 || size > 200L << 20) return null;
        return new UpdateInfo(code, name, sha, size, notes);
    }

    /** 今入っている版より新しいか。 */
    boolean newerThan(int installed) { return versionCode > installed; }

    private static HttpURLConnection open(String hub, String token, String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(hub.replaceAll("/+$", "") + path).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(60_000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    /** 受け取り口に置かれた更新。ないとき（404）は null。 */
    static UpdateInfo fetch(String hub, String token) throws IOException {
        HttpURLConnection c = open(hub, token, "/v1/update/latest");
        try {
            int code = c.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = in.readLine()) != null && sb.length() < 4096) sb.append(l).append('\n');
            }
            return parse(sb.toString());
        } finally {
            c.disconnect();
        }
    }

    /** アプリ本体を out に書く。大きさと SHA-256 が合えば true（合わなければ書いたものは使わない）。 */
    boolean download(String hub, String token, java.io.File out) throws IOException {
        HttpURLConnection c = open(hub, token, "/v1/update/apk");
        try {
            if (c.getResponseCode() != 200) return false;
            java.security.MessageDigest md;
            try {
                md = java.security.MessageDigest.getInstance("SHA-256");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IOException(e);
            }
            long total = 0;
            try (InputStream in = c.getInputStream(); OutputStream o = new java.io.FileOutputStream(out)) {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) {
                    total += n;
                    if (total > size) return false;
                    md.update(b, 0, n);
                    o.write(b, 0, n);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            boolean ok = total == size && sb.toString().equals(sha256);
            if (!ok) out.delete();
            return ok;
        } finally {
            c.disconnect();
        }
    }
}
