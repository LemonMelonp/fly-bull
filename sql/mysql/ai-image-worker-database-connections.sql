-- 可选 DATABASE 配置源启用前由部署人员审核执行；本脚本不启用 Worker，不写入任何密钥。
-- 复用现有 update_time 作为 revision；避免秒级精度及同一微秒内连续修改不能识别轮换。
-- 仅支持 MySQL；部署前检查既有同名触发器及表结构。不要重跑历史初始化 DDL。
ALTER TABLE ai_model MODIFY COLUMN update_time DATETIME(6) NOT NULL
    DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6);
ALTER TABLE ai_api_key MODIFY COLUMN update_time DATETIME(6) NOT NULL
    DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6);

-- 单语句触发器无需 BEGIN/END 或客户端 DELIMITER；mysql CLI、JDBC 和常见 SQL 工具均可按分号执行。
-- DDL 非事务：部分失败时先检查列精度及已有触发器，再仅补执行缺失语句，禁止盲目重跑或 DROP。
CREATE TRIGGER ai_model_worker_revision BEFORE UPDATE ON ai_model FOR EACH ROW
    SET NEW.update_time = GREATEST(CURRENT_TIMESTAMP(6), TIMESTAMPADD(MICROSECOND, 1, OLD.update_time));
CREATE TRIGGER ai_api_key_worker_revision BEFORE UPDATE ON ai_api_key FOR EACH ROW
    SET NEW.update_time = GREATEST(CURRENT_TIMESTAMP(6), TIMESTAMPADD(MICROSECOND, 1, OLD.update_time));