package cn.iocoder.yudao.module.clothing.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

public interface ErrorCodeConstants {

    ErrorCode TASK_NOT_EXISTS = new ErrorCode(1_060_000_000, "商品上新任务不存在");
    ErrorCode TASK_PROCESS_ALREADY_STARTED = new ErrorCode(1_060_000_001, "商品上新任务已经发起流程");
    ErrorCode TASK_PROCESS_NOT_STARTED = new ErrorCode(1_060_000_002, "商品上新任务尚未发起流程");
    ErrorCode TASK_PROCESS_NOT_MATCH = new ErrorCode(1_060_000_003, "流程任务与商品上新任务不匹配");
    ErrorCode TASK_NODE_NOT_MATCH = new ErrorCode(1_060_000_004, "当前流程节点不允许执行该操作");
    ErrorCode TASK_FROZEN = new ErrorCode(1_060_000_005, "商品上新任务已冻结");
    ErrorCode TASK_NOT_DRAFT = new ErrorCode(1_060_000_006, "只有草稿任务可以修改");

    ErrorCode TASK_ACCESS_DENIED = new ErrorCode(1_060_000_007, "Access to this clothing task is denied");

    ErrorCode TASK_NODE_UNKNOWN = new ErrorCode(1_060_000_008, "未知的商品上新阶段");
    ErrorCode TASK_NODE_PLAN_INVALID = new ErrorCode(1_060_000_009, "节点计划不正确：同一节点不能重复配置，时间格式须正确，结束时间不能早于开始时间");
    ErrorCode TASK_PLAN_MODEL_UNAVAILABLE = new ErrorCode(1_060_000_010, "请先发布并启用包含业务节点的商品上新流程模型");
    ErrorCode TASK_STYLE_NO_EXISTS = new ErrorCode(1_060_000_011, "当前数据库仍限制款号「{}」重复，请联系管理员执行 clothing-task-allow-duplicate-style-no.sql 升级脚本");
    ErrorCode TASK_NODE_PLAN_NOT_EDITABLE = new ErrorCode(1_060_000_012, "只有未发起流程的草稿任务可以修改节点计划时间");

    ErrorCode TASK_RESTART_NOT_ALLOWED = new ErrorCode(1_060_000_013, "只有已终止的任务可以重新发起");

    ErrorCode NODE_PAGE_INVALID = new ErrorCode(1_060_001_000, "节点页面配置错误：{}");
    ErrorCode NODE_PAGE_DOWNLOAD_INVALID = new ErrorCode(1_060_001_002, "图片下载不可用：{}");
    ErrorCode NODE_PAGE_NOT_AVAILABLE = new ErrorCode(1_060_001_001, "节点页面未发布、已关闭或无权访问");

    ErrorCode LAUNCH_NODE_IMPORT_LIST_IS_EMPTY = new ErrorCode(1_060_002_000, "导入列表不能为空");
    ErrorCode LAUNCH_NODE_IMPORT_REQUIRED = new ErrorCode(1_060_002_001, "款号不能为空");
    ErrorCode LAUNCH_NODE_IMPORT_STYLE_NO_AMBIGUOUS = new ErrorCode(1_060_002_003, "款号「{}」存在多条任务，无法确定更新对象；请取消勾选更新以新增任务，或在任务管理中按任务编号编辑");
}
