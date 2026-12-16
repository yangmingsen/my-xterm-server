package top.yms.xterm.vo;

import lombok.Data;

/**
 * 导出的单条会话配置。
 * 是否包含 password / privateKey / passphrase 明文由 session.export.include-credentials 控制。
 */
@Data
public class HostExportVO {

    private String name;
    private String host;
    private Integer port;
    private String username;
    private String authType;
    private String encoding;
    private String color;
    private String remark;
    private Integer sortOrder;

    /** 源会话是否已配置密码 */
    private boolean hasPassword;

    /** 源会话是否已配置私钥 */
    private boolean hasPrivateKey;

    /** 密码明文（仅开启明文导出时存在） */
    private String password;

    /** 私钥明文（仅开启明文导出时存在） */
    private String privateKey;

    /** 私钥口令明文（仅开启明文导出时存在） */
    private String passphrase;
}
