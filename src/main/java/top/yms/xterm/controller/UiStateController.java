package top.yms.xterm.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.yms.xterm.common.R;
import top.yms.xterm.entity.UiStateEntity;
import top.yms.xterm.service.UiStateService;

import java.util.HashMap;
import java.util.Map;

/**
 * UI 工作状态同步：前端把 tab / 视图 / SFTP 路径序列化为 JSON 存服务端，
 * 换浏览器登录后从服务端拉回，实现跨设备/跨浏览器恢复。
 */
@RestController
@RequestMapping("/api/ui-state")
@RequiredArgsConstructor
public class UiStateController {

    private final UiStateService uiStateService;

    @GetMapping
    public R<Map<String, Object>> get() {
        UiStateEntity state = uiStateService.getMyState();
        Map<String, Object> data = new HashMap<>();
        if (state != null) {
            data.put("stateJson", state.getStateJson());
            data.put("savedAt", state.getSavedAt());
        }
        return R.ok(data);
    }

    @PostMapping
    public R<Void> save(@RequestBody Map<String, Object> body) {
        String stateJson = body.get("stateJson") == null ? null : String.valueOf(body.get("stateJson"));
        if (stateJson == null || stateJson.isBlank()) {
            return R.fail("stateJson 不能为空");
        }
        Object savedAt = body.get("savedAt");
        Long ts = savedAt instanceof Number ? ((Number) savedAt).longValue() : System.currentTimeMillis();
        uiStateService.saveMyState(stateJson, ts);
        return R.ok();
    }
}
