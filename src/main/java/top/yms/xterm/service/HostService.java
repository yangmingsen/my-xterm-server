package top.yms.xterm.service;

import com.baomidou.mybatisplus.extension.service.IService;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.dto.SessionImportDTO;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.vo.HostVO;
import top.yms.xterm.vo.SessionExportVO;

import java.util.List;

public interface HostService extends IService<HostEntity> {

    /** 当前用户的会话列表（按用户隔离） */
    List<HostVO> listMyHosts();

    /** 保存会话（新增/编辑，凭据加密，归属当前用户） */
    HostVO saveHost(HostDTO dto);

    /** 删除会话（校验归属） */
    void deleteHost(String id);

    /** 移动会话到目标文件夹（只改归属，不动凭据） */
    void moveHost(String id, String groupId);

    /** 导出指定分组下的会话；groupId 为空表示未分组 */
    SessionExportVO exportSessions(String groupId);

    /** 批量导入会话到指定分组，返回成功导入条数 */
    int importSessions(SessionImportDTO dto);

    /** 根据 id 获取属于当前用户的会话实体（含解密凭据） */
    HostEntity getMyHost(String id);

    /** 根据 id + 显式 userId 获取会话（WebSocket 线程无 ThreadLocal 时使用） */
    HostEntity getMyHost(String id, String userId);
}
