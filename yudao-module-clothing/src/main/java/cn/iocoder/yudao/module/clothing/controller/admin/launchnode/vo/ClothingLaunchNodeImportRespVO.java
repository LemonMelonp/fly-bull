package cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 商品上新节点导入 Response VO")
@Data
@Builder
public class ClothingLaunchNodeImportRespVO {

    @Schema(description = "导入批次号", requiredMode = Schema.RequiredMode.REQUIRED)
    private String batchNo;

    @Schema(description = "草稿创建成功的款号数组", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<String> createStyleNos;

    @Schema(description = "草稿更新成功的款号数组", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<String> updateStyleNos;

    @Schema(description = "导入失败的款号集合，key 为款号，value 为失败原因", requiredMode = Schema.RequiredMode.REQUIRED)
    private Map<String, String> failureStyleNos;

}
