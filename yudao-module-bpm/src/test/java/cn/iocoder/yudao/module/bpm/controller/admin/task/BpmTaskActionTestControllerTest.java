package cn.iocoder.yudao.module.bpm.controller.admin.task;

import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BpmTaskActionTestControllerTest {

    @Test
    void shouldReturnOneCatForEachUploadedImage() {
        BpmTaskActionTestController controller = new BpmTaskActionTestController();
        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/admin-api/bpm/task/action/test/cat-images");
        request.setScheme("http");
        request.setServerName("localhost");
        request.setServerPort(48080);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        Map<String, Object> formVariables = Map.of(
                "originalImages", List.of(
                        "http://127.0.0.1:48080/admin-api/infra/file/4/get/a.png",
                        "http://127.0.0.1:48080/admin-api/infra/file/5/get/b.jpg",
                        "http://127.0.0.1:48080/admin-api/infra/file/6/get/c.webp"),
                "prompt", "生成三只猫");

        List<String> result;
        try {
            result = controller.createCatImages(formVariables).getData();
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        assertEquals(3, result.size());
        assertEquals("http://localhost:48080/admin-api/bpm/task/action/test/cat-image.png", result.get(0));
        assertEquals(result.get(0), result.get(1));
        assertTrue(new ClassPathResource("bpm/demo/cat.png").exists());
    }

    @Test
    void shouldAllowCallingDemoApiWithoutTenantHeader() {
        assertNotNull(BpmTaskActionTestController.class.getAnnotation(TenantIgnore.class));
    }

}
