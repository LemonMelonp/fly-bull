package cn.iocoder.yudao.module.bpm.service.definition;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import static cn.iocoder.yudao.module.bpm.service.definition.BpmDefinitionPackageSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class BpmDefinitionPackageSupportTest {
    static final String XML = """
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
          xmlns:flowable="http://flowable.org/bpmn" xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI">
          <process id="old" name="旧流程"><userTask id="task_11" flowable:formKey="11"
            flowable:inputBindings='[{"sourceFormVersionId":12,"sourceNodeId":"task_11","sourceField":"11"}]'>
            <extensionElements><data><![CDATA[{"formVersionId":"12","userId":11}]]></data></extensionElements>
          </userTask></process><bpmndi:BPMNDiagram id="diagram"><bpmndi:BPMNPlane bpmnElement="old"/></bpmndi:BPMNDiagram>
        </definitions>
        """;

    @Test void rewriteOnlyVersionReferencesIncludingEncodedJson() {
        String data = JsonUtils.toJsonString(Map.of(
                "sourceFormVersionId", 11, "userId", 11, "field", "11",
                "nested", JsonUtils.toJsonString(Map.of("formVersionId", "12")),
                "fields", java.util.List.of(JsonUtils.toJsonString(Map.of(
                        "type", "inputSlot", "props", Map.of("sourceFormVersionId", 11))))));
        assertEquals(Set.of(11L, 12L), references(data));
        var rewritten = JsonUtils.parseTree(rewriteJson(data, Map.of(11L, 101L, 12L, 102L)));
        assertEquals(101, rewritten.get("sourceFormVersionId").asInt());
        assertEquals(11, rewritten.get("userId").asInt());
        assertEquals("11", rewritten.get("field").asText());
        assertEquals("102", JsonUtils.parseTree(rewritten.get("nested").asText()).get("formVersionId").asText());
        assertTrue(rewritten.get("fields").get(0).asText().contains("101"));
    }

    @Test void rewriteBpmnAttributesBindingsAndDiagramButKeepNodeIds() {
        assertEquals(Set.of(11L, 12L), xmlReferences(XML));
        String rewritten = rewriteXml(XML, Map.of(11L, 101L, 12L, 102L), "new_key", "新流程");
        assertEquals(Set.of(101L, 102L), xmlReferences(rewritten));
        assertTrue(rewritten.contains("id=\"new_key\""));
        assertTrue(rewritten.contains("bpmnElement=\"new_key\""));
        assertTrue(rewritten.contains("id=\"task_11\""));
        assertTrue(rewritten.contains("userId"));
        assertTrue(rewritten.contains("sourceField"));
    }

    @Test void refuseMissingMappingAndInvalidJson() {
        assertThrows(ServiceException.class, () -> rewriteXml(XML, Map.of(11L, 101L), "new", "新"));
        assertThrows(ServiceException.class, () -> rewriteJson("{\"formVersionId\":11}", Map.of()));
        assertThrows(ServiceException.class, () -> references("{broken"));
        assertThrows(ServiceException.class, () -> references(""));
    }

    @Test void refuseExternalEntitiesAndOverdeepXml() {
        String xml = "<!DOCTYPE definitions [<!ENTITY x SYSTEM 'file:///not-readable'>]>"
            + "<definitions xmlns='http://www.omg.org/spec/BPMN/20100524/MODEL'>&x;</definitions>";
        assertThrows(ServiceException.class, () -> xmlReferences(xml));
        assertThrows(ServiceException.class, () -> xmlReferences("<definitions>" + "<a>".repeat(130)
            + "</a>".repeat(130) + "</definitions>"));
    }
}
