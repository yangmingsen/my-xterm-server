package top.yms.xterm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * SSH 主机会话配置
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_host")
public class HostEntity extends BaseEntity {

    /** 所属用户 id */
    private String userId;

    /** 分组 id（可为空 = 未分组） */
    private String groupId;

    /** 会话显示名称 */
    private String name;

    /** 主机地址 */
    private String host;

    /** SSH 端口 */
    private Integer port;

    /** 登录用户名 */
    private String username;

    /** 认证方式: password / key */
    private String authType;

    /** 加密后的密码（AES） */
    @TableField(value = "password_enc")
    private String passwordEnc;

    /** 加密后的私钥（AES） */
    @TableField(value = "private_key_enc")
    private String privateKeyEnc;

    /** 加密后的私钥口令（AES） */
    @TableField(value = "passphrase_enc")
    private String passphraseEnc;

    /** 字符编码，默认 UTF-8 */
    private String encoding;

    /** 标签颜色 */
    private String color;

    /** 备注 */
    private String remark;

    /** 排序号 */
    private Integer sortOrder;
}
