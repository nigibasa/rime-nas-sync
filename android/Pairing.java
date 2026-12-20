// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import android.content.*;
import android.net.Network;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class Pairing {
    private static final String ALIAS = "RimeNasPair";
    final String host;
    final int port;
    private final String token;
    private final byte[] certificate;

    Pairing(byte[] bytes) throws Exception {
        JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (obj.getInt("version") != 1 || !"phone".equals(obj.getString("role")) ||
                !"wanxiang_lite".equals(obj.getString("dictionary"))) throw new IOException();
        host = obj.getString("host");
        port = obj.getInt("port");
        token = obj.getString("token");
        certificate = Base64.decode(obj.getString("certificate"), Base64.DEFAULT);
        transport(null); // Validate host, SAN and certificate before asking the user to pair.
    }

    Transport transport(Network wifi) throws Exception {
        return new Transport(host, port, token, certificate,
                url -> (HttpsURLConnection) wifi.openConnection(url, Proxy.NO_PROXY));
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new IOException();
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT |
                KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    static synchronized void save(Context c, byte[] raw) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        String value = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "." +
                Base64.encodeToString(cipher.doFinal(raw), Base64.NO_WRAP);
        if (!Worker.prefs(c).edit().putString("pair", value).remove("ok").remove("status")
                .remove("reportedFailure").commit()) throw new IOException();
    }

    static Pairing load(Context c) throws Exception {
        String[] values = Worker.prefs(c).getString("pair", "").split("\\.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false),
                new GCMParameterSpec(128, Base64.decode(values[0], Base64.NO_WRAP)));
        return new Pairing(cipher.doFinal(Base64.decode(values[1], Base64.NO_WRAP)));
    }

    static void removeKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        store.deleteEntry(ALIAS);
    }
}
