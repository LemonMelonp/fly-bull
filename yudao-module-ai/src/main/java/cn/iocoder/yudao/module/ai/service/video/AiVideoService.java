package cn.iocoder.yudao.module.ai.service.video;

import cn.iocoder.yudao.module.ai.controller.admin.video.vo.AiVideoGenerateReqVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.video.AiVideoDO;

public interface AiVideoService {
    Long generate(Long userId, AiVideoGenerateReqVO request);
    AiVideoDO get(Long id, Long userId);
}