package cn.iocoder.yudao.module.ai.api.asset;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import java.time.LocalDateTime;

/** 当前租户内共享成功子项的图片，不限制创建人，也不等待主任务完成。 */
public interface AiBusinessAssetApi {
    record Asset(Long id, Long fileId, String url, String type, Long size,
                 String contentHash, LocalDateTime createTime, String styleNo) {
        public Asset(Long id, Long fileId, String url, String type, Long size,
                     String contentHash, LocalDateTime createTime) {
            this(id, fileId, url, type, size, contentHash, createTime, null);
        }

        public Asset(Long id, Long fileId, String url, String type, Long size) {
            this(id, fileId, url, type, size, null, null, null);
        }
    }

    /** 保留历史方法名兼容调用方；实际读取租户共享图片，收藏要求存在文件编号。 */
    default Asset getOwnCompletedImage(Long assetId) {
        throw new UnsupportedOperationException("未实现资产读取");
    }

    /** 保留历史方法名兼容调用方；分页查询当前租户共享的成功图片。 */
    PageResult<Asset> pageOwnCompletedAssets(PageParam pageParam, String type,
                                              LocalDateTime[] createTime, String keyword);

    default PageResult<Asset> pageOwnCompletedAssets(PageParam pageParam, String type,
                                                      LocalDateTime[] createTime) {
        return pageOwnCompletedAssets(pageParam, type, createTime, null);
    }
}