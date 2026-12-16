package top.yms.xterm.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.yms.xterm.common.R;
import top.yms.xterm.dto.LoginDTO;
import top.yms.xterm.dto.RegisterDTO;
import top.yms.xterm.service.UserService;

import java.util.Map;

/**
 * 认证：注册 / 登录 / 当前用户信息
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;

    @PostMapping("/register")
    public R<Map<String, Object>> register(@Valid @RequestBody RegisterDTO dto) {
        return R.ok(userService.register(dto));
    }

    @PostMapping("/login")
    public R<Map<String, Object>> login(@Valid @RequestBody LoginDTO dto) {
        return R.ok(userService.login(dto));
    }

    /** 由拦截器注入上下文，返回当前用户简单信息 */
    @GetMapping("/me")
    public R<Map<String, Object>> me(@RequestAttribute(name = "userId", required = false) String userId) {
        return R.ok(Map.of("message", "ok"));
    }
}
