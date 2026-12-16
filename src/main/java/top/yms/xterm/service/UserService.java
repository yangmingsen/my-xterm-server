package top.yms.xterm.service;

import com.baomidou.mybatisplus.extension.service.IService;
import top.yms.xterm.dto.LoginDTO;
import top.yms.xterm.dto.RegisterDTO;
import top.yms.xterm.entity.UserEntity;

import java.util.Map;

public interface UserService extends IService<UserEntity> {

    /** 注册，返回 token 与用户信息 */
    Map<String, Object> register(RegisterDTO dto);

    /** 登录，返回 token 与用户信息 */
    Map<String, Object> login(LoginDTO dto);
}
