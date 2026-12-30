package vn.hao.phonecontrol;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Tự khởi động phiên điều khiển sau khi máy reboot hoặc app vừa cập nhật,
 * trừ khi người dùng đã bấm DỪNG KHẨN CẤP (cờ emergency_stop).
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? "" : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            AppState.audit(context, "BOOT_RECEIVED", action);
            ControlService.startAuto(context);
        }
    }
}
