package vn.hao.phonecontrol;

import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Tải mô hình trực tiếp trên điện thoại qua Wi-Fi, song song theo range,
 *  resume bằng file .part + bitmap chunk trong bộ nhớ tiến trình. */
public final class ModelDownloader {
    private static final String[][] FILES = {
        {LocalModel.MODEL_NAME,
         "https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/main/Qwen3-4B-Instruct-2507-Q4_K_M.gguf",
         "2497281120"},
        {LocalModel.VLM_NAME,
         "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/Qwen3VL-2B-Instruct-Q4_K_M.gguf",
         "1107409952"},
        {LocalModel.MMPROJ_NAME,
         "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",
         "445053216"},
    };
    private static final int CHUNK = 8 * 1024 * 1024;
    private static final int THREADS = 8;
    public static volatile boolean running = false;
    public static volatile String currentFile = "";
    public static volatile long downloadedBytes = 0;
    public static volatile long totalBytes = 0;
    public static volatile String lastError = "";
    public static volatile long startedAt = 0;
    public static volatile long finishedAt = 0;
    private ModelDownloader() {}

    public static JSONObject status() throws Exception {
        return new JSONObject().put("downloading", running)
            .put("currentFile", currentFile)
            .put("downloadedBytes", downloadedBytes)
            .put("totalBytes", totalBytes)
            .put("percent", totalBytes > 0 ? downloadedBytes * 100 / totalBytes : 0)
            .put("lastError", lastError)
            .put("startedAt", startedAt).put("finishedAt", finishedAt);
    }
    public static JSONObject start(Context ctx) throws Exception {
        if (running) return status().put("ok", true).put("already", true);
        running = true; lastError = ""; finishedAt = 0;
        FloatingButton.event(ctx, "executing", "Đang tải mô hình Aegis", "", "", 0, 100, 0, "", 600000);
        startedAt = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            try {
                for (String[] f : FILES) {
                    File out = new File(LocalModel.modelDir(ctx), f[0]);
                    long size = Long.parseLong(f[2]);
                    if (out.exists() && out.length() == size) continue;
                    downloadFile(ctx, f[1], out, size);
                }
                FloatingButton.event(ctx, "done", "Đã tải mô hình Aegis", "", "", 100, 100, 100, "", 0);
                AppState.audit(ctx, "MODEL_DOWNLOAD_DONE", "");
                // Nạp LLM ngay khi tải xong nếu AI đang bật.
                if (LocalAgent.enabled) LocalModel.warmupAsync(ctx);
            } catch (Exception e) {
                lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
                FloatingButton.event(ctx, "stuck", "Tải mô hình bị kẹt", currentFile, "", 0, 100,
                        totalBytes > 0 ? (int)(downloadedBytes * 100 / totalBytes) : 0, lastError, 0);
                AppState.audit(ctx, "MODEL_DOWNLOAD_FAILED", lastError);
            } finally {
                running = false;
                finishedAt = System.currentTimeMillis();
            }
        }, "model-downloader");
        t.setDaemon(true); t.start();
        return status().put("ok", true);
    }
    private static void downloadFile(Context ctx, String url, File out, long size)
            throws Exception {
        currentFile = out.getName();
        FloatingButton.event(ctx, "executing", "Đang tải mô hình Aegis", currentFile, "", 0, 100, 0, "", 600000);
        totalBytes = size;
        File part = new File(out.getParent(), out.getName() + ".part");
        RandomAccessFile raf = new RandomAccessFile(part, "rw");
        if (raf.length() != size) raf.setLength(size);
        raf.close();
        int chunks = (int) ((size + CHUNK - 1) / CHUNK);
        // Chunk đã có dữ liệu khác 0 coi như đã tải (resume thô, kiểm size cuối).
        boolean[] done = new boolean[chunks];
        downloadedBytes = 0;
        try (RandomAccessFile check = new RandomAccessFile(part, "r")) {
            byte[] probe = new byte[4096];
            for (int i = 0; i < chunks; i++) {
                long off = (long) i * CHUNK;
                int len = (int) Math.min(CHUNK, size - off);
                check.seek(off + len - Math.min(4096, len));
                int n = check.read(probe, 0, Math.min(4096, len));
                boolean nonzero = false;
                for (int j = 0; j < n; j++) if (probe[j] != 0) { nonzero = true; break; }
                done[i] = nonzero;
                if (nonzero) downloadedBytes += len;
            }
        }
        AtomicInteger next = new AtomicInteger(0);
        AtomicReference<Exception> failure = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch latch = new CountDownLatch(THREADS);
        for (int w = 0; w < THREADS; w++) {
            pool.execute(() -> {
                try (RandomAccessFile file = new RandomAccessFile(part, "rw")) {
                    while (failure.get() == null) {
                        int i = next.getAndIncrement();
                        if (i >= chunks) break;
                        if (done[i]) continue;
                        long off = (long) i * CHUNK;
                        int len = (int) Math.min(CHUNK, size - off);
                        byte[] data = fetchRange(ctx, url, off, off + len - 1, len);
                        synchronized (file) {
                            file.seek(off); file.write(data);
                        }
                        downloadedBytes += len;
                        int pct = totalBytes > 0 ? (int)(downloadedBytes * 100 / totalBytes) : 0;
                        FloatingButton.event(ctx, "executing", "Đang tải mô hình Aegis",
                                currentFile, "", pct, 100, pct, "", 600000);
                    }
                } catch (Exception e) {
                    failure.compareAndSet(null, e);
                } finally { latch.countDown(); }
            });
        }
        latch.await();
        pool.shutdown();
        if (failure.get() != null) throw failure.get();
        if (part.length() != size) throw new IOException("size_mismatch " + part.length());
        if (out.exists()) out.delete();
        if (!part.renameTo(out)) throw new IOException("rename_failed");
        AppState.audit(ctx, "MODEL_DOWNLOADED", out.getName() + " " + size);
    }
    private static byte[] fetchRange(Context ctx, String url, long from, long to, int len)
            throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000); c.setReadTimeout(120000);
                c.setRequestProperty("Range", "bytes=" + from + "-" + to);
                c.setRequestProperty("User-Agent", "hao-phone-control/0.8");
                int code = c.getResponseCode();
                if (code != 206 && code != 200) throw new IOException("http_" + code);
                try (InputStream in = c.getInputStream()) {
                    byte[] data = new byte[len];
                    int off = 0;
                    while (off < len) {
                        int n = in.read(data, off, len - off);
                        if (n < 0) break;
                        off += n;
                    }
                    if (off != len) throw new IOException("short_read " + off + "/" + len);
                    return data;
                }
            } catch (Exception e) {
                last = e;
                if (attempt < 4) FloatingButton.event(ctx, "retrying", "Thử lại tải mô hình",
                        currentFile + " · lần " + (attempt + 2) + "/5", "", 0, 100,
                        totalBytes > 0 ? (int)(downloadedBytes * 100 / totalBytes) : 0,
                        e.getClass().getSimpleName(), 0);
                Thread.sleep(1000L * (attempt + 1));
            }
        }
        throw last;
    }
}
