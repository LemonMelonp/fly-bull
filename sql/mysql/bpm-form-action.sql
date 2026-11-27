-- 流程表单动作执行与节点快照。部署应用前执行。
CREATE TABLE IF NOT EXISTS `bpm_task_action_run` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '执行编号',
  `process_instance_id` varchar(64) NOT NULL COMMENT '流程实例编号',
  `task_id` varchar(64) NOT NULL COMMENT '任务编号',
  `node_key` varchar(128) NOT NULL COMMENT '节点标识',
  `form_version_id` bigint NOT NULL COMMENT '表单版本编号',
  `action_key` varchar(128) NOT NULL COMMENT '动作稳定编码',
  `status` varchar(32) NOT NULL COMMENT 'RUNNING/SUCCESS/FAILED',
  `input_snapshot` longtext COMMENT '本次调用输入快照',
  `idempotency_key` varchar(128) NOT NULL COMMENT '幂等键',
  `attempt_count` int NOT NULL DEFAULT 1 COMMENT '尝试次数',
  `error_message` varchar(2000) DEFAULT NULL COMMENT '失败原因',
  `started_time` datetime NOT NULL COMMENT '开始时间',
  `finished_time` datetime DEFAULT NULL COMMENT '结束时间',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_action_idempotency` (`tenant_id`, `task_id`, `action_key`, `idempotency_key`, `deleted`),
  KEY `idx_process_node` (`tenant_id`, `process_instance_id`, `node_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程任务动作执行记录';

CREATE TABLE IF NOT EXISTS `bpm_data_artifact` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '数据产物编号',
  `action_run_id` bigint NOT NULL COMMENT '动作执行编号',
  `output_key` varchar(128) NOT NULL COMMENT '输出编码',
  `data_type` varchar(32) NOT NULL COMMENT '输出数据类型',
  `schema_version` int NOT NULL DEFAULT 1 COMMENT '结构版本',
  `value_json` longtext COMMENT '结构化值',
  `payload_ref` varchar(1024) DEFAULT NULL COMMENT '大对象内部引用',
  `content_hash` varchar(64) NOT NULL COMMENT '内容哈希',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_action_run_id` (`tenant_id`, `action_run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程动作不可变数据产物';

CREATE TABLE IF NOT EXISTS `bpm_task_action_state` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '状态编号',
  `task_id` varchar(64) NOT NULL COMMENT '任务编号',
  `action_key` varchar(128) NOT NULL COMMENT '动作稳定编码',
  `output_key` varchar(128) NOT NULL COMMENT '输出编码',
  `effective_artifact_id` bigint NOT NULL COMMENT '当前有效数据产物编号',
  `revision` int NOT NULL DEFAULT 0 COMMENT '修订号',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_action_output` (`tenant_id`, `task_id`, `action_key`, `output_key`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程任务动作当前有效输出';

CREATE TABLE IF NOT EXISTS `bpm_task_node_snapshot` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '快照编号',
  `process_instance_id` varchar(64) NOT NULL COMMENT '流程实例编号',
  `task_id` varchar(64) NOT NULL COMMENT '任务编号',
  `node_key` varchar(128) NOT NULL COMMENT '节点标识',
  `form_version_id` bigint DEFAULT NULL COMMENT '表单版本编号',
  `form_data_json` json DEFAULT NULL COMMENT '节点提交数据快照',
  `output_refs_json` json DEFAULT NULL COMMENT '动作输出产物引用快照',
  `completed_time` datetime NOT NULL COMMENT '节点完成时间',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_snapshot` (`tenant_id`, `task_id`, `deleted`),
  KEY `idx_process_node_completed` (`tenant_id`, `process_instance_id`, `node_key`, `completed_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程任务节点完成快照';
