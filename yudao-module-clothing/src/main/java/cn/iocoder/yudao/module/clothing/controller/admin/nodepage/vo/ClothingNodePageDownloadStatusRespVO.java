package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import lombok.Data;

/** 下载包状态：前端据此展示“正在准备”、直接下载或失败重试。 */
@Data
public class ClothingNodePageDownloadStatusRespVO {

    /** 下载包编号，轮询状态时使用 */
    private String packageId;
    /** 状态：NONE/PENDING/RUNNING/SUCCESS/FAILED */
    private String status;
    /** 是否可直接下载 */
    private Boolean ready;
    private Long fileSize;
    private Integer imageCount;
    private String failReason;
    private String fileName;

}
