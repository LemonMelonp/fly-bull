package cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 每个实际待办、字段、图片及评价人一份记录；完成后不可再编辑。 */
@Data
@TableName("clothing_image_evaluation")
@KeySequence("clothing_image_evaluation_seq")
public class ClothingImageEvaluationDO extends TenantBaseDO {
    @TableId private Long id;
    private String processInstanceId;
    private String taskId;
    private String nodeKey;
    private String field;
    private String stage;
    private String styleId;
    private String sourceStyleId;
    private String batchId;
    private Integer batchNo;
    private String resultId;
    private String imageUrl;
    private String imageKey;
    private Long userId;
    private String userName;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer rating;
    /** 审核人标记的主图序号，NULL 表示未指定。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer mainImageNo;
    /** 同次审核重复编号的展示名称，如主图1-2；由评价范围计算，不入库。 */
    @TableField(exist = false)
    private String mainImageLabel;
    /** 任务创建时填写的款号，仅展示，由关联业务任务补充，不写入评价表。 */
    @TableField(exist = false)
    private String mainStyleNo;
    private String commentText;
    private Integer version;
    private String status;
    private String outcome;
    private LocalDateTime submittedAt;
}
