package top.yms.xterm.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.xterm.dto.GroupDTO;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.entity.HostGroupEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.mapper.HostGroupMapper;
import top.yms.xterm.mapper.HostMapper;
import top.yms.xterm.service.HostGroupService;
import top.yms.xterm.util.GroupUtil;
import top.yms.xterm.util.UserContext;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class HostGroupServiceImpl extends ServiceImpl<HostGroupMapper, HostGroupEntity> implements HostGroupService {

    private final HostMapper hostMapper;

    @Override
    public List<HostGroupEntity> listMyGroups() {
        String userId = UserContext.getUserId();
        List<HostGroupEntity> groups = list(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getUserId, userId)
                .orderByAsc(HostGroupEntity::getSortOrder)
                .orderByAsc(HostGroupEntity::getCreateTime));
        groups.forEach(g -> g.setBuiltin(GroupUtil.isDefaultGroup(g.getId(), userId)));
        return groups;
    }

    @Override
    public HostGroupEntity saveGroup(GroupDTO dto) {
        String userId = UserContext.getUserId();
        HostGroupEntity entity;
        if (StringUtils.hasText(dto.getId())) {
            entity = getOne(Wrappers.<HostGroupEntity>lambdaQuery()
                    .eq(HostGroupEntity::getId, dto.getId())
                    .eq(HostGroupEntity::getUserId, userId));
            if (entity == null) {
                throw new BusinessException(404, "分组不存在");
            }
        } else {
            entity = new HostGroupEntity();
            entity.setUserId(userId);
        }

        String parentId = normalizeParentId(dto.getParentId());
        validateParent(parentId, entity.getId(), userId);

        entity.setName(dto.getName());
        entity.setParentId(parentId);
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        saveOrUpdate(entity);
        entity.setBuiltin(GroupUtil.isDefaultGroup(entity.getId(), userId));
        return entity;
    }

    @Override
    public void deleteGroup(String id) {
        String userId = UserContext.getUserId();
        HostGroupEntity group = getOne(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, id)
                .eq(HostGroupEntity::getUserId, userId));
        if (group == null) {
            throw new BusinessException(404, "分组不存在");
        }

        Set<String> ids = collectWithDescendants(id, userId);
        String defaultId = GroupUtil.defaultGroupId(userId);

        // 子目录里的会话一并移到「未分组」
        hostMapper.update(null, Wrappers.<HostEntity>lambdaUpdate()
                .in(HostEntity::getGroupId, ids)
                .set(HostEntity::getGroupId, defaultId));

        if (GroupUtil.isDefaultGroup(id, userId)) {
            // 内置「未分组」不允许被真正删除：只清掉子目录并重置自身，保证树根永远存在
            Set<String> children = new LinkedHashSet<>(ids);
            children.remove(defaultId);
            if (!children.isEmpty()) {
                removeByIds(children);
            }
            update(null, Wrappers.<HostGroupEntity>lambdaUpdate()
                    .eq(HostGroupEntity::getId, defaultId)
                    .eq(HostGroupEntity::getUserId, userId)
                    .set(HostGroupEntity::getName, GroupUtil.DEFAULT_GROUP_NAME)
                    .set(HostGroupEntity::getParentId, null)
                    .set(HostGroupEntity::getSortOrder, -1));
            return;
        }

        removeByIds(ids);
    }

    private String normalizeParentId(String parentId) {
        return StringUtils.hasText(parentId) ? parentId : null;
    }

    /** 校验父目录归属，并阻止把文件夹挂到自己或自己的后代下面形成环 */
    private void validateParent(String parentId, String selfId, String userId) {
        if (!StringUtils.hasText(parentId)) {
            return;
        }
        if (parentId.equals(selfId)) {
            throw new BusinessException(400, "父文件夹不能是自身");
        }
        if (getOne(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, parentId)
                .eq(HostGroupEntity::getUserId, userId)) == null) {
            throw new BusinessException(404, "父文件夹不存在");
        }

        Set<String> visited = new HashSet<>();
        String cursor = parentId;
        while (StringUtils.hasText(cursor)) {
            if (!visited.add(cursor) || cursor.equals(selfId)) {
                throw new BusinessException(400, "不能把文件夹移动到自己的子目录中");
            }
            HostGroupEntity current = getOne(Wrappers.<HostGroupEntity>lambdaQuery()
                    .eq(HostGroupEntity::getId, cursor)
                    .eq(HostGroupEntity::getUserId, userId));
            cursor = current == null ? null : current.getParentId();
        }
    }

    /** 收集目标文件夹及其所有后代 id */
    private Set<String> collectWithDescendants(String rootId, String userId) {
        List<HostGroupEntity> all = list(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getUserId, userId));
        Map<String, List<String>> children = all.stream()
                .filter(g -> StringUtils.hasText(g.getParentId()))
                .collect(Collectors.groupingBy(
                        HostGroupEntity::getParentId,
                        Collectors.mapping(HostGroupEntity::getId, Collectors.toList())));

        Set<String> result = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            if (!result.add(id)) {
                continue;
            }
            stack.addAll(new ArrayList<>(children.getOrDefault(id, List.of())));
        }
        return result;
    }
}
