package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmVideoWorkbenchResultTest {
    private BpmStyleAssignmentBatchDO batch;
    private Task task;
    private final Map<String, Object> rule = Map.of("type", "ClothingAiVideoWorkbench", "props", Map.of("finalVideoMax", 1, "resultLimit", 2));
    @BeforeEach void setup() {
        batch = new BpmStyleAssignmentBatchDO()
                .setStylesJson(List.of(source("s1"), source("s2"), source("s3")))
                .setAssigneesJson(Map.of("s1", 1L, "s2", 2L, "s3", 1L));
        task = mock(Task.class);
        when(task.getAssignee()).thenReturn("1");
    }
    private Map<String, Object> source(String id) {
        return Map.of("id", id, "styleName", "原始款式" + id, "status", "CONFIRMED",
                "modelImages", List.of("https://files.test/original.png"),
                "selectedImageUrls", List.of("https://files.test/approved.png"));
    }
    private Map<String, Object> video(String id) {
        return new LinkedHashMap<>(Map.of("id", id, "type", "video", "source", "UPLOAD", "url", "https://files.test/" + id + ".mp4"));
    }
    private Map<String, Object> style(String id) {
        return new LinkedHashMap<>(Map.of("id", id, "sourceStyleId", id, "sourceType", "UPSTREAM", "styleName", "伪造名称",
                "results", List.of(video("v" + id)), "finalResultIds", List.of("v" + id), "status", "SUBMITTED",
                "finalVideoUrls", List.of("https://files.test/forged.mp4")));
    }
    private Map<String, Object> value(Map<String, Object>... rows) {
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "styles", List.of(rows)));
    }
    private void validate(Map<String, Object> value, boolean complete) {
        BpmStyleAssignmentService.validateVideoResult(batch, task, value, rule, complete);
    }
    @Test void restoresFrozenStyleMaterialsAndRebuildsFinalVideoUrls() {
        Map<String, Object> one = style("s1");
        one.put("materials", Map.of("modelImages", List.of("https://evil.test/changed.png")));
        validate(value(one, style("s3")), true);
        assertEquals("原始款式s1", one.get("styleName"));
        assertEquals(Map.of("modelImages", List.of("https://files.test/original.png")), one.get("materials"));
        assertEquals(List.of("https://files.test/approved.png"), one.get("upstreamResultImages"));
        assertEquals(List.of("https://files.test/vs1.mp4"), one.get("finalVideoUrls"));
    }
    @Test void rejectsOtherAssigneeOmissionDuplicateAndFakeStyleIdentity() {
        for (Map<String, Object> invalid : List.of(value(style("s2")), value(style("s1")), value(style("s1"), style("s1")), value(style("missing"))))
            assertThrows(ServiceException.class, () -> validate(invalid, true));
        Map<String, Object> one = style("s1"); one.put("id", "temporary");
        assertThrows(ServiceException.class, () -> validate(value(one, style("s3")), true));
    }
    @Test void rejectsBusyAndInvalidSourceBeforeApproval() {
        for (String key : List.of("_uploading", "_validationError")) {
            Map<String, Object> data = value(style("s1"), style("s3"));
            data.put(key, key.equals("_uploading") ? true : "invalid");
            assertThrows(ServiceException.class, () -> validate(data, true));
        }
    }
    @Test void draftsCanBeSavedButAllStylesMustBeConfirmedBeforeComplete() {
        Map<String, Object> one = style("s1"); one.put("status", "DRAFT"); one.put("finalResultIds", List.of());
        Map<String, Object> data = value(one, style("s3"));
        assertDoesNotThrow(() -> validate(data, false));
        assertThrows(ServiceException.class, () -> validate(data, true));
        for (String status : List.of("RUNNING", "SUBMIT_UNKNOWN")) {
            Map<String, Object> row = style("s1"); row.put("job", Map.of("id", "job1", "status", status));
            assertThrows(ServiceException.class, () -> validate(value(row, style("s3")), true));
        }
    }
    @Test void rejectsInvalidVideoTypeUrlSourceAndDuplicatedCandidateIds() {
        for (Map<String, Object> patch : List.of(Map.<String, Object>of("url", "javascript:alert(1)"), Map.<String, Object>of("url", "https:///bad.mp4"),
                Map.<String, Object>of("type", "image"), Map.<String, Object>of("source", "FAKE"), Map.<String, Object>of("id", ""))) {
            Map<String, Object> file = video("vs1"); file.putAll(patch);
            Map<String, Object> row = style("s1"); row.put("results", List.of(file));
            assertThrows(ServiceException.class, () -> validate(value(row, style("s3")), true));
        }
        Map<String, Object> row = style("s1"); row.put("results", List.of(video("vs1"), video("vs1")));
        assertThrows(ServiceException.class, () -> validate(value(row, style("s3")), true));
    }
    @Test void rejectsFinalVideosFromOtherStylesDuplicatesAndLimits() {
        for (List<String> ids : List.of(List.of("vs3"), List.of("vs1", "vs1"), List.of("vs1", "v2"))) {
            Map<String, Object> row = style("s1"); row.put("finalResultIds", ids);
            assertThrows(ServiceException.class, () -> validate(value(row, style("s3")), true));
        }
        Map<String, Object> row = style("s1"); row.put("results", List.of(video("vs1"), video("v2"), video("v3")));
        assertThrows(ServiceException.class, () -> validate(value(row, style("s3")), true));
    }
}
