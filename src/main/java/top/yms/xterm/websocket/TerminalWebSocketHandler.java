package top.yms.xterm.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import top.yms.xterm.ssh.SshSessionManager;
import top.yms.xterm.ssh.TerminalSession;
import top.yms.xterm.util.UserContext;

import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 终端 WebSocket 处理器。
 *
 * 客户端 -> 服务端:
 *   {"type":"open","hostId":"..."}              建立 SSH 连接
 *   {"type":"input","data":"<base64>"}          键盘输入
 *   {"type":"resize","cols":120,"rows":30}      窗口尺寸
 *   {"type":"ping"}                              心跳
 *
 * 服务端 -> 客户端:
 *   {"type":"opened","terminalId":"..."}         连接成功
 *   {"type":"data","data":"<base64>"}            终端输出
 *   {"type":"error","message":"..."}             错误
 *   {"type":"closed"}                             连接关闭
 *   {"type":"pong"}                               心跳响应
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalWebSocketHandler extends TextWebSocketHandler {

    private final SshSessionManager sessionManager;
    private final ObjectMapper objectMapper;

    /** 每个 ws 连接绑定的状态 */
    private static final String ATTR_USER_ID = "userId";
    private final Map<String, WsState> states = new ConcurrentHashMap<>();

    private static class WsState {
        volatile String terminalId;
        volatile String userId;
        final AtomicReference<Object> sendLock = new AtomicReference<>();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        WsState state = new WsState();
        state.userId = String.valueOf(session.getAttributes().getOrDefault(ATTR_USER_ID, ""));
        states.put(session.getId(), state);
        log.debug("终端 WS 连接建立: {}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        WsState state = states.get(session.getId());
        if (state == null) return;
        try {
            Map<String, Object> msg = objectMapper.readValue(message.getPayload(), Map.class);
            String type = String.valueOf(msg.get("type"));
            switch (type) {
                case "open" -> handleOpen(session, state, String.valueOf(msg.get("hostId")));
                case "input" -> handleInput(state, msg);
                case "resize" -> handleResize(state, msg);
                case "ping" -> send(session, state, Map.of("type", "pong"));
                default -> send(session, state, Map.of("type", "error", "message", "未知消息类型: " + type));
            }
        } catch (Exception e) {
            log.error("处理终端消息异常: {}", e.getMessage(), e);
            send(session, state, Map.of("type", "error", "message", "服务端异常: " + e.getMessage()));
        }
    }

    private void handleOpen(WebSocketSession session, WsState state, String hostId) {
        String terminalId = sessionManager.open(hostId, state.userId);
        state.terminalId = terminalId;
        TerminalSession terminal = sessionManager.get(terminalId);
        if (terminal == null) {
            send(session, state, Map.of("type", "error", "message", "会话创建失败"));
            return;
        }
        terminal.startReadLoop(
                bytes -> {
                    try {
                        String b64 = Base64.getEncoder().encodeToString(bytes);
                        send(session, state, Map.of("type", "data", "data", b64));
                    } catch (Exception e) {
                        log.debug("推送终端数据失败: {}", e.getMessage());
                    }
                },
                () -> {
                    try {
                        send(session, state, Map.of("type", "closed"));
                    } catch (Exception ignored) {}
                }
        );
        send(session, state, Map.of("type", "opened", "terminalId", terminalId));
        log.info("终端已打开: session={} terminal={} user={}", session.getId(), terminalId, state.userId);
    }

    private void handleInput(WsState state, Map<String, Object> msg) throws IOException {
        TerminalSession terminal = getTerminal(state);
        if (terminal == null) return;
        Object dataObj = msg.get("data");
        if (dataObj == null) return;
        String data = String.valueOf(dataObj);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (Exception e) {
            bytes = data.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        terminal.write(bytes);
    }

    private void handleResize(WsState state, Map<String, Object> msg) {
        TerminalSession terminal = getTerminal(state);
        if (terminal == null) return;
        try {
            int cols = ((Number) msg.get("cols")).intValue();
            int rows = ((Number) msg.get("rows")).intValue();
            terminal.resize(cols, rows);
        } catch (Exception ignored) {}
    }

    private TerminalSession getTerminal(WsState state) {
        if (state.terminalId == null) return null;
        TerminalSession t = sessionManager.get(state.terminalId);
        if (t != null && !t.isClosed()) return t;
        return null;
    }

    /** 线程安全发送（读循环在虚拟线程，open/error 在 WS 线程） */
    private synchronized void send(WebSocketSession session, WsState state, Map<String, Object> payload) {
        try {
            if (session.isOpen()) {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsBytes(payload)));
            }
        } catch (Exception e) {
            log.debug("WS 发送失败: {}", e.getMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        WsState state = states.remove(session.getId());
        if (state != null && state.terminalId != null) {
            sessionManager.close(state.terminalId, state.userId);
            log.info("终端 WS 关闭: session={} terminal={}", session.getId(), state.terminalId);
        }
        UserContext.clear();
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("终端 WS 传输错误: {}", exception.getMessage());
        afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
    }
}
