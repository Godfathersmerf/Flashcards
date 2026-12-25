package com.matt.babyfeeding;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONException;
import org.json.JSONObject;

/** Exchanges entries with the family's Firebase database. Same format and encryption as the Sync part of index.html. */
final class SyncClient {
    /** The phone's own copy of the log. */
    interface Store {
        long cursor();
        void setCursor(long v);
        /** Adds what is new. An undo always wins. Returns true if anything changed. */
        boolean receive(List<Entry> entries);
        List<Entry> pending(int max);
        /** Marks these as sent, unless they changed while they were being sent. */
        void sent(List<Entry> entries);
    }

    /** The database refused, so trying again won't help. */
    static final class Refused extends IOException {
        Refused(int code) { super("HTTP " + code); }
    }

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;
    private final String url;

    SyncClient(String base, String secret) throws GeneralSecurityException {
        url = base + "/rooms/" + B64.encodeToString(sha("room:" + secret)) + "/e.json";
        key = new SecretKeySpec(sha("key:" + secret), "AES");
    }

    /** Fetches what is new, then sends what is waiting. Returns true if the log changed. */
    boolean run(Store store) throws IOException, GeneralSecurityException, JSONException {
        long from = Math.max(0, store.cursor() - 5 * Rules.MIN), top = store.cursor();
        String body = http("GET", url + "?orderBy=%22v%22&startAt=" + from, null);
        List<Entry> in = new ArrayList<>();
        if (!body.trim().equals("null")) {
            JSONObject map = new JSONObject(body);
            for (Iterator<String> ids = map.keys(); ids.hasNext(); ) {
                String id = ids.next();
                JSONObject rec = map.optJSONObject(id);
                if (rec == null) continue;
                top = Math.max(top, rec.optLong("v"));
                Entry e = unseal(id, rec.optString("c"));
                if (e != null) in.add(e);
            }
        }
        boolean changed = store.receive(in);
        store.setCursor(top);
        for (List<Entry> out; !(out = store.pending(200)).isEmpty(); ) {
            JSONObject patch = new JSONObject();
            for (Entry e : out) patch.put(e.id, new JSONObject().put("c", seal(e)).put("v", new JSONObject().put(".sv", "timestamp")));
            http("PATCH", url + "?print=silent", patch.toString());
            store.sent(out);
        }
        return changed;
    }

    String seal(Entry e) throws GeneralSecurityException, JSONException {
        JSONObject o = e.toJson();
        o.remove("id");
        o.remove("p");
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        byte[] c = cipher(Cipher.ENCRYPT_MODE, iv, e.id).doFinal(o.toString().getBytes(StandardCharsets.UTF_8));
        byte[] out = Arrays.copyOf(iv, 12 + c.length);
        System.arraycopy(c, 0, out, 12, c.length);
        return B64.encodeToString(out);
    }

    /** Returns null for anything that was not written with this family's key. */
    Entry unseal(String id, String text) {
        try {
            byte[] raw = Base64.getUrlDecoder().decode(text);
            byte[] plain = cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(raw, 12), id).doFinal(raw, 12, raw.length - 12);
            JSONObject o = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            o.remove("p");
            return Entry.fromJson(id, o);
        } catch (Exception e) {
            return null;
        }
    }

    private Cipher cipher(int mode, byte[] iv, String id) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(128, iv));
        c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return c;
    }

    private static byte[] sha(String s) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String http(String method, String address, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        try {
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            if (body != null) {
                c.setRequestMethod("POST");
                c.setRequestProperty("X-HTTP-Method-Override", method);
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = c.getResponseCode();
            if (code == 400 || code == 401 || code == 403 || code == 404) throw new Refused(code);
            if (code >= 300) throw new IOException("HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (code != 204) try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
