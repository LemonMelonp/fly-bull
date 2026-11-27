package cn.iocoder.yudao.module.clothing.service.history;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageDownloadReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImagePageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageRespVO;

public interface ClothingHistoryImageService {
    PageResult<ClothingHistoryImageRespVO> page(ClothingHistoryImagePageReqVO reqVO);

    byte[] download(ClothingHistoryImageDownloadReqVO reqVO) throws Exception;
}