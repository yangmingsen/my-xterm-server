package top.yms.xterm.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.yms.xterm.common.R;
import top.yms.xterm.dto.GroupDTO;
import top.yms.xterm.entity.HostGroupEntity;
import top.yms.xterm.service.HostGroupService;

import java.util.List;

/**
 * 会话分组管理
 */
@RestController
@RequestMapping("/api/groups")
@RequiredArgsConstructor
public class GroupController {

    private final HostGroupService groupService;

    @GetMapping
    public R<List<HostGroupEntity>> list() {
        return R.ok(groupService.listMyGroups());
    }

    @PostMapping
    public R<HostGroupEntity> save(@Valid @RequestBody GroupDTO dto) {
        return R.ok(groupService.saveGroup(dto));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable String id) {
        groupService.deleteGroup(id);
        return R.ok();
    }

    /** 移动文件夹到目标父目录下（拖拽用），parentId 为空表示移到树根 */
    @PostMapping("/{id}/move")
    public R<Void> move(@PathVariable String id, @RequestParam(required = false) String parentId) {
        groupService.moveGroup(id, parentId);
        return R.ok();
    }
}
