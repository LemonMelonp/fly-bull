package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionDefinition;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionInputDefinition;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.web.core.util.WebFrameworkUtils.HEADER_TENANT_ID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BpmTaskActionServiceImplTest {

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    void shouldPropagateTenantHeaderToActionApi() {
        TenantContextHolder.setTenantId(1L);

        HttpHeaders headers = ReflectionTestUtils.invokeMethod(
                new BpmTaskActionServiceImpl(), "buildActionRequestHeaders");

        assertEquals("1", headers.getFirst(HEADER_TENANT_ID));
    }

    @Test
    void shouldExposeRemoteErrorInsteadOfReportingTypeMismatch() {
        BpmFormActionDefinition action = new BpmFormActionDefinition();
        action.setActionKey("generateCatImages");
        action.setOutputPath("$.data");

        ServiceException exception = assertThrows(ServiceException.class, () -> ReflectionTestUtils.invokeMethod(
                new BpmTaskActionServiceImpl(), "extractOutput",
                "{\"code\":400,\"msg\":\"请求的租户标识未传递\",\"data\":null}", action));

        assertTrue(exception.getMessage().contains("请求的租户标识未传递"));
    }

    @Test
    void shouldOnlyUseCurrentFormDataFieldsAsActionInput() {
        String fields = """
                {"type":"fcRow","children":[
                  {"type":"UploadImgs","field":"originalImages"},
                  {"type":"UploadImgs","field":"referenceImages"},
                  {"type":"FormInputSlot","field":"generatedImages"},
                  {"type":"FormActionButton","field":"generateButton"}
                ]}
                """;

        assertEquals(java.util.Set.of("originalImages", "referenceImages"),
                BpmFormSchemaUtils.extractDataFields(java.util.List.of(fields)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldBuildOnlyExplicitActionInputs() {
        BpmFormActionInputDefinition original = new BpmFormActionInputDefinition()
                .setInputKey("originalImages").setSourceType(BpmFormActionInputDefinition.SOURCE_FORM_COMPONENT)
                .setSourceField("originalField").setDataType("IMAGE_LIST").setRequired(true);
        BpmFormActionInputDefinition reference = new BpmFormActionInputDefinition()
                .setInputKey("referenceImages").setSourceType(BpmFormActionInputDefinition.SOURCE_FORM_COMPONENT)
                .setSourceField("referenceField").setDataType("IMAGE_LIST").setRequired(true);
        BpmFormActionDefinition action = new BpmFormActionDefinition();
        action.setActionKey("generateImages");
        action.setInputs(List.of(original, reference));
        BpmFormVersionDO version = new BpmFormVersionDO().setFields(List.of());
        Map<String, Object> formVariables = new LinkedHashMap<>();
        formVariables.put("historyImage", List.of("history.png"));
        formVariables.put("originalField", List.of("original.png"));
        formVariables.put("referenceField", List.of("reference.png"));

        Map<String, Object> result = ReflectionTestUtils.invokeMethod(new BpmTaskActionServiceImpl(),
                "buildActionInput", action, version, formVariables);

        assertEquals(Map.of("originalImages", List.of("original.png"),
                "referenceImages", List.of("reference.png")), result);
    }

    @Test
    void shouldRejectMissingRequiredActionInput() {
        BpmFormActionInputDefinition original = new BpmFormActionInputDefinition()
                .setInputKey("originalImages").setSourceType(BpmFormActionInputDefinition.SOURCE_FORM_COMPONENT)
                .setSourceField("originalField").setDataType("IMAGE_LIST").setRequired(true);
        BpmFormActionDefinition action = new BpmFormActionDefinition();
        action.setActionKey("generateImages");
        action.setInputs(List.of(original));

        ServiceException exception = assertThrows(ServiceException.class, () -> ReflectionTestUtils.invokeMethod(
                new BpmTaskActionServiceImpl(), "buildActionInput", action,
                new BpmFormVersionDO().setFields(List.of()), Map.of()));

        assertTrue(exception.getMessage().contains("originalImages"));
    }

    @Test
    void shouldDeserializeActionInputContractFromFormSchema() {
        String actionRule = """
                {"type":"FormActionButton","field":"generateButton","props":{
                  "actionKey":"generateImages","inputs":[
                    {"inputKey":"originalImages","sourceType":"FORM_COMPONENT",
                     "sourceField":"originalField","dataType":"IMAGE_LIST","required":true}
                  ],"outputKey":"result","outputDataType":"IMAGE_LIST"
                }}
                """;

        BpmFormActionDefinition action = BpmFormSchemaUtils.extractActions(List.of(actionRule))
                .get("generateImages");

        assertEquals(1, action.getInputs().size());
        assertEquals("originalField", action.getInputs().get(0).getSourceField());
    }

}
