package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BpmAiImageReviewServiceTest {
    private final BpmAiImageReviewService service = new BpmAiImageReviewService();
    private BpmFormVersionDO form;
    private Map<String, Object> slots;
    private BpmTaskApproveReqVO request;
    @BeforeEach
    void setup() {
        form = form(Map.of("resultSourceField", "source", "candidateScope", "FINAL"));
        slots = Map.of("source", Map.of("styles", List.of(source("g1", "s1"), source("g2", "s2"))));
        request = new BpmTaskApproveReqVO().setVariables(new HashMap<>(Map.of("review", Map.of("styles", List.of(review("g1", "s1"), review("g2", "s2"))))));
    }
    @Test
    void independentOutputUsesTrustedUrlsMaterialsAndOriginalOrder() {
        Map<String, Object> first = review("g1", "s1");
        first.put("styleName", "伪造标题"); first.put("selectedImageUrls", List.of("https://attacker.invalid/evil.png"));
        first.put("candidates", List.of(Map.of("id", "g1-final", "url", "https://attacker.invalid/evil.png")));
        request.getVariables().put("review", Map.of("styles", List.of(review("g2", "s2"), first)));
        request.getVariables().put("extra", "unchanged");
        String sourceBefore = JsonUtils.toJsonString(slots);
        service.validate(form, request, slots);
        List<Map<String, Object>> results = resultRows();
        assertEquals("g1", results.get(0).get("id"));
        assertEquals("款式s1", results.get(0).get("styleName"));
        assertEquals(List.of("https://example.test/g1-final.png"), results.get(0).get("selectedImageUrls"));
        assertEquals(List.of("https://example.test/still.png"), ((Map<?, ?>) results.get(0).get("materials")).get("stillLifeImages"));
        assertEquals("unchanged", request.getVariables().get("extra"));
        assertEquals(sourceBefore, JsonUtils.toJsonString(slots));
    }
    @Test void upstreamReviewImagesAreRestoredFromTrustedGenerationSource() {
        Map<String, Object> action = source("g1", "s1");
        String approved = "https://example.test/approved-model.png";
        action.put("upstreamResultImages", List.of(approved, approved, "", 123));
        slots = Map.of("source", Map.of("styles", List.of(action, source("g2", "s2"))));
        row(0).put("upstreamResultImages", List.of("https://attacker.invalid/forged.png"));
        String before = JsonUtils.toJsonString(slots);
        service.validate(form, request, slots);
        assertEquals(List.of(approved), resultRows().get(0).get("upstreamResultImages"));
        assertEquals(List.of(), resultRows().get(1).get("upstreamResultImages"));
        assertEquals(List.of("https://example.test/g1-final.png"), resultRows().get(0).get("selectedImageUrls"));
        assertEquals(before, JsonUtils.toJsonString(slots));
    }
    @Test void upstreamReviewImagesCannotBeSelectedAsCurrentGenerationResults() {
        Map<String, Object> action = source("g1", "s1");
        action.put("upstreamResultImages", List.of("https://example.test/approved-model.png"));
        slots = Map.of("source", Map.of("styles", List.of(action, source("g2", "s2"))));
        row(0).put("selectedResultIds", List.of("approved-model"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void missingSourceIsRejectedEvenWithClientSuppliedSource() {
        request.getVariables().put("source", slots.get("source"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, Map.of()));
    }
    @Test void sourceFieldMustBeCurrentFormInputSlot() {
        form = form(Map.of("resultSourceField", "upstream_component_uuid"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void omittedOrExtraStylesAreRejected() {
        request.getVariables().put("review", Map.of("styles", List.of(review("g1", "s1"))));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        request.getVariables().put("review", Map.of("styles", List.of(review("g1", "s1"), review("other", "s2"))));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void duplicateStyleAndWrongOriginalStyleAreRejected() {
        request.getVariables().put("review", Map.of("styles", List.of(review("g1", "s1"), review("g1", "s1"))));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        request.getVariables().put("review", Map.of("styles", List.of(review("g1", "other"), review("g2", "s2"))));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void unfinishedConfirmationAndNoSelectionAreRejected() {
        row(0).put("status", "PENDING");
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        row(0).put("status", "CONFIRMED"); row(0).put("selectedResultIds", List.of());
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void otherStyleImagesAndDuplicateSelectionsAreRejected() {
        row(0).put("selectedResultIds", List.of("g2-final"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        row(0).put("selectedResultIds", List.of("g1-final", "g1-final"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void historicalUnselectedImageIsRejectedByDefaultButAllowedWhenConfigured() {
        row(0).put("selectedResultIds", List.of("g1-history"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        form = form(Map.of("resultSourceField", "source", "candidateScope", "ALL"));
        service.validate(form, request, slots);
        assertEquals(List.of("https://example.test/g1-history.png"), resultRows().get(0).get("selectedImageUrls"));
    }
    @Test void publishedLimitsAreEnforcedRegardlessOfClientMarkers() {
        form = form(Map.of("resultSourceField", "source", "minSelectedImages", 2));
        row(0).put("_minSelectedImages", 1);
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        form = form(Map.of("resultSourceField", "source", "minSelectedImages", 2, "maxSelectedImages", 1));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void upstreamMustBeSubmittedAndHaveRealBatchResults() {
        Map<String, Object> source = source("g1", "s1"); source.put("status", "READY");
        slots = Map.of("source", Map.of("styles", List.of(source, source("g2", "s2"))));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        source.put("status", "SUBMITTED"); source.put("batches", List.of());
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    @Test void ordinaryFormsAreUnchangedAndNestedComponentsAreRecognized() {
        BpmFormVersionDO ordinary = new BpmFormVersionDO().setFields(List.of("{\"type\":\"input\",\"field\":\"name\"}"));
        assertFalse(service.hasReview(ordinary));
        assertTrue(service.hasReview(form));
        Map<String, Object> before = request.getVariables();
        service.validate(ordinary, request, Map.of());
        assertSame(before, request.getVariables());
        form = new BpmFormVersionDO().setFields(List.of(JsonUtils.toJsonString(Map.of("type", "card", "children", List.of(
                Map.of("type", "ClothingAiImageReview", "field", "review", "props", Map.of("resultSourceField", "source")),
                Map.of("type", "FormInputSlot", "field", "source"))))));
        service.validate(form, request, slots);
    }
    @Test void duplicateSourceIdsAndInvalidCandidateConfigurationAreRejected() {
        slots = Map.of("source", Map.of("styles", List.of(source("g1", "s1"), source("g2", "s1"))));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
        form = form(Map.of("resultSourceField", "source", "candidateScope", "UNKNOWN"));
        assertThrows(ServiceException.class, () -> service.validate(form, request, slots));
    }
    private static BpmFormVersionDO form(Map<String, Object> props) {
        return new BpmFormVersionDO().setId(12L).setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"source\"}",
                JsonUtils.toJsonString(Map.of("type", "ClothingAiImageReview", "field", "review", "props", props))));
    }
    private static Map<String, Object> source(String id, String originalId) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", id); value.put("sourceStyleId", originalId); value.put("styleName", "款式" + originalId);
        value.put("status", "SUBMITTED"); value.put("materials", Map.of("stillLifeImages", List.of("https://example.test/still.png")));
        value.put("finalResultIds", List.of(id + "-final"));
        value.put("batches", List.of(Map.of("results", List.of(
                Map.of("id", id + "-history", "url", "https://example.test/" + id + "-history.png"),
                Map.of("id", id + "-final", "url", "https://example.test/" + id + "-final.png")))));
        return value;
    }
    private static Map<String, Object> review(String id, String originalId) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", id); value.put("sourceStyleId", originalId); value.put("status", "CONFIRMED");
        value.put("selectedResultIds", List.of(id + "-final")); return value;
    }
    @SuppressWarnings("unchecked") private List<Map<String, Object>> resultRows() {
        return (List<Map<String, Object>>) ((Map<String, Object>) request.getVariables().get("review")).get("styles");
    }
    private Map<String, Object> row(int index) { return resultRows().get(index); }
}
