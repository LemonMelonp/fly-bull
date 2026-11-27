package cn.iocoder.yudao.module.clothing.service.launchnode;

import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodePreviewRespVO;

import java.util.List;

public interface ClothingLaunchNodeService {

    ClothingLaunchNodePreviewRespVO preview(Long userId, List<ClothingLaunchNodeImportExcelVO> rows,
                                           ClothingLaunchNodeImportReqVO request);

    /**
     * 导入商品上新节点
     */
    ClothingLaunchNodeImportRespVO importLaunchNodeList(Long userId,
                                                        List<ClothingLaunchNodeImportExcelVO> importNodes,
                                                        ClothingLaunchNodeImportReqVO importReqVO);

}
