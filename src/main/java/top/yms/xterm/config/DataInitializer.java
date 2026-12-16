package top.yms.xterm.config;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.entity.HostGroupEntity;
import top.yms.xterm.entity.UserEntity;
import top.yms.xterm.mapper.HostGroupMapper;
import top.yms.xterm.mapper.HostMapper;
import top.yms.xterm.mapper.UserMapper;
import top.yms.xterm.util.GroupUtil;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 初始化默认管理员账号 admin / admin123
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserMapper userMapper;
    private final HostGroupMapper groupMapper;
    private final HostMapper hostMapper;

    @Override
    public void run(String... args) {
        Long count = userMapper.selectCount(Wrappers.<UserEntity>lambdaQuery()
                .eq(UserEntity::getUsername, "admin"));
        if (count == null || count == 0) {
            UserEntity admin = new UserEntity();
            admin.setUsername("admin");
            admin.setPassword(new BCryptPasswordEncoder().encode("admin123"));
            admin.setNickname("管理员");
            admin.setStatus(1);
            admin.setRole("admin");
            userMapper.insert(admin);
            log.info("已初始化默认管理员账号: admin / admin123");
        }

        // 为每个用户准备真实的「未分组」根文件夹，并把历史 null groupId 的会话迁移进去
        List<UserEntity> users = userMapper.selectList(Wrappers.<UserEntity>lambdaQuery());
        if (users == null) return;
        for (UserEntity user : users) {
            ensureDefaultGroup(user.getId());
        }
    }

    private void ensureDefaultGroup(String userId) {
        String defaultId = GroupUtil.defaultGroupId(userId);
        Long groupCount = groupMapper.selectCount(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, defaultId)
                .eq(HostGroupEntity::getUserId, userId));
        if (groupCount == null || groupCount == 0) {
            HostGroupEntity group = new HostGroupEntity();
            group.setId(defaultId);
            group.setUserId(userId);
            group.setName(GroupUtil.DEFAULT_GROUP_NAME);
            group.setParentId(null);
            group.setSortOrder(-1);
            LocalDateTime now = LocalDateTime.now();
            group.setCreateTime(now);
            group.setUpdateTime(now);
            groupMapper.insert(group);
            log.info("已初始化用户 {} 的未分组根文件夹", userId);
        } else {
            // 兼容旧数据：确保内置根目录始终在根层级且未被逻辑删除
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
