package top.yms.xterm.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import top.yms.xterm.ssh.UploadProgressTracker;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 上传进度 WebSocket 处理器：把后端写入远端 SFTP 的真实进度实时推送给前端。
 *
 * 使用独立 WS 连接，避免大文件上传时 HTTP 轮询请求被浏览器 keep-alive 连接阻塞、
 * 导致进度卡在 40% 的问题。
 *
 * 连接地址：ws://.../ws/upload-progress?token=xxx&uploadId=xxx
 *
 * 服务端 -> 客户端：
 *   {"type":"progress","total":12345,"written":6789,"done":false}
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UploadProgressWebSocketHandler extends TextWebSocketHandler {

    private final UploadProgressTracker tracker;
    private final ObjectMapper objectMapper;

    /** 每个连接绑定的 uploadId 与监听器，断开时用于取消订阅 */
    private final Map<String, Sub> subs = new ConcurrentHashMap<>();

    private static class Sub {
        final String uploadId;
        final Consumer<UploadProgressTracker.Progress> listener;
        final Object sendLock = new Object();
        Sub(String uploadId, Consumer<UploadProgressTracker.Progress> listener) {
            this.uploadId = uploadId;
            this.listener = listener;
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String uploadId = queryParam(session.getUri(), "uploadId");
        if (uploadId == null || uploadId.isBlank()) {
            log.warn("上传进度 WS 缺少 uploadId，关闭连接: {}", session.getId());
            closeQuietly(session);
            return;
        }
        Sub sub = new Sub(uploadId, p -> send(session, p));
        subs.put(session.getId(), sub);
        tracker.subscribe(uploadId, sub.listener);
        log.debug("上传进度 WS 建立: session={}, uploadId={}", session.getId(), uploadId);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        // 客户端心跳，回一个 pong 保持连接
        sendRaw(session, Map.of("type", "pong"));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Sub sub = subs.remove(session.getId());
        if (sub != null) {
            tracker.unsubscribe(sub.uploadId, sub.listener);
            log.debug("上传进度 WS 关闭: session={}, uploadId={}", session.getId(), sub.uploadId);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        closeQuietly(session);
    }

    private void send(WebSocketSession session, UploadProgressTracker.Progress p) {
        sendRaw(session, Map.of(
                "type", "progress",
                "total", p.total(),
                "written", p.written(),
                "done", p.done()
        ));
    }

    private void sendRaw(WebSocketSession session, Object payload) {
        Sub sub = subs.get(session.getId());
        Object lock = sub != null ? sub.sendLock : session;
        synchronized (lock) {
            if (!session.isOpen()) return;
            try {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsBytes(payload)));
            } catch (Exception e) {
                log.debug("推送上传进度消息失败: {}", e.getMessage());
            }
        }
    }

    private void closeQuietly(WebSocketSession session) {
        try { session.close(); } catch (Exception ignored) { }
    }

    private static String queryParam(URI uri, String name) {
        if (uri == null || uri.getQuery() == null) return null;
        for (String pair : uri.getQuery().split("&")) {
            int i = pair.indexOf('=');
            if (i > 0 && pair.substring(0, i).equals(name)) {
                return java.net.URLDecoder.decode(pair.substring(i + 1), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
