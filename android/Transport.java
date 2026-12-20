// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.*;

final class Transport {
    static final int LIMIT = 16 * 1024 * 1024;
    static final String FILE = "wanxiang_lite.userdb.txt";
    static final Pattern IDENT = Pattern.compile("[a-zA-Z0-9_-]{1,80}");
    static final Pattern USER = Pattern.compile("(?m)^#@/user_id\\t([a-zA-Z0-9_-]{1,80})$");
    static final Pattern DB = Pattern.compile("(?m)^#@/db_name\\t([^\\r\\n]+)$");
    interface Open { HttpsURLConnection connect(URL url) throws IOException; }
    static final class Rejected extends IOException { }
    static final class InvalidSnapshot extends IOException { }
    private final Open open;
    private final URL url;
    private final String token;
    private final SSLSocketFactory tls;

    static byte[] read(InputStream stream, int limit) throws IOException {
        if (stream == null) throw new IOException();
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] block = new byte[16384];
            for (int n; (n = in.read(block)) != -1;) {
                if (out.size() + n > limit) throw new IOException();
                out.write(block, 0, n);
            }
            return out.toByteArray();
        }
    }

    static String id(byte[] data) throws IOException {
        if (data.length <= 50 || data.length > LIMIT || data[data.length - 1] != 10) throw new IOException();
        for (byte b : data) if (b == 0) throw new IOException();
        String head = new String(data, 0, Math.min(1024, data.length), StandardCharsets.UTF_8).replace("\r", "");
        Matcher user = USER.matcher(head), db = DB.matcher(head);
        if (!head.startsWith("# Rime user dictionary") || !db.find() ||
                !"wanxiang_lite".equals(db.group(1)) || db.find() || !user.find()) throw new IOException();
        String who = user.group(1);
        if (user.find()) throw new IOException();
        return who;
    }

    static boolean privateIp(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        int second = Integer.parseInt(parts[1]);
        return parts[0].equals("10") || (parts[0].equals("192") && second == 168) ||
                (parts[0].equals("172") && second >= 16 && second <= 31);
    }

    Transport(String host, int port, String key, byte[] der, Open factory) throws Exception {
        if (!privateIp(host) || port < 1 || port > 65535 || !key.matches("[a-f0-9]{64}")) throw new IOException();
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        cert.checkValidity();
        if (!MessageDigest.isEqual(der, cert.getEncoded())) throw new CertificateException();
        boolean matches = false;
        for (List<?> san : cert.getSubjectAlternativeNames()) {
            if (Integer.valueOf(7).equals(san.get(0)) && host.equals(san.get(1))) matches = true;
        }
        if (!matches) throw new CertificateException();
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setCertificateEntry("paired-nas", cert);
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(store);
        X509TrustManager delegate = (X509TrustManager) tm.getTrustManagers()[0];
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String auth) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] c, String auth) throws CertificateException {
                if (c == null || c.length == 0 || !cert.equals(c[0])) throw new CertificateException();
                c[0].checkValidity();
                delegate.checkServerTrusted(c, auth);
            }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[]{cert}; }
        }}, null);
        tls = ctx.getSocketFactory();
        url = new URL("https", host, port, "/v1/lexicon");
        token = key;
        open = factory;
    }

    byte[] request(byte[] upload) throws Exception {
        if (upload != null) id(upload);
        HttpsURLConnection conn = open.connect(url);
        try {
            conn.setSSLSocketFactory(tls);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            if (upload != null) {
                conn.setRequestMethod("PUT");
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(upload.length);
                try (OutputStream body = conn.getOutputStream()) { body.write(upload); }
            }
            int code = conn.getResponseCode();
            if (code == 204 && upload == null) return null;
            if (code != 200) throw new Rejected();
            byte[] answer = read(conn.getInputStream(), upload == null ? LIMIT : 128);
            if (upload == null) {
                try { id(answer); } catch (IOException invalid) { throw new InvalidSnapshot(); }
            }
            else {
                StringBuilder hash = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(upload))
                    hash.append(String.format(Locale.ROOT, "%02x", b & 255));
                if (!hash.toString().equals(new String(answer, StandardCharsets.US_ASCII))) throw new IOException();
            }
            return answer;
        } finally { conn.disconnect(); }
    }
}
