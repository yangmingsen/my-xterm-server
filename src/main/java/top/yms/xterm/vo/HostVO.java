package top.yms.xterm.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 主机会话返回视图（不含明文凭据，仅标记是否已配置凭据）
 */
@Data
public class HostVO {
    private String id;
    private String groupId;
    private String name;
    private String host;
    private Integer port;
    private String username;
    private String authType;
    private String encoding;
    private String color;
    private String remark;
    private Integer sortOrder;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 是否已配置密码 */
    private boolean hasPassword;

    /** 是否已配置私钥 */
    private boolean hasPrivateKey;
}
