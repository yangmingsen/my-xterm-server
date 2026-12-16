package top.yms.xterm.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.yms.xterm.common.R;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.dto.SessionImportDTO;
import top.yms.xterm.service.HostService;
import top.yms.xterm.vo.HostVO;
import top.yms.xterm.vo.SessionExportVO;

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

    /** 移动会话到目标文件夹（拖拽用），groupId 为空表示内置根目录 */
    @PostMapping("/{id}/move")
    public R<Void> move(@PathVariable String id, @RequestParam(required = false) String groupId) {
        hostService.moveHost(id, groupId);
        return R.ok();
    }

    /** 导出某个分组下的会话；groupId 为空表示未分组 */
    @GetMapping("/export")
    public R<SessionExportVO> export(@RequestParam(required = false) String groupId) {
        return R.ok(hostService.exportSessions(groupId));
    }

    /** 批量导入会话到某个分组；groupId 为空表示未分组 */
    @PostMapping("/import")
    public R<Integer> importSessions(@Valid @RequestBody SessionImportDTO dto) {
        return R.ok(hostService.importSessions(dto));
    }

}
