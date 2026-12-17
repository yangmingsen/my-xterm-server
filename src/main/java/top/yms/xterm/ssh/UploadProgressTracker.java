package top.yms.xterm.ssh;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 上传进度跟踪：记录每个 uploadId 的总字节数与已写入远端 SFTP 的字节数。
 *
 * 同时支持两种消费方式：
 *  1. get(uploadId) 主动轮询（保留兼容）
 *  2. subscribe(uploadId, listener) 订阅推送——写入进度时主动通知，
 *     前端通过 WebSocket 实时接收，避免大文件上传时 HTTP 轮询被连接阻塞导致进度卡住。
 */
@Slf4j
@Component
public class UploadProgressTracker {

    /** 上传完成后保留进度的时间（秒），供迟到的订阅者读取最终状态 */
    private static final long RETAIN_SECONDS = 60;
    /** 推送节流间隔（毫秒）：避免每 16KB 写一块就推一条消息 */
    private static final long NOTIFY_INTERVAL_MS = 100;

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "upload-progress-cleaner");
        t.setDaemon(true);
        return t;
    });

    public UploadProgressTracker() {
        cleaner.scheduleAtFixedRate(this::sweep, 30, 30, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdown() {
        cleaner.shutdownNow();
    }

    /** 清理已完成且无订阅者的旧记录，防止内存泄漏 */
    private void sweep() {
        long now = System.currentTimeMillis();
        entries.forEach((id, e) -> {
            if (e.done && now - e.finishedAt > RETAIN_SECONDS * 1000L && e.listeners.isEmpty()) {
                entries.remove(id, e);
            }
        });
    }

    /** 订阅进度；订阅成功后立即推送一次当前快照，避免订阅前后的状态丢失 */
    public void subscribe(String uploadId, Consumer<Progress> listener) {
        if (uploadId == null || uploadId.isBlank() || listener == null) return;
        Entry e = entries.computeIfAbsent(uploadId, k -> new Entry());
        e.listeners.add(listener);
        safeAccept(listener, snapshot(e));
    }

    /** 取消订阅（WS 断开时调用） */
    public void unsubscribe(String uploadId, Consumer<Progress> listener) {
        if (uploadId == null || uploadId.isBlank() || listener == null) return;
        Entry e = entries.get(uploadId);
        if (e != null) e.listeners.remove(listener);
    }

    /** 开始一次上传 */
    public void start(String uploadId, long total) {
        if (uploadId == null || uploadId.isBlank()) return;
        Entry e = entries.computeIfAbsent(uploadId, k -> new Entry());
        e.total = total;
        e.written.set(0);
        e.done = false;
        e.finishedAt = 0;
        e.lastNotify = 0;
        notify(e, true);
    }

    /** 写入一段后累加进度，并节流推送给订阅者 */
    public void advance(String uploadId, long delta) {
        if (uploadId == null || uploadId.isBlank()) return;
        Entry e = entries.get(uploadId);
        if (e == null) return;
        e.written.addAndGet(delta);
        long now = System.currentTimeMillis();
        // 完成最后一段时强制推送，保证进度最终到达 100%
        boolean force = e.written.get() >= e.total;
        if (force || now - e.lastNotify >= NOTIFY_INTERVAL_MS) {
            e.lastNotify = now;
            notify(e, false);
        }
    }

    /** 查询进度（轮询兼容接口）；done=true 表示已结束或不存在 */
    public Progress get(String uploadId) {
        Entry e = (uploadId == null || uploadId.isBlank()) ? null : entries.get(uploadId);
        if (e == null) return new Progress(0, 0, true);
        return snapshot(e);
    }

    /** 上传结束（成功或失败）：标记 done 并推送最终进度，稍后由 sweep 清理 */
    public void finish(String uploadId) {
        if (uploadId == null || uploadId.isBlank()) return;
        Entry e = entries.get(uploadId);
        if (e == null) return;
        e.done = true;
        e.finishedAt = System.currentTimeMillis();
        notify(e, true);
    }

    /** 兼容旧调用名 */
    public void remove(String uploadId) {
        finish(uploadId);
    }

    private void notify(Entry e, boolean force) {
        Progress p = snapshot(e);
        for (Consumer<Progress> l : e.listeners) safeAccept(l, p);
    }

    private void safeAccept(Consumer<Progress> listener, Progress p) {
        try {
            listener.accept(p);
        } catch (Exception ex) {
            log.debug("推送上传进度失败: {}", ex.getMessage());
        }
    }

    private static Progress snapshot(Entry e) {
        return new Progress(e.total, e.written.get(), e.done);
    }

    public record Progress(long total, long written, boolean done) {}

    private static class Entry {
        volatile long total;
        final AtomicLong written = new AtomicLong();
        volatile boolean done;
        volatile long finishedAt;
        volatile long lastNotify;
        final CopyOnWriteArrayList<Consumer<Progress>> listeners = new CopyOnWriteArrayList<>();
    }
}
