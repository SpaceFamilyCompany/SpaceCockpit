package dev.navi.dash;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;

/**
 * 1つのファイルを、Mac mini の受け取り口（cockpit-hub）へ送る。Tailscale の中だけで使う。
 * PUT {hub}/v1/upload?kind=..&name=..、合言葉は Authorization: Bearer、中身の確かめに X-Sha256。
 * Android の部品を使わないので、Mac でテストできる。
 */
final class Uploader {
    private Uploader() { }

    static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** 送れたら true。受け取り口が「もう持っている」（同じ中身）と答えたときも true。 */
    static boolean send(String hub, String token, File f, String kind, String name) throws IOException {
        String url = hub.replaceAll("/+$", "") + "/v1/upload?kind=" + URLEncoder.encode(kind, "UTF-8")
                + "&name=" + URLEncoder.encode(name, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("PUT");
        c.setDoOutput(true);
        c.setConnectTimeout(10_000);
        c.setReadTimeout(60_000);
        c.setFixedLengthStreamingMode(f.length());
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("X-Sha256", sha256(f));
        c.setRequestProperty("Content-Type", "application/octet-stream");
        try {
            try (InputStream in = new FileInputStream(f); OutputStream out = c.getOutputStream()) {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            int code = c.getResponseCode();
            return code == 200 || code == 201;
        } finally {
            c.disconnect();
        }
    }
}
