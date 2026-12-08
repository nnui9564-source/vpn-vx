package com.vexon.vpn;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Reads .vxn files:  "VEXONVXN" | 0x01 | nonce(12) | AES-256-GCM(ciphertext+tag), AAD = first 9 bytes.
 * Key = SHA-256(key text). Several keys are tried in order, so old and new files both open.
 * NOTE: a key inside an APK can be extracted; this only keeps the files from being read casually.
 */
public final class VxnReader {
    /** Newest first. Add a new key at the top when you rotate. */
    private static final String[] KEYS = {
        "UriBl8_8wtZNVHX7Kil10yJ1JFfkuoI41PooLn0eraNGRlBm",
        "73pV6Vs5V1BvbSoS4vDzW1a7OKPpYOcGs_X2blmicn-M8_VP"
    };

    public static final class VxnFile {
        public final String name, text;
        VxnFile(String n, String t) { name = n; text = t; }
    }

    public static boolean isVxn(byte[] d) {
        if (d == null || d.length < 38) return false;
        byte[] m = "VEXONVXN".getBytes();
        for (int i = 0; i < 8; i++) if (d[i] != m[i]) return false;
        return d[8] == 1;
    }

    public static List<VxnFile> read(byte[] d) throws Exception {
        if (!isVxn(d)) throw new Exception("ليس ملف VXN صالحاً");
        byte[] nonce = Arrays.copyOfRange(d, 9, 21);
        byte[] aad = Arrays.copyOfRange(d, 0, 9);
        byte[] body = Arrays.copyOfRange(d, 21, d.length);
        byte[] plain = null;
        for (String k : KEYS) {
            try {
                byte[] key = MessageDigest.getInstance("SHA-256").digest(k.getBytes("UTF-8"));
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
                c.updateAAD(aad);
                plain = c.doFinal(body);
                break;
            } catch (Exception ignored) { /* try next key */ }
        }
        if (plain == null) throw new Exception("تعذر فك التشفير: الملف مشفر بمفتاح مختلف أو تالف");
        JSONObject root = new JSONObject(new String(plain, "UTF-8"));
        if (!"VEXON-VXN".equals(root.optString("format"))) throw new Exception("صيغة الملف غير معروفة");
        JSONArray files = root.optJSONArray("files");
        if (files == null || files.length() == 0) throw new Exception("الملف فارغ");
        List<VxnFile> out = new ArrayList<>();
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            String b64 = f.optString("content_base64", "");
            if (b64.isEmpty()) continue;
            out.add(new VxnFile(f.optString("name", "file_" + (i + 1)),
                    new String(Base64.decode(b64, Base64.DEFAULT), "UTF-8")));
        }
        if (out.isEmpty()) throw new Exception("لا توجد ملفات قابلة للقراءة");
        return out;
    }

    private VxnReader() {}
}
