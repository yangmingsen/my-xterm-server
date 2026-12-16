package top.yms.xterm.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 会话导入导出配置
 */
@Data
@Component
@ConfigurationProperties(prefix = "session.export")
public class SessionExportProperties {

    /**
     * 导出 JSON 时是否包含密码/私钥明文。
     * true  = 可以直接导出后再导入，其他使用者拿到文件可能获得服务器密码，请妥善保管。
     * false = 仅导出会话配置，不包含凭据。
     */
    private boolean includeCredentials = true;
}
