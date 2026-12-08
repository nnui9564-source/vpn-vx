package com.vexon.vpn;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Local relay used for "injection" profiles: every connection Xray opens to 127.0.0.1:port is forwarded to
 * the real server through an HTTP proxy, after sending the configured payload (CONNECT ... Host: ...).
 * Pure Java (no Android classes) so it can be unit-tested.
 */
public final class InjectRelay {
    private final String proxyHost; private final int proxyPort;
    private final String sni;               // "" = plain TCP to the proxy, otherwise TLS with this SNI
    private final String payload;           // template with [host_port] [crlf] ... macros
    private final String targetHost; private final int targetPort;
    private ServerSocket server;
    private volatile boolean running;
    private volatile String lastError = null;
    public String lastError() { return lastError; }
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "vexon-inject"); t.setDaemon(true); return t; });

    public InjectRelay(String proxyHost, int proxyPort, String sni, String payload, String targetHost, int targetPort) {
        this.proxyHost = proxyHost; this.proxyPort = proxyPort; this.sni = sni == null ? "" : sni;
        this.payload = payload == null ? "" : payload; this.targetHost = targetHost; this.targetPort = targetPort;
    }

    public int start() throws IOException {
        server = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
        running = true;
        pool.execute(() -> {
            while (running) {
                try { final Socket c = server.accept(); pool.execute(() -> handle(c)); }
                catch (IOException e) { if (!running) return; }
            }
        });
        return server.getLocalPort();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        pool.shutdownNow();
    }

    public static String expand(String p, String host, int port) {
        p = p.replace("\\r\\n", "\r\n").replace("\\n", "\n").replace("\\r", "\r");
        return p.replace("[crlf]", "\r\n").replace("[cr]", "\r").replace("[lf]", "\n")
                .replace("[host_port]", host + ":" + port).replace("[host]", host)
                .replace("[port]", String.valueOf(port)).replace("[protocol]", "HTTP/1.1")
                .replace("[split]", "").replace("[delay_split]", "").replace("[instant_split]", "");
    }

    private Socket connectProxy() throws Exception {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.connect(new InetSocketAddress(proxyHost, proxyPort), 15000);
        if (sni.isEmpty()) return s;
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a) { }
            public void checkServerTrusted(X509Certificate[] c, String a) { }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, new SecureRandom());
        SSLSocket t = (SSLSocket) ctx.getSocketFactory().createSocket(s, sni, proxyPort, true);
        SSLParameters pr = t.getSSLParameters();
        pr.setServerNames(java.util.Collections.singletonList(new SNIHostName(sni)));
        t.setSSLParameters(pr);
        t.startHandshake();
        return t;
    }

    private void handle(Socket c) {
        Socket up = null;
        try {
            c.setTcpNoDelay(true);
            up = connectProxy();
            OutputStream uo = up.getOutputStream(); InputStream ui = up.getInputStream();
            uo.write(expand(payload, targetHost, targetPort).getBytes("ISO-8859-1")); uo.flush();
            // read the proxy's reply headers (byte by byte so no tunnel data is swallowed)
            StringBuilder head = new StringBuilder();
            int b, state = 0;
            while (head.length() < 16384 && (b = ui.read()) != -1) {
                head.append((char) b);
                if (b == '\r' && (state == 0 || state == 2)) state++;
                else if (b == '\n' && (state == 1 || state == 3)) state++;
                else state = 0;
                if (state == 4) break;
            }
            String first = head.toString();
            int code = 0;
            if (first.startsWith("HTTP/")) { try { code = Integer.parseInt(first.substring(first.indexOf(' ') + 1).trim().substring(0, 3)); } catch (Exception ignored) { } }
            if (!(code >= 200 && code < 300) && code != 101) throw new IOException("proxy replied " + (code == 0 ? "garbage" : code));
            final Socket fu = up;
            pool.execute(() -> pipe(c, fu));
            pipe(fu, c);
        } catch (Exception e) {
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            close(c); close(up);
        }
    }

    private void pipe(Socket from, Socket to) {
        try {
            InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) != -1) { out.write(buf, 0, n); out.flush(); }
        } catch (Exception ignored) { }
        close(from); close(to);
    }

    private static void close(Socket s) { try { if (s != null) s.close(); } catch (Exception ignored) { } }
}
