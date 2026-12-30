package vn.hao.phonecontrol;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Cầu trong suốt: Aegis ở nền bị chặn startService tới Termux dù đã có
 *  quyền RUN_COMMAND và FGS (đo thật 29/12/2026). Activity không hiển thị
 *  nội dung, gửi lệnh rồi đóng ngay. */
public class TermuxBridgeActivity extends Activity {
    private boolean sent = false;
    @Override protected void onResume() {
        super.onResume();
        if (sent) return;
        sent = true;
        try {
            String command = getIntent().getStringExtra("command");
            Intent intent = new Intent("com.termux.RUN_COMMAND");
            intent.setClassName("com.termux", "com.termux.app.RunCommandService");
            intent.putExtra("com.termux.RUN_COMMAND_PATH",
                    "/data/data/com.termux/files/usr/bin/bash");
            intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS",
                    new String[]{"-lc", command == null ? "" : command});
            intent.putExtra("com.termux.RUN_COMMAND_WORKDIR",
                    "/data/data/com.termux/files/home");
            intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
            intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
            startService(intent);
            NearRootManager.termuxBridgeResult = "ok";
        } catch (Exception e) {
            NearRootManager.termuxBridgeResult =
                    e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
