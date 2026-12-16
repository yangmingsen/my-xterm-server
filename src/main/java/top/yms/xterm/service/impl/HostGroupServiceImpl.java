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
import top.yms.xterm.util.UserContext;

import java.util.List;

@Service
@RequiredArgsConstructor
public class HostGroupServiceImpl extends ServiceImpl<HostGroupMapper, HostGroupEntity> implements HostGroupService {

    private final HostMapper hostMapper;

    @Override
    public List<HostGroupEntity> listMyGroups() {
        return list(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getUserId, UserContext.getUserId())
                .orderByAsc(HostGroupEntity::getSortOrder)
                .orderByAsc(HostGroupEntity::getCreateTime));
    }

    @Override
    public HostGroupEntity saveGroup(GroupDTO dto) {
        HostGroupEntity entity;
        if (StringUtils.hasText(dto.getId())) {
            entity = getOne(Wrappers.<HostGroupEntity>lambdaQuery()
                    .eq(HostGroupEntity::getId, dto.getId())
                    .eq(HostGroupEntity::getUserId, UserContext.getUserId()));
            if (entity == null) {
                throw new BusinessException(404, "分组不存在");
            }
        } else {
            entity = new HostGroupEntity();
            entity.setUserId(UserContext.getUserId());
        }
        entity.setName(dto.getName());
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        saveOrUpdate(entity);
        return entity;
    }

    @Override
    public void deleteGroup(String id) {
        HostGroupEntity entity = getOne(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, id)
                .eq(HostGroupEntity::getUserId, UserContext.getUserId()));
        if (entity == null) {
            throw new BusinessException(404, "分组不存在");
        }
        // 组内会话移至未分组
        hostMapper.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers.<HostEntity>lambdaUpdate()
                .eq(HostEntity::getGroupId, id)
                .set(HostEntity::getGroupId, null));
        removeById(id);
    }
}
