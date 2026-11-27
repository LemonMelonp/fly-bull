package cn.iocoder.yudao.module.clothing.service.launchnode;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.launchnode.ClothingLaunchNodeDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.launchnode.ClothingLaunchNodeMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.task.ClothingNodePlans;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;

@Service
public class ClothingLaunchNodeServiceImpl implements ClothingLaunchNodeService {
    private static final String STATUS_DRAFT = "DRAFT";
    private java.time.Clock clock = java.time.Clock.system(ZoneId.of("Asia/Shanghai"));
    @Resource private ClothingLaunchNodeMapper launchNodeMapper;
    @Resource private ClothingTaskMapper taskMapper;
    @Resource private ClothingTaskService taskService;
    @Resource private PlatformTransactionManager transactionManager;
    @Resource private FileApi fileApi;
    @Resource private AdminUserApi adminUserApi;

    @Override
    public ClothingLaunchNodePreviewRespVO preview(Long userId, List<ClothingLaunchNodeImportExcelVO> rows,
                                                   ClothingLaunchNodeImportReqVO request) {
        LocalDate importDate = prepare(rows, request);
        var response = new ClothingLaunchNodePreviewRespVO();
        response.setImportDate(importDate);
        response.setTotal(rows.size());
        var previews = new ArrayList<ClothingLaunchNodePreviewRespVO.Row>();
        for (var row : rows) {
            List<String> errors = new ArrayList<>(row.getErrors());
            List<Map<String, Object>> plans = row.getNodePlans();
            try {
                var existing = validateExisting(userId, StrUtil.trimToEmpty(row.getStyleNo()), request);
                plans = mergePlans(existing, plans);
            }
            catch (Exception ex) { errors.add(ex.getMessage()); }
            var item = new ClothingLaunchNodePreviewRespVO.Row();
            item.setSourceSheet(row.getSourceSheet());
            item.setSourceRow(row.getSourceRow());
            item.setStyleNo(row.getStyleNo());
            item.setDevelopmentSeason(row.getDevelopmentSeason());
            item.setCategoryName(row.getCategoryName());
            item.setMainPlatform(row.getMainPlatform());
            item.setVisualLevel(row.getVisualLevel());
            item.setImageCount(imageCount(row, "images"));
            item.setMatchingImageCount(imageCount(row, "matchingReference"));
            item.setSeriesImageCount(imageCount(row, "seriesImages"));
            item.setNodePlans(plans);
            item.setErrors(errors);
            item.setWarnings(row.getWarnings());
            previews.add(item);
        }
        response.setRows(previews);
        response.setValidCount((int) previews.stream().filter(row -> row.getErrors().isEmpty()).count());
        return response;
    }

    @Override
    public ClothingLaunchNodeImportRespVO importLaunchNodeList(Long userId, List<ClothingLaunchNodeImportExcelVO> rows,
                                                               ClothingLaunchNodeImportReqVO request) {
        prepare(rows, request);
        String batchNo = "LN" + DateUtil.format(LocalDateTime.now(), "yyyyMMddHHmmss")
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        var response = ClothingLaunchNodeImportRespVO.builder().batchNo(batchNo)
                .createStyleNos(new ArrayList<>()).updateStyleNos(new ArrayList<>())
                .failureStyleNos(new LinkedHashMap<>()).build();
        for (var row : rows) {
            String styleNo = StrUtil.trimToEmpty(row.getStyleNo());
            try {
                if (!row.getErrors().isEmpty()) throw new IllegalArgumentException(String.join("；", row.getErrors()));
                // 每行独立事务：任一写入失败，两张业务表均回滚；不影响其他行。
                ImportResult saved = transactionTemplate().execute(status -> saveRow(userId, row, request, batchNo));
                Objects.requireNonNull(saved);
                (saved.created() ? response.getCreateStyleNos() : response.getUpdateStyleNos()).add(styleNo);
            } catch (Exception ex) {
                String location = row.getSourceRow() == null ? "" : "工作表「" + row.getSourceSheet() + "」第" + row.getSourceRow() + "行：";
                response.getFailureStyleNos().merge(styleNo, location + StrUtil.blankToDefault(ex.getMessage(), "导入失败"),
                        (left, right) -> left + "；" + right);
            }
        }
        // 导入只保存草稿，补齐资料后由用户在任务管理中手动发起流程。
        return response;
    }

