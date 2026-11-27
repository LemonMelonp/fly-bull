package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import lombok.Data;
import java.util.List;

@Data
public class ClothingNodePageReturnConfigRespVO {
    private String mode;
    private Boolean canReturn;
    private Boolean canRejectEnd;
    private Boolean legacyRejectEnds;
    private List<Target> targets;
    public record Target(String nodeKey, String nodeName) { }
}
