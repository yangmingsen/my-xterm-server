package top.yms.xterm.config;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import top.yms.xterm.entity.UserEntity;
import top.yms.xterm.mapper.UserMapper;
import top.yms.xterm.service.DefaultGroupInitializer;

import java.util.List;

/**
 * 初始化默认管理员账号 admin / admin123，并为所有用户准备「未分组」根文件夹
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserMapper userMapper;
    private final DefaultGroupInitializer defaultGroupInitializer;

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
            defaultGroupInitializer.ensureDefaultGroup(user.getId());
        }
    }
}
