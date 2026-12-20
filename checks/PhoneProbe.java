// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import java.net.Proxy;
import org.json.JSONObject;

/** Runs only on a disposable emulator. The file is generated for this one test. */
public final class PhoneProbe {
    public static void main(String[] args) throws Exception {
        byte[] bytes = Transport.read(new FileInputStream(args[0]),32768);
        JSONObject p = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        Transport client = new Transport(p.getString("host"),p.getInt("port"),p.getString("token"),
                Base64.getDecoder().decode(p.getString("certificate")),
                url -> (HttpsURLConnection)url.openConnection(Proxy.NO_PROXY));
        byte[] pc = client.request(null);
        if (!"desktop".equals(Transport.id(pc))) throw new IOException();
        byte[] phone = ("# Rime user dictionary\n#@/db_name\twanxiang_lite\n#@/user_id\tmobile\n" +
                "test \tphone\tc=1\n").getBytes(StandardCharsets.UTF_8);
        client.request(phone);
        System.out.println("Verified Android TLS GET, PUT and upload digest");
    }
}
