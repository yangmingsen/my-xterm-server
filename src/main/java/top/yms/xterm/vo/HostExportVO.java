package top.yms.xterm.vo;

import lombok.Data;

/**
 * 导出的单条会话配置。
 * 是否包含 password / privateKey / passphrase 明文由 session.export.include-credentials 控制。
 */
@Data
public class HostExportVO {

    /**
     * 该会话相对导出根文件夹的路径，用 "/" 分隔。
     * 根文件夹自身的会话为空字符串；子目录会话如 "生产环境/Web 服务器"。
     * 导入时据此在目标文件夹下重建相同的目录层级。
     */
    private String folderPath = "";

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