    private LocalDate prepare(List<ClothingLaunchNodeImportExcelVO> rows, ClothingLaunchNodeImportReqVO request) {
        if (rows == null || rows.isEmpty()) throw exception(LAUNCH_NODE_IMPORT_LIST_IS_EMPTY);
        LocalDate importDate = LocalDate.now(clock);
        if (request.getPreviewDate() != null && !importDate.equals(request.getPreviewDate())) {
            throw new cn.iocoder.yudao.framework.common.exception.ServiceException(400, "导入日期已变化，请重新解析预览后再导入");
        }
        List<Map<String, Object>> nodes = taskService.getPlanNodes();
        Map<String, Long> counts = new HashMap<>();
        for (var row : rows) counts.merge(StrUtil.trim(row.getStyleNo()), 1L, Long::sum);
        for (var row : rows) {
            if (row.getErrors() == null) row.setErrors(new ArrayList<>());
            row.setDevelopmentSeason(StrUtil.trim(row.getDevelopmentSeason()));
            row.setMainPlatform(defaultValue(row.getMainPlatform(), "天猫唯品"));
            row.setVisualLevel(defaultValue(row.getVisualLevel(), "NORMAL"));
            requireValue(row, row.getStyleNo(), "款号");
            requireValue(row, row.getDevelopmentSeason(), "开发年份季节");
            requireValue(row, row.getCategoryName(), "二级品类");
            requireValue(row, row.getMainPlatform(), "主推平台");
            requireValue(row, row.getVisualLevel(), "视觉重要层级");
            if (row.getListingTime() == null) row.getErrors().add("最早上新时间不能为空");
            if (row.getProductDeadline() == null) row.getErrors().add("商品要求货期不能为空");
            if (Boolean.TRUE.equals(request.getUpdateSupport())
                    && counts.getOrDefault(StrUtil.trim(row.getStyleNo()), 0L) > 1) {
                row.getErrors().add("更新模式下文件内款号重复，请保留一行，或取消更新以分别新增任务");
            }
            ClothingLaunchNodePlans.apply(row, nodes == null ? List.of() : nodes, importDate);
        }
        return importDate;
    }

    private ClothingTaskDO validateExisting(Long userId, String styleNo, ClothingLaunchNodeImportReqVO request) {
        // 默认始终新建，不能按款号复用任务、计划或扩展资料。
        if (!Boolean.TRUE.equals(request.getUpdateSupport())) return null;
        List<ClothingTaskDO> matches = taskMapper.selectStyleNoMatches(styleNo);
        if (matches.size() > 1) throw exception(LAUNCH_NODE_IMPORT_STYLE_NO_AMBIGUOUS, styleNo);
        ClothingTaskDO task = matches.isEmpty() ? null : matches.get(0);
        if (task != null) {
            if (!STATUS_DRAFT.equals(task.getBusinessStatus()) || task.getProcessInstanceId() != null) throw exception(TASK_NOT_DRAFT);
            if (task.getCreator() != null && !Objects.equals(task.getCreator(), String.valueOf(userId))) throw exception(TASK_ACCESS_DENIED);
        }
        return task;
    }

