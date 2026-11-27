package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingProcessDetailRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskSaveReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskNodePlanSaveReqVO;

import java.util.List;
import java.util.Map;

public interface ClothingTaskService {

    String PROCESS_DEFINITION_KEY = "clothing_new_product";
    String NODE_STYLING_OUTPUT = "styling_output";
    String NODE_STYLING_REVIEW = "styling_review";
    String NODE_IMAGE_DISPATCH = "image_dispatch";
    String NODE_MODEL_IMAGE_GENERATE = "model_image_generate";
    String NODE_MODEL_IMAGE_REVIEW = "model_image_review";
    String NODE_ACTION_IMAGE_GENERATE = "action_image_generate";
    String NODE_ACTION_IMAGE_REVIEW = "action_image_review";
    String NODE_RETOUCH_DISPATCH = "retouch_dispatch";
    String NODE_RETOUCH = "retouch";
    String NODE_RETOUCH_REVIEW = "retouch_review";
    String NODE_PAGE_DISPATCH = "page_dispatch";
    String NODE_PAGE_MAKE = "page_make";
    String NODE_PAGE_REVIEW = "page_review";
    String NODE_LISTING_DISPATCH = "listing_dispatch";
    String NODE_LISTING = "listing";
    String NODE_SAMPLE_DELIVERY = "sample_delivery";
    String NODE_SAMPLE_CONFIRM = "sample_confirm";

    Long createTask(Long userId, ClothingTaskSaveReqVO reqVO);

    ClothingTaskRespVO getRestartData(Long userId, Long id);

    List<Map<String, Object>> getPlanNodes();

    /**
     * 为已存在的草稿任务单独发起流程。
     *
     * <p>导入场景需要使用该方法，避免覆盖已有款号时重复创建任务。</p>
     */
    void startExistingTaskProcess(Long userId, Long taskId);

    void updateTask(Long userId, ClothingTaskSaveReqVO reqVO);

    List<Map<String, Object>> updateNodePlan(Long userId, ClothingTaskNodePlanSaveReqVO reqVO);

    ClothingTaskRespVO getTask(Long userId, Long id);

    default ClothingProcessDetailRespVO getProcessDetail(Long userId, Long id) {
        return getProcessDetail(userId, id, null);
    }
    ClothingProcessDetailRespVO getProcessDetail(Long userId, Long id, String taskId);
    ClothingProcessDetailRespVO getProcessDetail(Long userId, Long id, String taskId, boolean includeReworkHistory);

    java.util.List<ClothingProcessDetailRespVO.ReworkRecord> getReworkHistory(Long userId, Long id);

    PageResult<ClothingTaskRespVO> getTaskPage(Long userId, ClothingTaskPageReqVO reqVO, String nodeKey);

    /** 仅由服务端已发布页面配置调用，不向旧 node-page 接口开放任意节点。 */
    PageResult<ClothingTaskRespVO> getConfiguredNodePage(Long userId, ClothingTaskPageReqVO reqVO, String nodeKey);

    void approveTask(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO);

    void rejectTask(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO);

    /** 第一阶段：整轮返工或者显式驳回结束，不接收业务表单变量。 */
    void reworkTask(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO, String targetNodeKey, boolean endProcess);

    void validateManagerAccess(Long userId, Long id);

    void freezeTask(Long userId, Long id, String reason);

    void unfreezeTask(Long userId, Long id);

    void terminateTask(Long userId, Long id);

    void deleteTask(Long userId, Long id);

    void updateProcessStatus(Long id, Integer status);

}
