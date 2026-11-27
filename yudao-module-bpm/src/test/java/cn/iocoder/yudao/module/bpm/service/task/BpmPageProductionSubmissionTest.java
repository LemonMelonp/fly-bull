package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 原方案协议保持不变：共享地址不是合并分发身份，也不能绕过原校验。 */
class BpmPageProductionSubmissionTest {
    @Test void numericAndNormalCodesRequireBusinessAssociationRatherThanGuessingNames() {
        for (String code : List.of("123", "款号-2026/A", "AB1234567")) {
            assertEquals(code, BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", code), Set.of(code)));
            assertEquals("", BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", code), Set.of()));
            assertEquals(code, BpmStyleAssignmentService.pageMainStyleNo(
                    Map.of("styleName", code + "红色卫衣主拍（主）+配件搭配"), Set.of(code)));
        }
        assertEquals("", BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", "未知名称"), Set.of("123")));
        assertEquals("", BpmStyleAssignmentService.pageMainStyleNo(Map.of(), Set.of("123")));
        assertEquals("456", BpmStyleAssignmentService.pageMainStyleNo(Map.of("mainStyleNo", "456", "styleName", "123"), Set.of("123")));
    }

    @Test void customPageNodeWithoutBatchUsesOnlyResolvedSourceAndAlwaysSetsMode() {
        var service = new BpmStyleAssignmentService();
        var mapper = mock(cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper.class);
        var repository = mock(org.flowable.engine.RepositoryService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "batchMapper", mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "repositoryService", repository);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "businessStyleProviders",
                List.of((BpmBusinessStyleProvider) id -> Set.of("123", "AB-1234")));
        Task task = mock(Task.class);
        when(task.getProcessDefinitionId()).thenReturn("clothing_new_product:1");
        when(task.getTaskDefinitionKey()).thenReturn("custom_page");
        when(task.getProcessInstanceId()).thenReturn("instance");
        var model = new org.flowable.bpmn.model.BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        model.addProcess(process);
        var node = new org.flowable.bpmn.model.UserTask();
        node.setId("custom_page"); node.setName("页面制作"); process.addFlowElement(node);
        when(repository.getBpmnModel("clothing_new_product:1")).thenReturn(model);
        var form = new cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO();
        form.setFields(List.of("{\"type\":\"ClothingRetouchSubmission\",\"field\":\"output\",\"props\":{\"styleSourceField\":\"source\"}}"));
        service.scopeForm(task, form, new HashMap<>(), Map.of("source", Map.of("items", List.of(
                Map.of("styleId", "a", "styleName", "123"), Map.of("styleId", "b", "styleName", "123"),
                Map.of("styleId", "c", "styleName", "AB-1234"), Map.of("styleId", "d", "styleName", "未知")))));
        Map<?, ?> rule = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(form.getFields().get(0), Map.class);
        assertEquals("页面制作成果", rule.get("title"));
        assertEquals(true, ((Map<?, ?>) rule.get("props")).get("pageProduction"));
        assertEquals(Map.of("a", "123", "b", "123", "c", "AB-1234"), ((Map<?, ?>) rule.get("props")).get("pageProductionGroups"));
        service.scopeForm(task, form, new HashMap<>(Map.of("source", Map.of("items", List.of(Map.of("styleId", "leaked", "styleName", "123"))))), Map.of());
        rule = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(form.getFields().get(0), Map.class);
        assertEquals(true, ((Map<?, ?>) rule.get("props")).get("pageProduction"));
        assertEquals(Map.of(), ((Map<?, ?>) rule.get("props")).get("pageProductionGroups"));
    }

    @Test void screenshotNamesSurviveActualSubmissionFreezeAndShareMainCode() {
        var frozen = BpmStyleAssignmentService.approvedSubmissionSources(Map.of("items", List.of(
                Map.of("styleId", "a", "styleName", "JRN65653红色卫衣主拍（主）+JLB65396牛仔裤搭配", "retouchedImages", List.of("https://files/a")),
                Map.of("styleId", "b", "styleName", "JRN65653红色卫衣主拍（主）+JQG63130半裙搭配", "retouchedImages", List.of("https://files/b")))));
        assertEquals(Set.of("id", "styleId", "styleName", "retouchedImages"), frozen.get(0).keySet());
        assertEquals(List.of("JRN65653", "JRN65653"), frozen.stream().map(BpmStyleAssignmentService::pageMainStyleNo).toList());
        assertEquals("JRN65654", BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", "JRN65654红色卫衣主拍（主）+JQG63130半裙搭配")));
    }

    @Test void ambiguousNamesAndUnrelatedSourceFieldsNeverBecomeMainCodes() {
        for (String name : List.of("中文款号主拍（主）+JQG63130半裙搭配", "中文JRN65653主拍（主）+半裙搭配",
                "JRN65653A红色卫衣主拍（主）+半裙搭配", "JRN656530红色卫衣主拍（主）+半裙搭配",
                "JRN65653红色卫衣+JQG63130半裙搭配", "JRN65653红色卫衣（主）+半裙搭配",
                "JRN65653红色卫衣主拍（主）+JQG63130半裙主拍（主）", "未知名称")) {
            assertEquals("", BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", name,
                    "styleNo", "OTHER", "productCode", "OTHER", "mainClothing", "OTHER", "source", "OTHER")), name);
        }
        assertEquals("中文完整款号", BpmStyleAssignmentService.pageMainStyleNo(Map.of("mainStyleNo", "中文完整款号",
                "styleName", "JRN65653红色卫衣主拍（主）+JQG63130半裙搭配")));
        assertEquals("", BpmStyleAssignmentService.pageMainStyleNo(Map.of("mainStyleNo", Map.of("id", 1))));
    }

    @Test void mainStyleUsesExplicitFieldOrStrictLegacyMarkerOnly() {
        assertEquals("EXPLICIT", BpmStyleAssignmentService.pageMainStyleNo(Map.of("mainStyleNo", "EXPLICIT", "styleName", "JRN65653主款+JLB65396")));
        assertEquals("JRN65653", BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", "JRN65653主款+JQG63130")));
        for (String unknown : List.of("", "JRN65653+JLB65396", "主款", "未知名称")) {
            assertEquals("", BpmStyleAssignmentService.pageMainStyleNo(Map.of("styleName", unknown)));
        }
    }

    @Test void mainCodeSurvivesSanitizationAndApprovedSourceConversion() {
        var batch = batch();
        batch.getStylesJson().forEach(row -> row.put("mainStyleNo", "123"));
        var value = result("a", "b");
        BpmStyleAssignmentService.validateRetouchResult(batch, task(), value, rule(), true);
        assertEquals(List.of("123", "123"), BpmStyleAssignmentService.approvedSubmissionSources(value)
                .stream().map(row -> row.get("mainStyleNo")).toList());
    }

    @Test void sharedUploadPreservesEveryIdentityAndDownstreamSources() {
        Map<String, Object> value = result("a", "b");
        BpmStyleAssignmentService.validateRetouchResult(batch(), task(), value, rule(), true);
        var sources = BpmStyleAssignmentService.approvedSubmissionSources(value);
        assertEquals(List.of("a", "b"), sources.stream().map(row -> row.get("id")).toList());
        assertEquals(sources.get(0).get("retouchedImages"), sources.get(1).get("retouchedImages"));
        assertEquals("JRN65653主款+OTHER-a", sources.get(0).get("styleName"));
    }

    @Test void neverRelaxesMissingOrCrossPersonValidationForGroupingFlag() {
        for (String[] ids : List.of(new String[]{"a"}, new String[]{"a", "b", "c"}, new String[]{"a", "a"})) {
            Map<String, Object> value = result(ids);
            value.put("pageProductionGroups", Map.of("a", "JRN65653", "b", "JRN65653"));
            assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateRetouchResult(batch(), task(), value, rule(), true));
        }
    }

    private Task task() { Task task = mock(Task.class); when(task.getAssignee()).thenReturn("1"); return task; }
    private Map<String, Object> rule() { return Map.of("props", Map.of("imageLimit", 10)); }
    private BpmStyleAssignmentBatchDO batch() {
        List<Map<String, Object>> styles = new ArrayList<>();
        for (String id : List.of("a", "b", "c")) styles.add(new LinkedHashMap<>(Map.of("id", id, "styleName", "JRN65653主款+OTHER-" + id)));
        return new BpmStyleAssignmentBatchDO().setStylesJson(styles).setAssigneesJson(Map.of("a", 1L, "b", 1L, "c", 2L));
    }
    private Map<String, Object> result(String... ids) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String id : ids) items.add(new LinkedHashMap<>(Map.of("styleId", id, "styleName", "不可信标题", "retouchedImages", List.of("https://files.test/shared.png"))));
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "items", items));
    }
}