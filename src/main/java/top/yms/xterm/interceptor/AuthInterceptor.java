package top.yms.xterm.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import top.yms.xterm.common.R;
import top.yms.xterm.util.JwtUtil;
import top.yms.xterm.util.UserContext;

import java.util.Map;

/**
 * 认证拦截器：校验 JWT 并注入当前用户上下文
 * 放行 /api/auth/**；WebSocket 握手在 handler 内单独校验
 */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtUtil jwtUtil;
    private final ObjectMapper objectMapper;

    private static final String[] SKIP_PREFIXES = {"/api/auth/"};

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        for (String prefix : SKIP_PREFIXES) {
            if (path.startsWith(prefix)) return true;
        }

        String token = resolveToken(request);
        if (!StringUtils.hasText(token) || !jwtUtil.validateToken(token)) {
            writeUnauthorized(response, "未登录或登录已过期");
            return false;
        }

        Claims claims = jwtUtil.parseToken(token);
        UserContext.set(String.valueOf(claims.get("userId")), String.valueOf(claims.get("username")));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UserContext.clear();
    }

    private String resolveToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (StringUtils.hasText(auth)) {
            return auth.startsWith("Bearer ") ? auth.substring(7) : auth;
        }
        return request.getParameter("token");
    }

    private void writeUnauthorized(HttpServletResponse response, String msg) throws Exception {
        response.setStatus(401);
        response.setContentType("application/json;charset=UTF-8");
        R<Void> body = R.fail(401, msg);
        response.getWriter().write(objectMapper.writeValueAsString(
                Map.of("code", body.getCode(), "msg", body.getMsg(), "data", "")));
    }
}
