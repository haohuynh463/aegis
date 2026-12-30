package vn.hao.phonecontrol;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONObject;

/** Trạng thái mạng thật qua NetworkCallback: Wi-Fi/4G/không internet. */
public final class NetworkState {
    public static volatile String transport = "unknown";
    public static volatile boolean internet = false;
    public static volatile boolean validated = false;
    public static volatile long changedAtMs = 0L;
    private static ConnectivityManager.NetworkCallback callback;
    private static Context app;

    private NetworkState() {}

    public static synchronized void start(Context ctx) {
        app = ctx.getApplicationContext();
        refresh(app, false);
        if (callback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    app.getSystemService(Context.CONNECTIVITY_SERVICE);
            callback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { refresh(app, true); }
                @Override public void onLost(Network n) { refresh(app, true); }
                @Override public void onCapabilitiesChanged(Network n,
                        NetworkCapabilities c) { refresh(app, true); }
            };
            cm.registerDefaultNetworkCallback(callback);
        } catch (Exception e) {
            callback = null;
        }
    }

    public static synchronized void stop() {
        try {
            if (callback != null && app != null) {
                ConnectivityManager cm = (ConnectivityManager)
                        app.getSystemService(Context.CONNECTIVITY_SERVICE);
                cm.unregisterNetworkCallback(callback);
            }
        } catch (Exception ignored) {}
        callback = null;
    }

    private static void refresh(Context ctx, boolean emit) {
        String t = "none"; boolean net = false; boolean val = false;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities c = n == null ? null
                    : cm.getNetworkCapabilities(n);
            if (c != null) {
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) t = "wifi";
                else if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) t = "cellular";
                else if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) t = "ethernet";
                else if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) t = "vpn";
                net = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                val = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            }
        } catch (Exception e) { t = "unknown"; }
        boolean changed = !t.equals(transport) || net != internet || val != validated;
        transport = t; internet = net; validated = val;
        if (changed) changedAtMs = System.currentTimeMillis();
        if (emit && changed && AppState.sessionActive) {
            FloatingButton.event(ctx, net && val ? "helper_on" : "retrying",
                    labelVi(), detailVi(), "Aegis", 0, 0, 0,
                    net && val ? "" : "network_" + t, 0);
            AppState.audit(ctx, "NETWORK", t + " internet=" + net + " validated=" + val);
        }
    }

    public static String labelVi() {
        if ("wifi".equals(transport)) return validated ? "Wi-Fi có internet" : "Wi-Fi chưa có internet";
        if ("cellular".equals(transport)) return validated ? "4G/5G có internet" : "4G/5G chưa có internet";
        if ("ethernet".equals(transport)) return "Ethernet";
        if ("vpn".equals(transport)) return "VPN";
        if ("none".equals(transport)) return "Không có mạng";
        return "Mạng chưa rõ";
    }

    public static String detailVi() {
        return labelVi() + (AppState.relayConnected
                ? " · relay đã nối" : " · relay mất nối, chờ đồng bộ");
    }

    public static JSONObject json() throws Exception {
        return new JSONObject()
                .put("transport", transport)
                .put("internet", internet)
                .put("validated", validated)
                .put("labelVi", labelVi())
                .put("changedAtMs", changedAtMs)
                .put("relayConnected", AppState.relayConnected)
                .put("relayStaleSec", AppState.relayStaleSec());
    }
}
