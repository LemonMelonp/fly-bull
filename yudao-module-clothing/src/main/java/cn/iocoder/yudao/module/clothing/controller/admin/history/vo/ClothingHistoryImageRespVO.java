package cn.iocoder.yudao.module.clothing.controller.admin.history.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ClothingHistoryImageRespVO {
    private Long id;
    private Long businessId;
    private String styleNo;
    private String nodeKey;
    private String nodeName;
    private LocalDateTime operateTime;
    private String imageType;
    private String styleName;
    private String url;
}