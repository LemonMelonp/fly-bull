package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import org.flowable.bpmn.converter.BpmnXMLConverter;
import org.flowable.bpmn.model.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ClothingNodePageConfigTest {
    @Test void claimIsOptionalAndPublishedSnapshotRoundTrips() {
        var config = config("claim"); assertFalse(config.getRequireClaim());
        config.setRequireClaim(true).setFilters(List.of("claimStatus"))
                .setColumns(List.of("id", "claimStatus", "claimedAt", "processingDuration"));
        assertDoesNotThrow(() -> config.validate("work"));
        var restored = ClothingNodePageConfig.read(BpmnModelUtils.getBpmnModel(
                new BpmnXMLConverter().convertToXML(model("work", config)))).get(0).config();
        assertTrue(restored.getRequireClaim());
        assertThrows(ServiceException.class, () -> config.setShowHandle(false).validate("work"));
    }
    static ClothingNodePageConfig config(String code) {
        return new ClothingNodePageConfig().setEnabled(true).setPageCode(code).setTitle("配置测试页面").setParentMenuId(1L);
    }
    static BpmnModel model(String nodeKey, ClothingNodePageConfig config) {
        BpmnModel model = new BpmnModel();
        org.flowable.bpmn.model.Process process = new org.flowable.bpmn.model.Process();
        process.setId("clothing_new_product"); model.addProcess(process);
        UserTask task = new UserTask(); task.setId(nodeKey); task.setName("任意新增用户节点");
        ExtensionElement extension = new ExtensionElement();
        extension.setName("clothingNodePage"); extension.setNamespace("http://flowable.org/bpmn"); extension.setNamespacePrefix("flowable");
        extension.setElementText(JsonUtils.toJsonString(config)); task.addExtensionElement(extension); process.addFlowElement(task);
        return model;
    }
    @Test void generationStatusIsOptionalAndAllowed() {
        var old = config("old");
        assertFalse(old.getColumns().contains("aiGenerationStatus"));
        var next = config("next").setColumns(List.of("id", "aiGenerationStatus"));
        assertDoesNotThrow(() -> next.validate("Activity_image"));
    }
    @Test void nodeStatusFilterAndColumnRoundTripWithoutChangingExistingSelections() {
        var config = config("status").setFilters(List.of("processStatus", "nodeStatus"))
                .setColumns(List.of("id", "businessStatus", "nodeStatus"));
        config.validate("Activity_review");
        var parsed = ClothingNodePageConfig.read(BpmnModelUtils.getBpmnModel(
                new BpmnXMLConverter().convertToXML(model("Activity_review", config)))).get(0).config();
        assertEquals(config.getFilters(), parsed.getFilters());
        assertEquals(config.getColumns(), parsed.getColumns());
        var legacy = config("legacy").setFilters(List.of("processStatus")).setColumns(List.of("id", "businessStatus"));
        var old = ClothingNodePageConfig.read(model("Activity_review", legacy)).get(0).config();
        assertEquals(legacy.getFilters(), old.getFilters());
        assertEquals(legacy.getColumns(), old.getColumns());
    }
    @Test void supportsArbitraryNodeAndRoundTripsXml() {
        var config = config("new-review"); config.validate("Activity_new_2026");
        var bpmn = BpmnModelUtils.getBpmnModel(new BpmnXMLConverter().convertToXML(model("Activity_new_2026", config)));
        var pages = ClothingNodePageConfig.read(bpmn);
        assertEquals(1, pages.size()); assertEquals("Activity_new_2026", pages.get(0).nodeKey());
        assertEquals("new-review", pages.get(0).config().getPageCode());
    }
    @Test void disabledConfigurationDoesNotCreatePage() {
        assertTrue(ClothingNodePageConfig.read(model("AnyUserTask", config("test").setEnabled(false))).isEmpty());
    }
    @Test void validatesWhitelistAndStableIdentity() {
        assertThrows(ServiceException.class, () -> config("../admin").validate("AnyUserTask"));
        assertThrows(ServiceException.class, () -> config("test").setColumns(List.of("illegal-field")).validate("AnyUserTask"));
        assertThrows(ServiceException.class, () -> config("test").setFilters(List.of("styleNo", "styleNo")).validate("AnyUserTask"));
        assertThrows(ServiceException.class, () -> config("test").setColumns(List.of()).validate("AnyUserTask"));
        assertThrows(ServiceException.class, () -> config("test").validate("invalid node"));
    }
    @Test void optionalActionsDefaultOffAndRoundTripWithDownloadBinding() {
        var config = config("actions");
        assertFalse(config.getShowDownload()); assertFalse(config.getShowFreeze()); assertFalse(config.getShowUnfreeze());
        config.setShowDownload(true).setShowFreeze(true).setShowUnfreeze(true)
                .setDownloadNodeKey("review").setDownloadField("approved_images").setDownloadScope("ALL");
        config.validate("work");
        var parsed = ClothingNodePageConfig.read(BpmnModelUtils.getBpmnModel(
                new BpmnXMLConverter().convertToXML(model("work", config)))).get(0).config();
        assertTrue(parsed.getShowDownload()); assertTrue(parsed.getShowFreeze()); assertTrue(parsed.getShowUnfreeze());
        assertEquals("review", parsed.getDownloadNodeKey()); assertEquals("approved_images", parsed.getDownloadField());
        assertEquals("ALL", parsed.getDownloadScope());
    }
    @Test void legacyFreezeFlagsAreReadAsOnePairedCapability() {
        Boolean[][] flags = {{true, false}, {false, true}, {true, true}, {true, null}, {null, true}, {false, false}, {null, null}};
        for (Boolean[] pair : flags) {
            var original = config("freeze").setShowFreeze(pair[0]).setShowUnfreeze(pair[1]);
            var parsed = ClothingNodePageConfig.read(BpmnModelUtils.getBpmnModel(
                    new BpmnXMLConverter().convertToXML(model("work", original)))).get(0).config();
            boolean expected = Boolean.TRUE.equals(pair[0]) || Boolean.TRUE.equals(pair[1]);
            assertEquals(expected, parsed.getShowFreeze());
            assertEquals(expected, parsed.getShowUnfreeze());
            var restored = ClothingNodePageConfig.read(model("work", parsed)).get(0).config();
            assertEquals(expected, restored.getShowFreeze());
            assertEquals(expected, restored.getShowUnfreeze());
        }
    }
    @Test void wholeTaskScopeRoundTripsWithoutChangingDefaultScope() {
        assertEquals("MINE", config("download").getDownloadScope());
        var config = config("download").setShowDownload(true).setDownloadNodeKey("review").setDownloadField("images").setDownloadScope("TASK");
        assertDoesNotThrow(() -> config.validate("work"));
        var parsed = ClothingNodePageConfig.read(BpmnModelUtils.getBpmnModel(
                new BpmnXMLConverter().convertToXML(model("work", config)))).get(0).config();
        assertEquals("TASK", parsed.getDownloadScope());
    }
    @Test void invalidDownloadScopeHasBusinessErrorInsteadOfNullPointer() {
        var config = config("actions").setShowDownload(true).setDownloadNodeKey("review").setDownloadField("images");
        assertThrows(ServiceException.class, () -> config.setDownloadScope(null).validate("work"));
        assertThrows(ServiceException.class, () -> config.setDownloadScope("UNRESTRICTED").validate("work"));
    }
    @Test void generatedIdentityIsStableAndWithinMenuLimits() {
        String id = "12345678-1234-1234-1234-123456789012";
        assertEquals(ClothingNodePageMenuService.queryPermission(id, "test"), ClothingNodePageMenuService.queryPermission(id, "test"));
        assertNotEquals(ClothingNodePageMenuService.queryPermission(id, "test"), ClothingNodePageMenuService.queryPermission(id, "test-two"));
        assertTrue(ClothingNodePageMenuService.handlePermission(id, "abcdefghijklmnopqrstuvwx").length() <= 100);
        assertTrue(ClothingNodePageMenuService.component(id, "test").contains("?modelId=" + id + "&pageCode=test"));
    }
    @Test void oldJsonDefaultsToFormAndNoConfirmation() {
        var parsed = JsonUtils.parseObject("{\"enabled\":true}", ClothingNodePageConfig.class);
        assertEquals("FORM", parsed.getHandleMode()); assertFalse(parsed.getConfirmBeforeHandle());
    }
    @Test void directModeRoundTripsAndValidates() {
        var config = config("direct").setHandleMode("DIRECT").setConfirmBeforeHandle(true);
        assertDoesNotThrow(() -> config.validate("work"));
        var parsed = ClothingNodePageConfig.read(BpmnModelUtils.getBpmnModel(
                new BpmnXMLConverter().convertToXML(model("work", config)))).get(0).config();
        assertEquals("DIRECT", parsed.getHandleMode()); assertTrue(parsed.getConfirmBeforeHandle());
        assertThrows(ServiceException.class, () -> config.setHandleMode("AUTO").validate("work"));
        assertThrows(ServiceException.class, () -> config.setHandleMode(null).validate("work"));
        assertThrows(ServiceException.class, () -> config.setHandleMode("DIRECT").setShowHandle(false).validate("work"));
        assertThrows(ServiceException.class, () -> config.setShowHandle(true).setConfirmBeforeHandle(null).validate("work"));
    }

}
