package cn.iocoder.yudao.module.infra.service.file;

import cn.iocoder.yudao.module.infra.controller.admin.file.vo.file.FileCreateReqVO;
import cn.iocoder.yudao.module.infra.controller.admin.file.vo.file.FilePageReqVO;
import cn.iocoder.yudao.module.infra.controller.admin.file.vo.file.FileUploadReqVO;
import cn.iocoder.yudao.module.infra.controller.app.file.vo.AppFileUploadReqVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通用文件入口不再承担业务元数据，不连接数据库或文件存储。
 */
class FileMetadataValidationTest {

    @Test
    void testMetadataConstraints() {
        for (Class<?> type : new Class<?>[]{FileUploadReqVO.class, AppFileUploadReqVO.class,
                FileCreateReqVO.class, FilePageReqVO.class}) {
            assertTrue(java.util.Arrays.stream(type.getDeclaredFields())
                .noneMatch(field -> field.getName().equals("styleNo") || field.getName().equals("color")));
        }
    }

}