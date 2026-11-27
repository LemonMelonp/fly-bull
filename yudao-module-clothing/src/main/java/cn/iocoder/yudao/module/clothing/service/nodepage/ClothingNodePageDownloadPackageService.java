package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageDownloadStatusRespVO;

/**
 * 节点页下载包：异步打包、结果复用、过期清理。
 */
public interface ClothingNodePageDownloadPackageService {

    /**
    * 准备下载包：复用同版本磁盘缓存；不存在则异步打包，失败返回 FAILED 供下载接口内存兜底。
     */
    ClothingNodePageDownloadStatusRespVO prepare(Long userId, String modelId, String pageCode, Long id) throws Exception;

    /**
    * 每次轮询重新验证页面权限、业务可见性和清单版本；版本不一致返回 NONE。
     */
    ClothingNodePageDownloadStatusRespVO getStatus(Long userId, String modelId, String pageCode,
                                                  String packageId, Long businessId) throws Exception;

    void download(Long userId, String modelId, String pageCode, Long businessId, String packageId,
                  jakarta.servlet.http.HttpServletResponse response) throws Exception;

    /**
     * 上游节点完成后的预打包：为以该节点为下载来源的页面提前生成常用包。
     */
    void prebuild(String processInstanceId, String completedNodeKey, Long userId);

}
