package vn.hao.phonecontrol;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;

/** STT/TTS tùy chọn sau (Hào bỏ wake word 29/12/2026, nhập text là chính).
 *  Bản này báo trạng thái file; tích hợp sherpa-onnx khi không chậm mốc LLM. */
public final class VoiceEngine {
    private VoiceEngine() {}
    public static void start(Context ctx) {}
    public static void stop(Context ctx) {}
    public static File voiceDir(Context ctx) {
        File d = new File(ctx.getExternalFilesDir(null), "voice");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    public static JSONObject status(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("wakeWord", "removed_by_user");
        o.put("input", "text");
        File d = voiceDir(ctx);
        long bytes = 0; int files = 0;
        File[] list = d.listFiles();
        if (list != null) for (File f : list) if (f.isFile()) { bytes += f.length(); files++; }
        o.put("voiceFiles", files).put("voiceBytes", bytes);
        o.put("sttTts", files > 0 ? "files_present_not_wired" : "optional_later");
        return o;
    }
    public static JSONObject tts(Context ctx, JSONObject req) throws Exception {
        return new JSONObject().put("ok", false).put("error", "tts_optional_later");
    }
    public static JSONObject sttTest(Context ctx, JSONObject req) throws Exception {
        return new JSONObject().put("ok", false).put("error", "stt_optional_later");
    }
    public static JSONObject wakeTest(Context ctx, JSONObject req) throws Exception {
        return new JSONObject().put("ok", false).put("error", "wake_word_removed_by_user");
    }
}
