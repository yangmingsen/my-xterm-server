package top.yms.xterm.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.yms.xterm.dto.LoginDTO;
import top.yms.xterm.dto.RegisterDTO;
import top.yms.xterm.entity.UserEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.mapper.UserMapper;
import top.yms.xterm.service.DefaultGroupInitializer;
import top.yms.xterm.service.UserService;
import top.yms.xterm.util.GroupUtil;
import top.yms.xterm.util.JwtUtil;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, UserEntity> implements UserService {

    private final JwtUtil jwtUtil;
    private final DefaultGroupInitializer defaultGroupInitializer;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    @Transactional
    public Map<String, Object> register(RegisterDTO dto) {
        String username = dto.getUsername().trim();
        long count = count(Wrappers.<UserEntity>lambdaQuery().eq(UserEntity::getUsername, username));
        if (count > 0) {
            throw new BusinessException(400, "用户名已存在");
        }

        UserEntity user = new UserEntity();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setNickname(dto.getNickname() != null && !dto.getNickname().isBlank() ? dto.getNickname() : username);
        user.setStatus(1);
        user.setRole("user");
        save(user);
        // 新用户分配内置根目录「用户会话」，否则无法正常建会话/分组
        defaultGroupInitializer.ensureDefaultGroup(user.getId(), GroupUtil.USER_SESSIONS_GROUP_NAME);
        return buildAuthResult(user);
    }

    @Override
    public Map<String, Object> login(LoginDTO dto) {
        UserEntity user = getOne(Wrappers.<UserEntity>lambdaQuery()
                .eq(UserEntity::getUsername, dto.getUsername().trim()));
        if (user == null || !passwordEncoder.matches(dto.getPassword(), user.getPassword())) {
            throw new BusinessException(401, "用户名或密码错误");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            throw new BusinessException(403, "账号已被禁用");
        }
        user.setLastLoginTime(LocalDateTime.now());
        updateById(user);
        return buildAuthResult(user);
    }

    private Map<String, Object> buildAuthResult(UserEntity user) {
        String token = jwtUtil.generateToken(user.getId(), user.getUsername());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", token);
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("id", user.getId());
        info.put("username", user.getUsername());
        info.put("nickname", user.getNickname());
        info.put("avatar", user.getAvatar());
        info.put("role", user.getRole());
        data.put("user", info);
        return data;
    }
}
