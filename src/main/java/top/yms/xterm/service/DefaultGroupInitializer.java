package top.yms.xterm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.entity.HostGroupEntity;
import top.yms.xterm.mapper.HostGroupMapper;
import top.yms.xterm.mapper.HostMapper;
import top.yms.xterm.util.GroupUtil;

import java.time.LocalDateTime;

/**
 * 为用户准备内置「未分组」根文件夹。启动时批量初始化、注册新用户时单个初始化。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DefaultGroupInitializer {

    private final HostGroupMapper groupMapper;
    private final HostMapper hostMapper;

    /** 用默认名称（未分组）初始化内置根目录，供启动时为老用户补齐 */
    public void ensureDefaultGroup(String userId) {
        ensureDefaultGroup(userId, GroupUtil.DEFAULT_GROUP_NAME);
    }

    /** 用指定名称初始化内置根目录，供新注册用户使用「用户会话」 */
    public void ensureDefaultGroup(String userId, String name) {
        String defaultId = GroupUtil.defaultGroupId(userId);
        Long groupCount = groupMapper.selectCount(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, defaultId)
                .eq(HostGroupEntity::getUserId, userId));
        if (groupCount == null || groupCount == 0) {
            HostGroupEntity group = new HostGroupEntity();
            group.setId(defaultId);
            group.setUserId(userId);
            group.setName(name);
            group.setParentId(null);
            group.setSortOrder(-1);
            LocalDateTime now = LocalDateTime.now();
            group.setCreateTime(now);
            group.setUpdateTime(now);
            groupMapper.insert(group);
            log.info("已初始化用户 {} 的未分组根文件夹", userId);
        } else {
            // 兼容：确保内置根目录始终在根层级且未被逻辑删除
            groupMapper.update(null, Wrappers.<HostGroupEntity>lambdaUpdate()
                    .eq(HostGroupEntity::getId, defaultId)
                    .eq(HostGroupEntity::getUserId, userId)
                    .set(HostGroupEntity::getParentId, null)
                    .set(HostGroupEntity::getDeleted, 0));
        }

        // 历史会话 groupId 为 NULL 或空串的，归到「未分组」
        hostMapper.update(null, Wrappers.<HostEntity>lambdaUpdate()
                .eq(HostEntity::getUserId, userId)
                .and(w -> w.isNull(HostEntity::getGroupId).or().eq(HostEntity::getGroupId, ""))
                .set(HostEntity::getGroupId, defaultId));
    }
}
