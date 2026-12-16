package top.yms.xterm.config;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import top.yms.xterm.entity.UserEntity;
import top.yms.xterm.mapper.UserMapper;

/**
 * 初始化默认管理员账号 admin / admin123
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserMapper userMapper;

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
    }
}
