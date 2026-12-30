package vn.hao.phonecontrol;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

/**
 * Dịch vụ nền giữ phiên điều khiển luôn sẵn sàng 24/7: thông báo thường
 * trực + HTTP server cổng 8765. Không tự tắt khi rảnh; chỉ tắt khi người
 * dùng bấm DỪNG KHẨN CẤP (ghi cờ để không tự bật lại, kể cả sau reboot,
 * cho tới khi bấm Bắt đầu phiên thủ công).
 */
public class ControlService extends Service {
    /** Bắt đầu thủ công từ MainActivity: xóa cờ dừng khẩn cấp. */
    public static final String ACTION_START = "vn.hao.phonecontrol.START";
    /** Tự khởi động (boot / cập nhật app / mở app): tôn trọng cờ dừng khẩn cấp. */
    public static final String ACTION_START_AUTO = "vn.hao.phonecontrol.START_AUTO";
    public static final String ACTION_STOP = "vn.hao.phonecontrol.STOP";
    public static final String ACTION_OFF = "vn.hao.phonecontrol.OFF";
    private static final String CHANNEL = "phone_control_session";
    private static final int NOTIF_ID = 8765;

    private HttpServer server;
    private RelayClient relay;
    private Thread watchdog;
    private volatile boolean watchdogRunning = false;

    /** Khởi động phiên nếu cờ dừng khẩn cấp không bật. Dùng cho boot/mở app. */
    public static void startAuto(Context ctx) {
        LocalAgent.init(ctx);
        if (!LocalAgent.enabled) return; // một công tắc: AI tắt thì không kết nối
        if (AppState.isEmergencyStop(ctx)) {
            AppState.audit(ctx, "AUTO_START_SKIPPED", "emergency_stop_flag");
            return;
        }
        Intent i = new Intent(ctx, ControlService.class).setAction(ACTION_START_AUTO);
        try {
            ctx.startForegroundService(i);
        } catch (Exception e) {
            // Android có thể chặn khởi động foreground service từ nền
            // (ví dụ ngay sau boot trên một số bản HyperOS). Ghi nhật ký;
            // mở app một lần sẽ khởi động lại phiên.
            AppState.audit(ctx, "AUTO_START_BLOCKED", e.getClass().getSimpleName());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START_AUTO : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            AppState.setEmergencyStop(this, true);
            LocalAgent.setEnabled(this, false);
            stopSession("emergency_stop");
            return START_NOT_STICKY;
        }
        if (ACTION_OFF.equals(action)) {
            LocalAgent.setEnabled(this, false);
            stopSession("ai_off");
            return START_NOT_STICKY;
        }
        // Một công tắc duy nhất: AI tắt thì không mở phiên/kết nối.
        LocalAgent.init(this);
        if (!LocalAgent.enabled && !ACTION_START.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            AppState.setEmergencyStop(this, false);
        } else if (AppState.isEmergencyStop(this)) {
            AppState.audit(this, "AUTO_START_SKIPPED", "emergency_stop_flag");
            stopSelf();
            return START_NOT_STICKY;
        }
        startSession();
        // START_STICKY: hệ thống giết process thì tự tạo lại service
        // (intent null -> ACTION_START_AUTO, vẫn tôn trọng cờ dừng khẩn cấp).
        return START_STICKY;
    }

    private void startSession() {
        AppState.token(this);
        NetworkState.start(this);
        createChannel();
        startForeground(NOTIF_ID, buildNotification());
        if (server == null) server = new HttpServer(this);
        try {
            server.start();
        } catch (Exception e) {
            AppState.audit(this, "SESSION_START_FAILED", e.getClass().getSimpleName());
            // Không dừng hẳn: watchdog sẽ thử khởi động lại server.
        }
        if (!AppState.sessionActive) {
            AppState.sessionStartedAt = System.currentTimeMillis();
            AppState.lastCommandAt = AppState.sessionStartedAt;
        }
        IdleOverlay.registerPowerReceiver(this);
        BankMode.startMonitor(this);
        PrivilegeManager.startMonitor(this);
        AppState.sessionActive = true;
        AppState.audit(this, "SESSION_STARTED", "port=" + AppState.PORT + " always_on=1");
        // Relay outbound (không cần VPN thường trực); HTTP 8765 qua
        // Tailscale giữ làm đường dự phòng trong giai đoạn chuyển đổi.
        if (relay == null) {
            relay = new RelayClient(this, server, () -> {
                try {
                    NotificationManager nm = getSystemService(NotificationManager.class);
                    if (AppState.sessionActive) nm.notify(NOTIF_ID, buildNotification());
                } catch (Exception ignored) {}
            });
        }
        AppState.relayClient = relay;
        relay.start();
        startWatchdog();
    }

    /** Tự phục hồi: HTTP server chết thì khởi động lại, phiên giữ nguyên. */
    private void startWatchdog() {
        if (watchdog != null && watchdog.isAlive()) return;
        watchdogRunning = true;
        watchdog = new Thread(() -> {
            while (watchdogRunning && AppState.sessionActive) {
                try { Thread.sleep(15000); } catch (InterruptedException e) { return; }
                if (!watchdogRunning || !AppState.sessionActive) return;
                if (server == null || !server.isRunning()) {
                    AppState.audit(this, "SERVER_RESTART", "watchdog");
                    try {
                        if (server == null) server = new HttpServer(this);
                        server.stop();
                        server.start();
                    } catch (Exception e) {
                        AppState.audit(this, "SERVER_RESTART_FAILED",
                                e.getClass().getSimpleName());
                    }
                }
            }
        }, "phone-control-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private void stopSession(String reason) {
        AppState.sessionActive = false;
        NetworkState.stop();
        watchdogRunning = false;
        if (watchdog != null) watchdog.interrupt();
        if (relay != null) relay.stop();
        if (server != null) server.stop();
        AppState.audit(this, "SESSION_STOPPED", reason);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        AppState.sessionActive = false;
        watchdogRunning = false;
        if (relay != null) relay.stop();
        if (server != null) server.stop();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Aegis", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Hiện khi AI đang bật và kết nối");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, ControlService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Aegis đang bật")
                .setContentText("Đã kết nối. Tắt AI trong app để ngắt.")
                .setOngoing(true)
                .setContentIntent(contentPi)
                .addAction(new Notification.Action.Builder(null, "Dừng khẩn cấp", stopPi).build())
                .build();
    }
}
