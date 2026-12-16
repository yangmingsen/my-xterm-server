package top.yms.xterm.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 主机会话 保存请求（凭据字段传明文，后端加密存储）
 */
@Data
public class HostDTO {
    private String id;
    private String groupId;

    @NotBlank(message = "会话名称不能为空")
    private String name;

    @NotBlank(message = "主机地址不能为空")
    private String host;

    private Integer port;

    @NotBlank(message = "登录用户名不能为空")
    private String username;

    /** 认证方式: password / key */
    private String authType;

    /** 密码明文（authType=password） */
    private String password;

    /** 私钥明文（authType=key） */
    private String privateKey;

    /** 私钥口令明文 */
    private String passphrase;

    private String encoding;
    private String color;
    private String remark;
    private Integer sortOrder;

    /** 是否保留原有凭据（编辑时若密码为空则不覆盖） */
    private Boolean keepCredential;
}