    private ImportResult saveRow(Long userId, ClothingLaunchNodeImportExcelVO row,
                                 ClothingLaunchNodeImportReqVO request, String batchNo) {
        String styleNo = row.getStyleNo().trim();
        var oldTask = validateExisting(userId, styleNo, request);
        boolean created = oldTask == null;
        // 在上传图片前校验计划，单行日期倒挂不得产生文件或业务写入。
        List<Map<String, Object>> plans = mergePlans(oldTask, row.getNodePlans());
        Map<String, Object> extension = new LinkedHashMap<>();
        if (oldTask != null && oldTask.getExtension() != null) extension.putAll(oldTask.getExtension());
        if (row.getExtension() != null) extension.putAll(row.getExtension());
        List<String> taskImages = null;
        if (row.getImageFiles() != null) {
            Map<String, String> uploaded = new HashMap<>();
            for (var group : row.getImageFiles().entrySet()) {
                List<String> urls = new ArrayList<>();
                for (var image : group.getValue()) {
                    String digest = cn.hutool.crypto.digest.DigestUtil.sha256Hex(image.content());
                    String url = uploaded.computeIfAbsent(digest, key -> fileApi.createFile(image.content(), image.name(), "clothing/task", image.contentType()));
                    if (StrUtil.isBlank(url)) throw new IllegalArgumentException("图片保存失败，请重新导入");
                    urls.add(url);
                }
                if ("images".equals(group.getKey())) taskImages = urls;
                else extension.put(group.getKey(), urls);
            }
        }
        extension.put("launchNodeBatchNo", batchNo);
        extension.put("launchNodeSourceStatus", created ? "IMPORTED" : "UPDATED");
        extension.put("launchNodeImportTime", LocalDateTime.now().toString());
        if (StrUtil.isNotBlank(row.getRemark())) extension.put("launchNodeRemark", row.getRemark());
        var task = new ClothingTaskDO().setId(oldTask == null ? null : oldTask.getId())
                .setStyleNo(styleNo).setDevelopmentSeason(row.getDevelopmentSeason()).setCategoryName(row.getCategoryName())
                .setVisualLevel(row.getVisualLevel()).setMainPlatform(row.getMainPlatform())
                .setListingTime(row.getListingTime()).setProductDeadline(row.getProductDeadline())
                .setImages(taskImages).setExtension(extension).setNodePlans(plans);
        if (oldTask == null) {
            var user = adminUserApi.getUser(userId);
            task.setDeptId(user == null ? null : user.getDeptId());
            task.setBusinessStatus(STATUS_DRAFT).setFrozen(false);
            taskMapper.insert(task);
        } else taskMapper.updateById(task);
        Map<String, Object> launchExtension = new LinkedHashMap<>();
        launchExtension.put("taskId", task.getId());
        launchExtension.put("sourceSheet", row.getSourceSheet());
        launchExtension.put("remark", row.getRemark());
        launchExtension.put("importTime", LocalDateTime.now().toString());
        var launch = new ClothingLaunchNodeDO()
                .setStyleNo(styleNo).setDevelopmentSeason(row.getDevelopmentSeason()).setCategoryName(row.getCategoryName())
                .setVisualLevel(row.getVisualLevel()).setMainPlatform(row.getMainPlatform())
                .setListingTime(row.getListingTime()).setProductDeadline(row.getProductDeadline())
                .setSourceRowNo(row.getSourceRow()).setBatchNo(batchNo).setSourceStatus(created ? "IMPORTED" : "UPDATED")
                .setImportMessage(created ? "导入成功" : "更新成功").setExtension(launchExtension);
        // 每行保留独立批次记录，不覆盖相同款号的其他任务或历史导入记录。
        launchNodeMapper.insert(launch);
        return new ImportResult(created);
    }

    private static List<Map<String, Object>> mergePlans(ClothingTaskDO task, List<Map<String, Object>> incoming) {
        Map<String, Map<String, Object>> plans = new LinkedHashMap<>();
        if (task != null && task.getNodePlans() != null) for (var old : task.getNodePlans()) {
            plans.put(Objects.toString(old.get("nodeKey"), Objects.toString(old.get("nodeName"))), new LinkedHashMap<>(old));
        }
        for (var next : incoming) {
            String key = Objects.toString(next.get("nodeKey"), Objects.toString(next.get("nodeName")));
            Map<String, Object> merged = plans.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
            // 旧草稿没有可靠的自动/手动标记；已填写任一端的计划整体保留，避免覆盖手工排期。
            boolean keepTimes = ClothingNodePlans.parseTime(merged.get("startTime")) != null
                    || ClothingNodePlans.parseTime(merged.get("endTime")) != null;
            next.forEach((field, value) -> {
                if (keepTimes && Set.of("startTime", "endTime").contains(field)) return;
                if (value != null || !merged.containsKey(field)) merged.put(field, value);
            });
        }
        for (var plan : plans.values()) {
            LocalDateTime start = ClothingNodePlans.parseTime(plan.get("startTime"));
            LocalDateTime end = ClothingNodePlans.parseTime(plan.get("endTime"));
            if (start != null && end != null && end.isBefore(start)) {
                throw new IllegalArgumentException("节点“" + plan.get("nodeName") + "”计划结束时间（" + plan.get("endTime")
                        + "）早于开始时间（" + plan.get("startTime") + "），请核对 Excel 日期与导入日期");
            }
        }
        return ClothingNodePlans.normalize(new ArrayList<>(plans.values()));
    }
    private static int imageCount(ClothingLaunchNodeImportExcelVO row, String field) {
        return row.getImageFiles() == null ? 0 : row.getImageFiles().getOrDefault(field, List.of()).size();
    }
    private static String defaultValue(String value, String fallback) {
        return StrUtil.trim(StrUtil.isBlank(value) ? fallback : value);
    }
    private static void requireValue(ClothingLaunchNodeImportExcelVO row, String value, String label) {
        if (StrUtil.isBlank(value)) row.getErrors().add(label + "不能为空，请填写 Excel 对应列");
    }
    private TransactionTemplate transactionTemplate() {
        var template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
    private record ImportResult(boolean created) { }
}
