package cn.iocoder.yudao.module.infra.api.file.dto;

import lombok.Data;

/** 服务端上传产生的可信文件信息。 */
@Data
public class FileInfoRespDTO {
    private Long id;
    private String url;
    private String name;
    private String type;
    private Long size;
}