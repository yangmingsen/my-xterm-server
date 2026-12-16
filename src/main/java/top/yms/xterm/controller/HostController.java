package top.yms.xterm.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.yms.xterm.common.R;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.service.HostService;
import top.yms.xterm.vo.HostVO;

import java.util.List;

/**
 * SSH 主机会话管理
 */
@RestController
@RequestMapping("/api/hosts")
@RequiredArgsConstructor
public class HostController {

    private final HostService hostService;

    @GetMapping
    public R<List<HostVO>> list() {
        return R.ok(hostService.listMyHosts());
    }

    @PostMapping
    public R<HostVO> save(@Valid @RequestBody HostDTO dto) {
        return R.ok(hostService.saveHost(dto));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable String id) {
        hostService.deleteHost(id);
        return R.ok();
    }

}
