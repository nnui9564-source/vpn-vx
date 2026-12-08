package com.vexon.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import libv2ray.CoreCallbackHandler;
import libv2ray.CoreController;
import libv2ray.Libv2ray;

/**
 * VPN service. Opens a TUN interface and hands its fd to Xray-core (libv2ray.aar).
 * For SSH profiles an SshTunnel first provides a local SOCKS5 port which Xray uses as its outbound.
 * The app itself is excluded from the VPN so its own sockets (SSH, proxy, Xray) never loop back.
 */
public class VexonVpnService extends VpnService {
    public static final String ACTION_START = "com.vexon.vpn.START";
    public static final String ACTION_STOP = "com.vexon.vpn.STOP";
    public static final String EXTRA_CONFIG = "config_text";
    public static final String EXTRA_NAME = "profile_name";
    public static final String EXTRA_SERVER_ID = "server_id";
    public static final String BROADCAST_STATE = "com.vexon.vpn.STATE";
    public static final String EXTRA_STATE = "state";      // connecting | connected | disconnected | error
    public static final String EXTRA_MESSAGE = "message";
    public static volatile boolean running = false;
    public static volatile boolean busy = false;
    public static volatile long connectedAt = 0;

    private static final String TAG = "VEXON_VPN";
    private static final String CHANNEL = "vexon_status";
    private static boolean coreInited = false;

