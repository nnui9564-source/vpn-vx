package com.vexon.vpn;

import android.os.Build;
import android.util.Log;

import com.jcraft.jsch.ChannelDirectTCPIP;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Proxy;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SocketFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.SNIHostName;

/**
 * SSH tunnel: connects (optionally through an HTTP proxy with a payload / TLS SNI),
 * then exposes a local SOCKS5 server on 127.0.0.1 whose connections become
 * SSH "direct-tcpip" channels. Xray's TUN inbound is pointed at this SOCKS port.
 */
public final class SshTunnel {
    private static final String TAG = "VEXON_SSH";
    private final SshConfig cfg;
    private Session session;
    private ServerSocket server;
    private volatile boolean running;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "vexon-ssh"); t.setDaemon(true); return t; });

    public SshTunnel(SshConfig cfg) { this.cfg = cfg; }

    /** @return local SOCKS5 port */
    public int start() throws Exception {
        JSch jsch = new JSch();
        session = jsch.getSession(cfg.user, cfg.host, cfg.port);
        session.setPassword(cfg.pass);
        session.setConfig("StrictHostKeyChecking", "no");
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive");
        session.setConfig("compression.s2c", "none");
        session.setConfig("compression.c2s", "none");
        session.setServerAliveInterval(15000);
        session.setServerAliveCountMax(4);
        if (cfg.usesProxy()) session.setProxy(new PayloadProxy(cfg));
        session.connect(25000);

        server = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
        running = true;
        pool.execute(this::acceptLoop);
        Log.i(TAG, "ssh up, socks on " + server.getLocalPort());
        return server.getLocalPort();
    }

    public boolean alive() { return running && session != null && session.isConnected(); }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        try { if (session != null) session.disconnect(); } catch (Exception ignored) { }
        pool.shutdownNow();
    }

    // ------------------------------------------------------------ SOCKS5
    private void acceptLoop() {
        while (running) {
            try {
                final Socket c = server.accept();
                pool.execute(() -> handle(c));
            } catch (IOException e) { if (running) Log.w(TAG, "accept: " + e); }
        }
    }

    private void handle(Socket c) {
        ChannelDirectTCPIP ch = null;
        try {
            c.setTcpNoDelay(true);
            InputStream in = c.getInputStream(); OutputStream out = c.getOutputStream();
            if (in.read() != 5) { c.close(); return; }
            int n = in.read(); for (int i = 0; i < n; i++) in.read();
            out.write(new byte[]{5, 0}); out.flush();
            if (in.read() != 5) { c.close(); return; }
            int cmd = in.read(); in.read(); int atyp = in.read();
            String host;
            if (atyp == 1) { byte[] a = readN(in, 4); host = (a[0] & 255) + "." + (a[1] & 255) + "." + (a[2] & 255) + "." + (a[3] & 255); }
            else if (atyp == 3) { int l = in.read(); host = new String(readN(in, l), "UTF-8"); }
            else if (atyp == 4) { byte[] a = readN(in, 16); host = InetAddress.getByAddress(a).getHostAddress(); }
            else { c.close(); return; }
            int port = (in.read() << 8) | in.read();
            if (cmd != 1) { out.write(new byte[]{5, 7, 0, 1, 0, 0, 0, 0, 0, 0}); c.close(); return; }

            ch = (ChannelDirectTCPIP) session.openChannel("direct-tcpip");
            ch.setHost(host); ch.setPort(port);
            InputStream rin = ch.getInputStream(); OutputStream rout = ch.getOutputStream();
            ch.connect(15000);
            out.write(new byte[]{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); out.flush();

            final ChannelDirectTCPIP fch = ch;
            pool.execute(() -> pipe(rin, out, c, fch));
            pipe(in, rout, c, ch);
        } catch (Exception e) {
            try { c.getOutputStream().write(new byte[]{5, 5, 0, 1, 0, 0, 0, 0, 0, 0}); } catch (Exception ignored) { }
            close(c, ch);
        }
    }

    private static void pipe(InputStream in, OutputStream out, Socket c, ChannelDirectTCPIP ch) {
        byte[] buf = new byte[16384];
        try {
            int r;
            while ((r = in.read(buf)) != -1) { out.write(buf, 0, r); out.flush(); }
        } catch (Exception ignored) { }
        close(c, ch);
    }

    private static void close(Socket c, ChannelDirectTCPIP ch) {
        try { c.close(); } catch (Exception ignored) { }
        try { if (ch != null) ch.disconnect(); } catch (Exception ignored) { }
    }

    private static byte[] readN(InputStream in, int n) throws IOException {
        byte[] b = new byte[n]; int o = 0;
        while (o < n) { int r = in.read(b, o, n - o); if (r < 0) throw new IOException("eof"); o += r; }
        return b;
    }

    // ------------------------------------------------- payload / SNI proxy
    /** Connects to the proxy, optionally over TLS (SNI), sends the payload and checks the reply. */
    static final class PayloadProxy implements Proxy {
        private final SshConfig cfg;
        private Socket socket;
        private PushbackInputStream in;
        private OutputStream out;

        PayloadProxy(SshConfig cfg) { this.cfg = cfg; }

        @Override public void connect(SocketFactory sf, String host, int port, int timeout) throws Exception {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(cfg.proxyHost, cfg.proxyPort), 15000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(Math.max(timeout, 15000));
            if (!cfg.sni.isEmpty()) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(s, cfg.sni, cfg.proxyPort, true);
                if (Build.VERSION.SDK_INT >= 24) {
                    SSLParameters p = ssl.getSSLParameters();
                    p.setServerNames(java.util.Collections.singletonList(new SNIHostName(cfg.sni)));
                    ssl.setSSLParameters(p);
                }
                ssl.startHandshake();
                s = ssl;
            }
            socket = s;
            out = s.getOutputStream();
            in = new PushbackInputStream(s.getInputStream(), 8192);
            if (!cfg.payload.isEmpty()) {
                out.write(cfg.expandedPayload().getBytes("ISO-8859-1")); out.flush();
                byte[] head = new byte[5]; int got = 0;
                while (got < 5) { int r = in.read(head, got, 5 - got); if (r < 0) throw new IOException("الخادم أغلق الاتصال بعد الـ payload"); got += r; }
                if (new String(head, "ISO-8859-1").startsWith("HTTP/")) {
                    StringBuilder sb = new StringBuilder("HTTP/");
                    int state = 0, b;
                    while ((b = in.read()) != -1 && sb.length() < 8192) {
                        sb.append((char) b);
                        if (b == '\r' && (state == 0 || state == 2)) state++;
                        else if (b == '\n' && (state == 1 || state == 3)) state++;
                        else state = 0;
                        if (state == 4) break;
                    }
                    String status = sb.toString().split("\r\n")[0];
                    String[] parts = status.split(" ");
                    int code = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 0;
                    if (code < 200 || code >= 300) {
                        if (code != 101) throw new IOException("رفض الـ payload: " + status);
                    }
                } else {
                    in.unread(head, 0, got);          // server already speaks SSH
                }
            }
        }
        @Override public InputStream getInputStream() { return in; }
        @Override public OutputStream getOutputStream() { return out; }
        @Override public Socket getSocket() { return socket; }
        @Override public void close() { try { if (socket != null) socket.close(); } catch (Exception ignored) { } }
    }
}
