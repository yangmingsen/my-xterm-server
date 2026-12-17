package top.yms.xterm.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import top.yms.xterm.websocket.AuthHandshakeInterceptor;
import top.yms.xterm.websocket.TerminalWebSocketHandler;
import top.yms.xterm.websocket.UploadProgressWebSocketHandler;

/**
 * WebSocket 配置
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final TerminalWebSocketHandler terminalWebSocketHandler;
    private final UploadProgressWebSocketHandler uploadProgressWebSocketHandler;
    private final AuthHandshakeInterceptor authHandshakeInterceptor;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(terminalWebSocketHandler, "/ws/terminal")
                .addInterceptors(authHandshakeInterceptor)
                .setAllowedOriginPatterns("*");

        registry.addHandler(uploadProgressWebSocketHandler, "/ws/upload-progress")
                .addInterceptors(authHandshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