    private ParcelFileDescriptor tun;
    private CoreController controller;
    private SshTunnel ssh;
    private InjectRelay relay;
    private int serverId = -1;
    private String name = "";

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            new Thread(() -> stopVpn("disconnected", ""), "vexon-stop").start();
            return START_NOT_STICKY;
        }
        String cfg = intent == null ? null : intent.getStringExtra(EXTRA_CONFIG);
        if (cfg == null) { stopSelf(); return START_NOT_STICKY; }
        name = intent.getStringExtra(EXTRA_NAME) == null ? "VEXON" : intent.getStringExtra(EXTRA_NAME);
        serverId = intent.getIntExtra(EXTRA_SERVER_ID, -1);
        startForegroundCompat("جارٍ الاتصال…");
        busy = true;
        broadcast("connecting", "");
        final String config = cfg;
        new Thread(() -> startVpn(config), "vexon-start").start();
        return START_NOT_STICKY;
    }

    private synchronized void startVpn(String text) {
        try {
            if (running) stopCore();
            String json;
            SshConfig sc = SshConfig.parse(text);
            org.json.JSONObject jo = XrayConfigBuilder.extractLink(text) == null ? XrayConfigBuilder.jsonOutbound(text) : null;
            org.json.JSONObject inj = jo == null ? null : XrayConfigBuilder.injectionOf(text);
            if (sc != null && XrayConfigBuilder.extractLink(text) == null && jo == null) {
                ssh = new SshTunnel(sc);
                int port = ssh.start();                       // throws a readable error on failure (real TCP+auth check)
                json = XrayConfigBuilder.buildSocks(port);
            } else if (jo != null && inj != null) {
                // injection profile: Xray -> local relay -> HTTP proxy (+payload) -> real server
                String[] ep = XrayConfigBuilder.endpointOf(jo);
                if (ep == null) throw new Exception("تعذر تحديد عنوان الخادم");
                checkReachable(inj.getString("host"), inj.getInt("port"));   // real preflight: fails fast with no internet
                relay = new InjectRelay(inj.getString("host"), inj.getInt("port"), inj.getString("sni"),
                        inj.getString("payload"), ep[0], Integer.parseInt(ep[1]));
                int lp = relay.start();
                XrayConfigBuilder.redirectOutbound(jo, lp);
                try { json = XrayConfigBuilder.wrapOutbound(jo); }
                catch (Exception we) {
                    String le = relay.lastError();
                    throw new Exception(we.getMessage() + (le == null ? "" : "\nرد البروكسي/المحوّل: " + le));
                }
            } else {
                String[] ep = XrayConfigBuilder.endpointOfText(text);
                if (ep != null) checkReachable(ep[0], Integer.parseInt(ep[1]));   // real preflight: fails fast with no internet
                json = XrayConfigBuilder.build(text);
            }

            Builder b = new Builder();
            b.setSession("VEXON");
            b.setMtu(1500);
            b.addAddress("10.10.14.1", 30);
            b.addRoute("0.0.0.0", 0);
            b.addDnsServer("1.1.1.1");
            b.addDnsServer("8.8.8.8");
            try { b.addAddress("fd00:10:10::1", 126); b.addRoute("::", 0); } catch (Exception ignored) { }
            try { b.addDisallowedApplication(getPackageName()); } catch (Exception e) { Log.w(TAG, "disallow self", e); }
            tun = b.establish();
            if (tun == null) throw new Exception("لم تُمنح موافقة VPN");

            if (!coreInited) { Libv2ray.initCoreEnv(getFilesDir().getAbsolutePath(), ""); coreInited = true; }
            controller = Libv2ray.newCoreController(new CoreCallbackHandler() {
                @Override public long startup() { return 0; }
                @Override public long shutdown() { return 0; }
                @Override public long onEmitStatus(long code, String msg) { Log.i(TAG, "core: " + code + " " + msg); return 0; }
            });
            controller.startLoop(json, tun.getFd());

            running = true; busy = false; connectedAt = System.currentTimeMillis();
            startForegroundCompat("متصل • " + name);
            broadcast("connected", "");
            final String dev = ProfileStore.deviceId(this); final int sid = serverId;
            new Thread(() -> ServerApi.event(dev, "connected", sid)).start();
        } catch (Throwable t) {
            Log.e(TAG, "start failed", t);
            final String dev = ProfileStore.deviceId(this); final int sid = serverId;
            new Thread(() -> ServerApi.event(dev, "failed", sid)).start();
            stopVpn("error", friendly(t));
        }
    }

    /** Real TCP reachability test (short timeout). Restores a genuine failure path instead of
     *  declaring "connected" the instant the local tun is up, regardless of whether anything is reachable. */
    private static void checkReachable(String host, int port) throws Exception {
        java.net.Socket s = new java.net.Socket();
        try { s.connect(new java.net.InetSocketAddress(host, port), 6000); }
        catch (Exception e) { throw new Exception("تعذر الوصول إلى الخادم. تحقّق من اتصال الإنترنت أو جرّب إعداداً آخر"); }
        finally { try { s.close(); } catch (Exception ignored) { } }
    }

    private static String friendly(Throwable t) {
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        if (m.contains("Auth fail") || m.contains("auth")) return "فشل تسجيل الدخول: اسم المستخدم أو كلمة المرور غير صحيحة";
        if (m.contains("timeout") || m.contains("timed out")) return "انتهت مهلة الاتصال بالخادم";
        if (m.contains("UnknownHost") || m.contains("Unable to resolve")) return "تعذر الوصول إلى عنوان الخادم";
        return m;
    }

    private void stopCore() {
        try { if (controller != null) controller.stopLoop(); } catch (Throwable t) { Log.w(TAG, "stopLoop", t); }
        controller = null;
        try { if (ssh != null) ssh.stop(); } catch (Throwable ignored) { }
        ssh = null;
        try { if (relay != null) relay.stop(); } catch (Throwable ignored) { }
        relay = null;
        try { if (tun != null) tun.close(); } catch (Throwable ignored) { }
        tun = null;
        running = false; connectedAt = 0;
    }

    private synchronized void stopVpn(String state, String message) {
        boolean was = running;
        stopCore();
        busy = false;
        broadcast(state, message);
        if (was && "disconnected".equals(state)) {
            final String dev = ProfileStore.deviceId(this); final int sid = serverId;
            new Thread(() -> ServerApi.event(dev, "disconnected", sid)).start();
        }
        try { stopForeground(true); } catch (Throwable ignored) { }
        stopSelf();
    }

    private void broadcast(String state, String message) {
        Intent i = new Intent(BROADCAST_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, state).putExtra(EXTRA_MESSAGE, message);
        sendBroadcast(i);
    }

    private void startForegroundCompat(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "VEXON", NotificationManager.IMPORTANCE_LOW));
        }
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), piFlags);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        nb.setContentTitle("VEXON").setContentText(text)
          .setSmallIcon(R.drawable.ic_shield).setContentIntent(pi).setOngoing(true);
        startForeground(1, nb.build());
    }

    @Override public void onRevoke() { new Thread(() -> stopVpn("disconnected", "")).start(); }
    @Override public void onDestroy() { stopCore(); super.onDestroy(); }
}
