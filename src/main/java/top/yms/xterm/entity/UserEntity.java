package top.yms.xterm.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 用户
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_user")
public class UserEntity extends BaseEntity {

    /** 用户名（登录账号，唯一） */
    private String username;

    /** BCrypt 密码哈希 */
    private String password;

    /** 昵称 */
    private String nickname;

    /** 头像（可选） */
    private String avatar;

    /** 是否启用 1-启用 0-禁用 */
    private Integer status;

    /** 角色 admin/user */
    private String role;

    private LocalDateTime lastLoginTime;
}
