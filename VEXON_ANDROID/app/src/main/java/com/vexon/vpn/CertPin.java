package com.vexon.vpn;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Newer Xray removed "allowInsecure". For profiles that asked for it we read the server's current
 * certificate once at connect time and pin its SHA-256 (pinnedPeerCertSha256): the same trust level as allowInsecure.
 */
public final class CertPin {
    public static String fetch(String host, int port, String sni) throws Exception {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), 12000);
            s.setSoTimeout(12000);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) { }
                public void checkServerTrusted(X509Certificate[] c, String a) { }
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, new SecureRandom());
            SSLSocket t = (SSLSocket) ctx.getSocketFactory().createSocket(s, host, port, true);
            if (sni != null && !sni.isEmpty() && !sni.matches("[0-9.]+") && !sni.contains(":")) {
                SSLParameters p = t.getSSLParameters();
                p.setServerNames(java.util.Collections.singletonList(new SNIHostName(sni)));
                t.setSSLParameters(p);
            }
            t.startHandshake();
            Certificate[] chain = t.getSession().getPeerCertificates();
            byte[] h = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b & 255));
            return sb.toString();
        } catch (Exception e) {
            throw new Exception("تعذر الاتصال بالخادم لقراءة شهادة TLS: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        } finally { try { s.close(); } catch (Exception ignored) { } }
    }

    private CertPin() {}
}
