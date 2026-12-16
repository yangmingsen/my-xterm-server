package top.yms.xterm.util;

/**
 * 分组相关常量与工具
 */
public final class GroupUtil {

    public static final String DEFAULT_GROUP_NAME = "未分组";

    /** 新注册用户内置根目录的默认名称 */
    public static final String USER_SESSIONS_GROUP_NAME = "用户会话";

    private GroupUtil() {
    }

    /**
     * 每个用户都有唯一的内置「未分组」根文件夹。
     * 使用固定 id 便于迁移旧数据、重建被删除的内置目录。
     */
    public static String defaultGroupId(String userId) {
        return "ungrouped_" + userId;
    }

    public static boolean isDefaultGroup(String groupId, String userId) {
        return defaultGroupId(userId).equals(groupId);
    }
}
