package com.vexon.vpn;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Packs one config into the same .vxn container VxnReader reads:
 * "VEXONVXN" | 0x01 | nonce(12) | AES-256-GCM(ciphertext+tag), AAD = the 9-byte header.
 * Always encrypts with the newest key, so any VEXON install can open the result.
 */
public final class VxnWriter {
    private static final String KEY_TEXT = "UriBl8_8wtZNVHX7Kil10yJ1JFfkuoI41PooLn0eraNGRlBm"; // keep in sync with VxnReader.KEYS[0]

    public static byte[] pack(String fileName, String text) throws Exception {
        JSONObject file = new JSONObject().put("name", fileName)
            .put("content_base64", Base64.encodeToString(text.getBytes("UTF-8"), Base64.NO_WRAP));
        JSONObject root = new JSONObject().put("format", "VEXON-VXN").put("format_version", 1)
            .put("files", new JSONArray().put(file));
        byte[] plain = root.toString().getBytes("UTF-8");

        byte[] header = "VEXONVXN".getBytes("UTF-8");
        byte[] aad = new byte[9];
        System.arraycopy(header, 0, aad, 0, 8);
        aad[8] = 1;
        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);

        byte[] key = MessageDigest.getInstance("SHA-256").digest(KEY_TEXT.getBytes("UTF-8"));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad);
        byte[] ct = c.doFinal(plain);

        byte[] out = new byte[aad.length + nonce.length + ct.length];
        System.arraycopy(aad, 0, out, 0, aad.length);
        System.arraycopy(nonce, 0, out, aad.length, nonce.length);
        System.arraycopy(ct, 0, out, aad.length + nonce.length, ct.length);
        return out;
    }

    private VxnWriter() {}
}
