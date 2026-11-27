package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.dept.DeptSaveReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkSyncRespVO;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.user.UserSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.*;
import cn.iocoder.yudao.module.system.dal.dataobject.social.SocialClientDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.dept.DeptMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dept.UserPostMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dingtalk.*;
import cn.iocoder.yudao.module.system.dal.mysql.social.SocialClientMapper;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.module.system.service.dingtalk.DingtalkApiClient.SafeFailure;
import static cn.iocoder.yudao.module.system.service.dingtalk.DingtalkApiClient.CorpMismatchFailure;

/** 仅单向同步，不删除、不禁用、不授予角色、不创建登录绑定。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DingtalkSyncService {
    private final SocialClientMapper socialClientMapper;
    private final DingtalkUserBindMapper userBindMapper;
    private final DingtalkDeptBindMapper deptBindMapper;
    private final DeptMapper deptMapper;
    private final UserPostMapper userPostMapper;
    private final AdminUserService userService;
    private final DeptService deptService;
    private final DingtalkApiClient api;
    private final DingtalkProperties properties;
    private final Validator validator;
    private final PlatformTransactionManager transactionManager;
    private final RedissonClient redissonClient;

    public DingtalkSyncRespVO sync(DingtalkReqVO.Sync req) {
        return locked(req, () -> {
            enabledDept(req.getRootDeptId());
            DingtalkApiClient.Session session = session(req);
            DingtalkSyncRespVO result = new DingtalkSyncRespVO();
            Map<Long, Long> mapped = new LinkedHashMap<>();
            visit(session, req.getCorpId(), 1L, null, req.getRootDeptId(), 0,
                    new HashSet<>(), mapped, result);
            Set<String> visitedUsers = new HashSet<>();
            for (Long remoteDept : mapped.keySet()) {
                syncDepartmentUsers(session, req.getCorpId(), remoteDept, mapped, visitedUsers, result);
            }
            result.setCorpVerification(session.verification());
            return result;
        });
    }

    private void visit(DingtalkApiClient.Session session, String corp, Long remoteId, Long parent,
                       Long root, int depth, Set<Long> visited, Map<Long, Long> mapped, DingtalkSyncRespVO result) {
        if (remoteId == null || remoteId <= 0 || !visited.add(remoteId)) {
            deptFailure(result, remoteId, "部门编号无效或出现重复、循环引用，已停止该子树");
            return;
        }
        if (depth > properties.getMaxDepth() || visited.size() > properties.getMaxDepartments()) {
            deptFailure(result, remoteId, "部门遍历超过安全限制，已停止该子树");
            return;
        }
        try {
            JSONObject remote = session.department(remoteId);
            if (parent != null && !parent.equals(remote.getLong("parent_id"))) {
                throw new SafeFailure("钉钉部门父级不一致，已停止该子树");
            }
            Long local = atomic(() -> saveDept(corp, remoteId, parent == null ? null : mapped.get(parent), root, remote));
            mapped.put(remoteId, local);
            result.setDeptSuccessCount(result.getDeptSuccessCount() + 1);
        } catch (CorpMismatchFailure ex) {
            throw ex;
        } catch (SafeFailure ex) {
            deptFailure(result, remoteId, ex.getMessage());
            return;
        } catch (Exception ex) {
            log.warn("钉钉部门校验或保存失败，远端部门编号={}，异常类型={}", remoteId, ex.getClass().getSimpleName());
            deptFailure(result, remoteId, "部门校验、同名冲突或保存失败，已停止该子树");
            return;
        }
        try {
            JSONArray children = session.call("/topapi/v2/department/listsub", JSONUtil.createObj().set("dept_id", remoteId))
                    .getJSONArray("result");
            if (children == null) {
                throw new SafeFailure("钉钉子部门响应缺失");
            }
            for (int i = 0; i < children.size(); i++) {
                JSONObject child = children.getJSONObject(i);
                visit(session, corp, child.getLong("dept_id"), remoteId, root, depth + 1, visited, mapped, result);
            }
        } catch (CorpMismatchFailure ex) {
            throw ex;
        } catch (SafeFailure ex) {
            deptFailure(result, remoteId, ex.getMessage());
        } catch (Exception ex) {
            deptFailure(result, remoteId, "子部门读取失败，未继续未读取的子树");
        }
    }

    private Long saveDept(String corp, Long remoteId, Long parent, Long root, JSONObject remote) {
        DingtalkDeptBindDO bind = deptBindMapper.findRemote(corp, remoteId);
        Long localId;
        if (remoteId == 1L) {
            enabledDept(root);
            if (bind != null && !root.equals(bind.getDeptId())) {
                throw new SafeFailure("根部门已有不同映射，禁止覆盖");
            }
            localId = root; // 指定根的名称、父级、状态保持原样。
        } else {
            enabledDept(parent);
            DeptDO existing = bind == null ? null : enabledDept(bind.getDeptId());
            // 防止手工映射到祖先后造成错误挂载或循环。
            if (existing != null && (existing.getId().equals(parent)
                    || deptService.getParentDeptList(parent).stream().anyMatch(d -> d.getId().equals(existing.getId())))) {
                throw new SafeFailure("本地部门层级冲突");
            }
            DeptSaveReqVO vo = existing == null ? new DeptSaveReqVO() : BeanUtils.toBean(existing, DeptSaveReqVO.class);
            vo.setName(remote.getStr("name"));
            vo.setParentId(parent);
            if (existing == null) {
                vo.setSort(0);
                vo.setStatus(0);
            }
            DeptDO sameName = deptMapper.selectByParentIdAndName(parent, vo.getName());
            if (sameName != null && (existing == null || !sameName.getId().equals(existing.getId()))) {
                throw new SafeFailure("本地同名部门需要管理员手工映射");
            }
            validate(vo);
            if (existing == null) {
                localId = deptService.createDept(vo);
            } else {
                deptService.updateDept(vo);
                localId = existing.getId();
            }
        }
        if (bind == null) {
            assertDeptFree(corp, remoteId, localId);
            bind = new DingtalkDeptBindDO();
            bind.setCorpId(corp);
            bind.setDingtalkDeptId(remoteId);
            bind.setDeptId(localId);
            bind.setLastSyncTime(LocalDateTime.now());
            deptBindMapper.insert(bind);
        } else {
            bind.setLastSyncTime(LocalDateTime.now());
            deptBindMapper.updateById(bind);
        }
        return localId;
    }

    private void syncDepartmentUsers(DingtalkApiClient.Session session, String corp, Long dept,
                                     Map<Long, Long> mapped, Set<String> seen, DingtalkSyncRespVO result) {
        long cursor = 0;
        Set<Long> cursors = new HashSet<>();
        try {
            for (int page = 0; page < properties.getMaxPagesPerDepartment(); page++) {
                if (!cursors.add(cursor)) {
                    throw new SafeFailure("钉钉用户分页循环");
                }
                JSONObject data = session.call("/topapi/v2/user/list", JSONUtil.createObj()
                        .set("dept_id", dept).set("cursor", cursor).set("size", 100)).getJSONObject("result");
                if (data == null || data.getJSONArray("list") == null) {
                    throw new SafeFailure("钉钉用户列表缺失");
                }
                JSONArray list = data.getJSONArray("list");
                for (int i = 0; i < list.size(); i++) {
                    JSONObject remote = list.getJSONObject(i);
                    String userid = remote.getStr("userid");
                    if (StrUtil.isBlank(userid) || userid.length() > 128) {
                        result.getUserFailures().add(new DingtalkSyncRespVO.Failure("未知", "钉钉用户编号无效"));
                        continue;
                    }
                    if (!seen.add(userid)) {
                        continue;
                    }
                    try {
                        atomic(() -> { saveUser(corp, remote, mapped); return null; });
                        result.setUserSuccessCount(result.getUserSuccessCount() + 1);
                    } catch (CorpMismatchFailure ex) {
                        throw ex;
                    } catch (SafeFailure ex) {
                        result.getUserFailures().add(new DingtalkSyncRespVO.Failure(safeId(userid), ex.getMessage()));
                    } catch (Exception ex) {
                        result.getUserFailures().add(new DingtalkSyncRespVO.Failure(safeId(userid),
                                "用户字段校验、配额、映射冲突或保存失败"));
                    }
                }
                if (!Boolean.TRUE.equals(data.getBool("has_more"))) {
                    return;
                }
                Long next = data.getLong("next_cursor");
                if (next == null || next < 0) {
                    throw new SafeFailure("钉钉用户分页游标无效");
                }
                cursor = next;
            }
            throw new SafeFailure("用户分页超过安全限制");
        } catch (CorpMismatchFailure ex) {
            throw ex;
        } catch (Exception ex) {
            result.getUserFailures().add(new DingtalkSyncRespVO.Failure("部门:" + dept,
                    "部门用户列表读取失败或超过分页限制，结果可能不完整"));
        }
    }

    private void saveUser(String corp, JSONObject remote, Map<Long, Long> mapped) {
        String userid = remote.getStr("userid");
        List<Long> departments = remote.getJSONArray("dept_id_list") == null ? Collections.emptyList()
                : remote.getJSONArray("dept_id_list").toList(Long.class);
        if (departments.isEmpty() || departments.stream().anyMatch(id -> id == null || !mapped.containsKey(id))) {
            throw new SafeFailure("用户部门映射不完整，本轮不更新该用户");
        }
        Long primary = departments.stream().filter(Objects::nonNull).filter(mapped::containsKey)
                .min(Long::compareTo).map(mapped::get).orElseThrow(() -> new SafeFailure("用户没有已映射部门"));
        enabledDept(primary);
        DingtalkUserBindDO bind = userBindMapper.findRemote(corp, userid);
        AdminUserDO old = bind == null ? null : userService.getUser(bind.getUserId());
        if (bind != null && (old == null || !TenantContextHolder.getRequiredTenantId().equals(old.getTenantId()))) {
            throw new SafeFailure("映射对应的本地用户不存在，禁止自动重建");
        }
        UserSaveReqVO vo = old == null ? new UserSaveReqVO() : BeanUtils.toBean(old, UserSaveReqVO.class);
        // 当前没有账号来源字段，只能按旧版自动账号模式判定，不能精确追溯创建来源。
        boolean migrateLegacy = old != null && old.getUsername() != null
                && old.getUsername().matches("dt[a-f0-9]{28}");
        String name = StrUtil.trim(remote.getStr("name"));
        if (old == null || migrateLegacy) {
            if (StrUtil.isBlank(name)) {
                throw new SafeFailure("钉钉姓名为空，无法创建或迁移姓名账号");
            }
            AdminUserDO sameName = userService.getUserByUsername(name);
            if (sameName != null && (old == null || !sameName.getId().equals(old.getId()))) {
                throw new SafeFailure("姓名对应的本地账号已存在，请管理员人工修改账号，不自动合并");
            }
            vo.setUsername(name);
        }
        if (old == null) {
            vo.setPassword("123456");
            vo.setPostIds(Collections.emptySet());
        } else {
            vo.setPassword(null);
            // 关联表是岗位关系的最终来源，避免历史主表数据不一致时误删岗位。
            vo.setPostIds(userPostMapper.selectListByUserId(old.getId()).stream()
                    .map(p -> p.getPostId()).collect(Collectors.toSet()));
        }
        vo.setDeptId(primary);
        if (StrUtil.isNotBlank(name)) vo.setNickname(name);
        if (StrUtil.isNotBlank(remote.getStr("mobile"))) vo.setMobile(remote.getStr("mobile"));
        if (StrUtil.isNotBlank(remote.getStr("email"))) vo.setEmail(remote.getStr("email"));
        if (StrUtil.isNotBlank(remote.getStr("avatar"))) vo.setAvatar(remote.getStr("avatar"));
        if (vo.getAvatar() != null && vo.getAvatar().length() > 512) throw new SafeFailure("用户头像超长");
        validate(vo);
        Long local;
        if (old == null) {
            local = userService.createUser(vo); // 复用租户配额、手机号与邮箱唯一性校验。
        } else {
            userService.updateUser(vo);
            local = old.getId();
            if (migrateLegacy) {
                userService.updateUserPassword(local, "123456");
            }
        }
        if (bind == null) {
            assertUserFree(corp, userid, local);
            bind = new DingtalkUserBindDO();
            bind.setCorpId(corp);
            bind.setDingtalkUserid(userid);
            bind.setUserId(local);
        }
        String unionId = remote.getStr("unionid");
        if (StrUtil.isNotBlank(unionId)) {
            if (unionId.length() > 128) throw new SafeFailure("钉钉联合编号超长");
            bind.setUnionId(unionId);
        }
        bind.setDeptIds(JSONUtil.toJsonStr(departments));
        bind.setLastSyncTime(LocalDateTime.now());
        if (bind.getId() == null) userBindMapper.insert(bind); else userBindMapper.updateById(bind);
    }

    public void bindUser(DingtalkReqVO.BindUser req) {
        locked(req, () -> {
            JSONObject remote = session(req).user(req.getDingtalkUserId());
            atomic(() -> {
                AdminUserDO local = userService.getUser(req.getLocalUserId());
                if (local == null || !TenantContextHolder.getRequiredTenantId().equals(local.getTenantId())) {
                    throw new SafeFailure("当前租户本地用户不存在");
                }
                assertUserFree(req.getCorpId(), req.getDingtalkUserId(), req.getLocalUserId());
                if (userBindMapper.findRemote(req.getCorpId(), req.getDingtalkUserId()) == null) {
                    DingtalkUserBindDO bind = new DingtalkUserBindDO();
                    bind.setCorpId(req.getCorpId());
                    bind.setUserId(req.getLocalUserId());
                    bind.setDingtalkUserid(req.getDingtalkUserId());
                    String unionId = remote.getStr("unionid");
                    if (unionId != null && unionId.length() > 128) throw new SafeFailure("钉钉联合编号超长");
                    bind.setUnionId(unionId);
                    bind.setDeptIds(JSONUtil.toJsonStr(remote.getJSONArray("dept_id_list")));
                    // 手工绑定不更新本地资料，lastSyncTime 保持空。
                    userBindMapper.insert(bind);
                }
                return null;
            });
            return null;
        });
    }

    public void bindDept(DingtalkReqVO.BindDept req) {
        locked(req, () -> {
            session(req).department(req.getDingtalkDeptId());
            atomic(() -> {
                enabledDept(req.getLocalDeptId());
                assertDeptFree(req.getCorpId(), req.getDingtalkDeptId(), req.getLocalDeptId());
                if (deptBindMapper.findRemote(req.getCorpId(), req.getDingtalkDeptId()) == null) {
                    DingtalkDeptBindDO bind = new DingtalkDeptBindDO();
                    bind.setCorpId(req.getCorpId());
                    bind.setDeptId(req.getLocalDeptId());
                    bind.setDingtalkDeptId(req.getDingtalkDeptId());
                    deptBindMapper.insert(bind);
                }
                return null;
            });
            return null;
        });
    }

    private DingtalkApiClient.Session session(DingtalkReqVO req) {
        SocialClientDO client = DingtalkClientResolver.client(properties, socialClientMapper, req.getClientId());
        return api.open(client, req.getCorpId());
    }

    private DeptDO enabledDept(Long id) {
        DeptDO dept = id == null ? null : deptService.getDept(id);
        if (dept == null || !TenantContextHolder.getRequiredTenantId().equals(dept.getTenantId())
                || !Integer.valueOf(0).equals(dept.getStatus())) throw new SafeFailure("当前租户本地部门不存在或未启用");
        return dept;
    }

    private void assertUserFree(String corp, String remote, Long local) {
        DingtalkUserBindDO a = userBindMapper.findRemote(corp, remote), b = userBindMapper.findLocal(corp, local);
        if ((a != null && !local.equals(a.getUserId())) || (b != null && !remote.equals(b.getDingtalkUserid()))) {
            throw new SafeFailure("用户已有其他映射，禁止抢占或覆盖");
        }
    }

    private void assertDeptFree(String corp, Long remote, Long local) {
        DingtalkDeptBindDO a = deptBindMapper.findRemote(corp, remote), b = deptBindMapper.findLocal(corp, local);
        if ((a != null && !local.equals(a.getDeptId())) || (b != null && !remote.equals(b.getDingtalkDeptId()))) {
            throw new SafeFailure("部门已有其他映射，禁止抢占或覆盖");
        }
    }

    private <T> T atomic(Supplier<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> work.get());
    }

    private <T> T locked(DingtalkReqVO req, Supplier<T> work) {
        validate(req);
        // 同一租户串行化所有企业的本地账号/部门写入；看门狗自动续期，不使用固定租约。
        RLock lock = redissonClient.getLock("system:dingtalk:sync:" + TenantContextHolder.getRequiredTenantId());
        boolean acquired = false;
        try {
            acquired = lock.tryLock();
            if (!acquired) throw new SafeFailure("当前租户正在同步或绑定，请稍后重试");
            Long clientId = DingtalkClientResolver.defaultClient(properties, req.getClientId());
            String corpId = DingtalkClientResolver.corp(properties, clientId, req.getCorpId());
            req.setClientId(clientId);
            req.setCorpId(corpId);
            return work.get();
        } catch (SafeFailure ex) {
            throw ex;
        } catch (Exception ex) {
            throw new SafeFailure("钉钉同步或绑定失败，请检查配置、映射和存储服务");
        } finally {
            if (acquired) {
                try {
                    if (lock.isHeldByCurrentThread()) lock.unlock();
                } catch (Exception ex) {
                    // 不覆盖已提交结果或原异常，也不输出可能含敏感内容的异常对象。
                    log.error("钉钉同步锁释放失败，请检查存储服务");
                }
            }
        }
    }

    private void validate(Object vo) {
        if (!validator.validate(vo).isEmpty()) throw new SafeFailure("同步字段不符合本地校验约束");
    }

    private static String safeId(String id) {
        return id.matches("[a-zA-Z0-9_.@-]{1,128}") ? id : "编号格式异常";
    }

    private static void deptFailure(DingtalkSyncRespVO result, Long id, String message) {
        result.getDeptFailures().add(new DingtalkSyncRespVO.Failure(String.valueOf(id), message));
    }
}