package top.yms.xterm.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.xterm.config.SessionExportProperties;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.dto.SessionImportDTO;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.entity.HostGroupEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.mapper.HostGroupMapper;
import top.yms.xterm.mapper.HostMapper;
import top.yms.xterm.service.HostService;
import top.yms.xterm.util.AesUtil;
import top.yms.xterm.util.GroupUtil;
import top.yms.xterm.util.UserContext;
import top.yms.xterm.vo.HostExportVO;
import top.yms.xterm.vo.HostVO;
import top.yms.xterm.vo.SessionExportVO;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class HostServiceImpl extends ServiceImpl<HostMapper, HostEntity> implements HostService {

    private final AesUtil aesUtil;
    private final HostGroupMapper hostGroupMapper;
    private final SessionExportProperties exportProperties;

    @Override
    public List<HostVO> listMyHosts() {
        List<HostEntity> entities = list(Wrappers.<HostEntity>lambdaQuery()
                .eq(HostEntity::getUserId, UserContext.getUserId())
                .orderByAsc(HostEntity::getSortOrder)
                .orderByDesc(HostEntity::getCreateTime));
        return entities.stream().map(this::toVO).toList();
    }

    @Override
    public HostVO saveHost(HostDTO dto) {
        String userId = UserContext.getUserId();
        HostEntity entity;
        if (StringUtils.hasText(dto.getId())) {
            entity = getMyHost(dto.getId());
            if (entity == null) {
                throw new BusinessException(404, "会话不存在");
            }
        } else {
            entity = new HostEntity();
            entity.setUserId(userId);
        }

        // 分组现在都是真实文件夹：空 groupId 视为内置「未分组」
        String targetGroupId = StringUtils.hasText(dto.getGroupId())
                ? dto.getGroupId()
                : GroupUtil.defaultGroupId(userId);
        getMyGroup(targetGroupId);
        entity.setGroupId(targetGroupId);
        entity.setName(dto.getName());
        entity.setHost(dto.getHost());
        entity.setPort(dto.getPort() != null ? dto.getPort() : 22);
        entity.setUsername(dto.getUsername());
        entity.setAuthType(StringUtils.hasText(dto.getAuthType()) ? dto.getAuthType() : "password");
        entity.setEncoding(StringUtils.hasText(dto.getEncoding()) ? dto.getEncoding() : "UTF-8");
        entity.setColor(dto.getColor());
        entity.setRemark(dto.getRemark());
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);

        boolean keep = Boolean.TRUE.equals(dto.getKeepCredential());
        if (!keep) {
            entity.setPasswordEnc(aesUtil.encrypt(dto.getPassword()));
            entity.setPrivateKeyEnc(aesUtil.encrypt(dto.getPrivateKey()));
            entity.setPassphraseEnc(aesUtil.encrypt(dto.getPassphrase()));
        }

        saveOrUpdate(entity);
        return toVO(entity);
    }

    @Override
    public void deleteHost(String id) {
        HostEntity entity = getMyHost(id);
        if (entity == null) {
            throw new BusinessException(404, "会话不存在");
        }
        removeById(id);
    }

    @Override
    public void moveHost(String id, String groupId) {
        HostEntity entity = getMyHost(id);
        if (entity == null) {
            throw new BusinessException(404, "会话不存在");
        }
        // 校验目标文件夹归属；空 groupId 归一到内置根
        HostGroupEntity group = getMyGroup(groupId);
        entity.setGroupId(group.getId());
        updateById(entity);
    }

    @Override
    public SessionExportVO exportSessions(String groupId) {
        String userId = UserContext.getUserId();
        HostGroupEntity group = getMyGroup(groupId);

        // 导出当前文件夹及其所有子文件夹下的会话，并记录每条会话相对导出根的路径
        Set<String> groupIds = collectGroupIds(group.getId(), userId);
        Map<String, String> folderPaths = buildRelativeFolderPaths(groupIds, group.getId(), userId);
        var query = Wrappers.<HostEntity>lambdaQuery()
                .eq(HostEntity::getUserId, userId)
                .in(HostEntity::getGroupId, groupIds)
                .orderByAsc(HostEntity::getSortOrder)
                .orderByDesc(HostEntity::getCreateTime);

        List<HostExportVO> sessions = list(query).stream()
                .map(h -> toExportVO(h, folderPaths.getOrDefault(h.getGroupId(), "")))
                .toList();

        SessionExportVO vo = new SessionExportVO();
        vo.setGroupName(group.getName());
        vo.setIncludeCredentials(exportProperties.isIncludeCredentials());
        vo.setNote(exportProperties.isIncludeCredentials()
                ? "包含密码/私钥明文，请妥善保管此文件"
                : "出于安全考虑，不包含密码/私钥等凭据");
        // 子文件夹相对路径（含没有任何会话的空文件夹），导入时据此还原目录结构
        vo.setFolders(folderPaths.values().stream()
                .filter(StringUtils::hasText)
                .sorted()
                .toList());
        vo.setSessions(sessions);
        return vo;
    }

    @Override
    public int importSessions(SessionImportDTO dto) {
        String userId = UserContext.getUserId();
        // groupId 为空 = 空白区域导入到树根；非空 = 右键某文件夹导入到该文件夹下
        String rootId = StringUtils.hasText(dto.getGroupId()) ? getMyGroup(dto.getGroupId()).getId() : null;

        // 先重建文件夹结构（包括没有任何会话的空文件夹）
        if (dto.getFolders() != null) {
            for (String folderPath : dto.getFolders()) {
                if (StringUtils.hasText(folderPath)) {
                    resolveImportGroup(rootId, folderPath, userId);
                }
            }
        }
        if (dto.getSessions() == null) {
            return 0;
        }
        int count = 0;
        for (HostDTO item : dto.getSessions()) {
            if (item == null) {
                continue;
            }
            // 按会话携带的相对路径，在目标位置逐级查找/创建子目录
            String targetGroupId = resolveImportGroup(rootId, item.getFolderPath(), userId);
            HostEntity entity = new HostEntity();
            entity.setUserId(userId);
            entity.setGroupId(targetGroupId);
            entity.setName(item.getName());
            entity.setHost(item.getHost());
            entity.setPort(item.getPort() != null ? item.getPort() : 22);
            entity.setUsername(item.getUsername());
            entity.setAuthType(StringUtils.hasText(item.getAuthType()) ? item.getAuthType() : "password");
            entity.setEncoding(StringUtils.hasText(item.getEncoding()) ? item.getEncoding() : "UTF-8");
            entity.setColor(item.getColor());
            entity.setRemark(item.getRemark());
            entity.setSortOrder(item.getSortOrder() != null ? item.getSortOrder() : count);
            // 导入进来的凭据是明文，这里按原有规则加密落库
            entity.setPasswordEnc(aesUtil.encrypt(item.getPassword()));
            entity.setPrivateKeyEnc(aesUtil.encrypt(item.getPrivateKey()));
            entity.setPassphraseEnc(aesUtil.encrypt(item.getPassphrase()));
            save(entity);
            count++;
        }
        return count;
    }

    private HostGroupEntity getMyGroup(String groupId) {
        String userId = UserContext.getUserId();
        String targetId = (!StringUtils.hasText(groupId) || "__ungrouped__".equals(groupId))
                ? GroupUtil.defaultGroupId(userId)
                : groupId;
        HostGroupEntity group = hostGroupMapper.selectOne(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, targetId)
                .eq(HostGroupEntity::getUserId, userId));
        if (group == null) {
            throw new BusinessException(404, "分组不存在");
        }
        return group;
    }

    /**
     * 按导入会话携带的相对文件夹路径查找/创建目录，返回最终文件夹 id。
     * rootId 为空表示导入到树根：路径段挂在用户文件夹树的顶层，空路径的会话放入内置「未分组」；
     * rootId 非空表示右键某文件夹导入：路径段挂在该文件夹之下。
     * 路径用 "/" 分隔，最多 20 层，防止异常数据造成深链。
     */
    private String resolveImportGroup(String rootId, String folderPath, String userId) {
        String parentId = rootId;
        String finalId = rootId == null ? GroupUtil.defaultGroupId(userId) : rootId;
        if (!StringUtils.hasText(folderPath)) {
            return finalId;
        }
        int depth = 0;
        for (String raw : folderPath.split("/")) {
            String name = normalizeFolderName(raw);
            if (name == null) {
                continue;
            }
            if (++depth > 20) {
                break;
            }
            var query = Wrappers.<HostGroupEntity>lambdaQuery()
                    .eq(HostGroupEntity::getUserId, userId)
                    .eq(HostGroupEntity::getName, name)
                    .orderByAsc(HostGroupEntity::getSortOrder)
                    .last("limit 1");
            if (parentId == null) {
                query.isNull(HostGroupEntity::getParentId);
            } else {
                query.eq(HostGroupEntity::getParentId, parentId);
            }
            HostGroupEntity child = hostGroupMapper.selectOne(query);
            if (child == null) {
                child = new HostGroupEntity();
                child.setUserId(userId);
                child.setName(name);
                child.setParentId(parentId);
                child.setSortOrder(0);
                hostGroupMapper.insert(child);
            }
            parentId = child.getId();
            finalId = child.getId();
        }
        return finalId;
    }

    /** 清洗路径段：去空白、过滤 . / .. 与分隔符、限制长度 */
    private String normalizeFolderName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return null;
        }
        name = name.replace("/", "_").replace("\\", "_");
        return name.length() > 100 ? name.substring(0, 100) : name;
    }

    /** 收集目标文件夹及其所有后代 id，用于「从当前文件夹导出全部会话」 */
    private Set<String> collectGroupIds(String rootId, String userId) {
        List<HostGroupEntity> groups = hostGroupMapper.selectList(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getUserId, userId));
        Map<String, List<String>> children = groups.stream()
                .filter(g -> StringUtils.hasText(g.getParentId()))
                .collect(Collectors.groupingBy(
                        HostGroupEntity::getParentId,
                        Collectors.mapping(HostGroupEntity::getId, Collectors.toList())));

        Set<String> result = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            if (!result.add(id)) {
                continue;
            }
            stack.addAll(children.getOrDefault(id, List.of()));
        }
        return result;
    }

    /** 构建 groupId -> 相对导出根文件夹的路径映射：根为 ""，子目录用 "/" 分隔 */
    private Map<String, String> buildRelativeFolderPaths(Set<String> includedIds, String rootId, String userId) {
        List<HostGroupEntity> all = hostGroupMapper.selectList(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getUserId, userId));
        Map<String, List<HostGroupEntity>> children = all.stream()
                .filter(g -> StringUtils.hasText(g.getParentId()) && includedIds.contains(g.getId()))
                .collect(Collectors.groupingBy(HostGroupEntity::getParentId));

        Map<String, String> paths = new HashMap<>();
        paths.put(rootId, "");
        Deque<String> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            String parentPath = paths.get(id);
            for (HostGroupEntity child : children.getOrDefault(id, List.of())) {
                String childPath = parentPath.isEmpty() ? child.getName() : parentPath + "/" + child.getName();
                paths.put(child.getId(), childPath);
                stack.push(child.getId());
            }
        }
        return paths;
    }

    private HostExportVO toExportVO(HostEntity entity, String folderPath) {
        HostExportVO vo = new HostExportVO();
        vo.setFolderPath(folderPath == null ? "" : folderPath);
        vo.setName(entity.getName());
        vo.setHost(entity.getHost());
        vo.setPort(entity.getPort());
        vo.setUsername(entity.getUsername());
        vo.setAuthType(entity.getAuthType());
        vo.setEncoding(entity.getEncoding());
        vo.setColor(entity.getColor());
        vo.setRemark(entity.getRemark() == null ? "" : entity.getRemark());
        vo.setSortOrder(entity.getSortOrder());
        vo.setHasPassword(StringUtils.hasText(entity.getPasswordEnc()));
        vo.setHasPrivateKey(StringUtils.hasText(entity.getPrivateKeyEnc()));
        if (exportProperties.isIncludeCredentials()) {
            vo.setPassword(decryptOrEmpty(entity.getPasswordEnc()));
            vo.setPrivateKey(decryptOrEmpty(entity.getPrivateKeyEnc()));
            vo.setPassphrase(decryptOrEmpty(entity.getPassphraseEnc()));
        }
        return vo;
    }

    /** 导出凭据时把空值统一成空串，避免 JSON 里出现 null */
    private String decryptOrEmpty(String enc) {
        if (!StringUtils.hasText(enc)) {
            return "";
        }
        String plain = aesUtil.decrypt(enc);
        return plain == null ? "" : plain;
    }

    @Override
    public HostEntity getMyHost(String id) {
        return getMyHost(id, UserContext.getUserId());
    }

    @Override
    public HostEntity getMyHost(String id, String userId) {
        if (!StringUtils.hasText(id)) {
            return null;
        }
        return getOne(Wrappers.<HostEntity>lambdaQuery()
                .eq(HostEntity::getId, id)
                .eq(HostEntity::getUserId, userId));
    }

    private HostVO toVO(HostEntity entity) {
        HostVO vo = new HostVO();
        BeanUtils.copyProperties(entity, vo, "passwordEnc", "privateKeyEnc", "passphraseEnc");
        vo.setHasPassword(StringUtils.hasText(entity.getPasswordEnc()));
        vo.setHasPrivateKey(StringUtils.hasText(entity.getPrivateKeyEnc()));
        return vo;
    }
}
