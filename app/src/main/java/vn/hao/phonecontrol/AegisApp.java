package vn.hao.phonecontrol;

import android.app.Application;

/** Entry sớm nhất mọi process: cài CrashGuard trước Activity/
 *  Service/Trợ năng để crash khi tắt/bật đều có bằng chứng bền. */
public class AegisApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        CrashGuard.install(this);
    }
}
