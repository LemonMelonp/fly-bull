-- ========================================================================
-- AI 生图多模型配置化扩展（第一阶段 Gemini 协议族 + 第二阶段 RunningHub / 豆包）
--
-- 说明：
--   1. 为 system_dict_data (dict_type = 'ai_platform') 幂等补充 RunningHub、Grok、Gemini、DouBao 字典项，
--      便于在「AI 大模型 -> API 密钥 / 模型配置」管理页直接下拉选择对应平台。
--   2. 现有的默认模型 ID: 63（gemini-nano-banana-2.1）保持原有 API 密钥、模型配置与 Worker 授权完全不变，前端优先默认选中它。
--   3. 下方提供新增扩展渠道的「API 密钥 + 模型」配置参考（请在管理后台配置真实密钥，勿将真实密钥提交仓库）。
-- ========================================================================

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `css_class`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`)
SELECT 17, 'RunningHub', 'RunningHub', 'ai_platform', 0, '', '', 'RunningHub OpenAPI v2 生图平台', '1', NOW(), '1', NOW(), b'0'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai_platform' AND `value` = 'RunningHub' AND `deleted` = b'0'
);

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `css_class`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`)
SELECT 18, 'Grok', 'Grok', 'ai_platform', 0, '', '', 'xAI Grok 平台', '1', NOW(), '1', NOW(), b'0'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai_platform' AND `value` = 'Grok' AND `deleted` = b'0'
);

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `css_class`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`)
SELECT 2, '谷歌 Gemini', 'Gemini', 'ai_platform', 0, '', '', '谷歌官方及 Gemini 原生协议中转', '1', NOW(), '1', NOW(), b'0'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai_platform' AND `value` = 'Gemini' AND `deleted` = b'0'
);

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `css_class`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`)
SELECT 10, '字节豆包', 'DouBao', 'ai_platform', 0, '', '', '火山引擎方舟豆包 Seedream', '1', NOW(), '1', NOW(), b'0'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai_platform' AND `value` = 'DouBao' AND `deleted` = b'0'
);

-- ========================================================================
-- 后台「API 密钥 + 模型配置 + Worker 授权」对照表（推荐通过管理页面录入）
--
-- 一、现有默认模型（无需任何改动，直接沿用现有连接方式）：
--   - ID: 63 -> name = 'gemini-nano-banana-2.1', model = 'gemini-nano-banana-2.1', platform = 'Gemini'
--     沿用原绑定的 Google 官方 API 密钥（https://generativelanguage.googleapis.com，x-goog-api-key + Worker 代理）及原 Worker 授权，
--     前端打开生图工作台时将始终作为第一优先级默认选中模型。
--
-- 二、新增扩展渠道 API 密钥（ai_api_key）：
--   1. VectorEngine：platform = 'Gemini'    , url = 'https://api.vectorengine.ai'
--   2. LA 中转    ：platform = 'Gemini'     , url = 'https://www.linkaihub.com'
--   3. ZCH 中转   ：platform = 'Gemini'     , url = 'http://www.zchmy.top/v1'
--   4. RunningHub ：platform = 'RunningHub' , url = 'https://www.runninghub.ai'
--   5. 火山方舟豆包：platform = 'DouBao'     , url = 'https://ark.cn-beijing.volces.com/api/v3'
--
-- 三、新增扩展模型配置（ai_model，type = 2 图像，status = 0 开启）：
--   - Nano Banana Pro
--       name = 'Nano Banana Pro (Gemini 3 Pro)', model = 'gemini-3-pro-image-preview', platform = 'Gemini' (复用现有 Google 官方密钥)
--   - Gemini 3.1 Flash (第三方) - 支持4K
--       name = 'Gemini 3.1 Flash (第三方) - 支持4K', model = 'gemini-3.1-flash-image-preview', platform = 'Gemini' (绑定 VectorEngine 密钥)
--   - LA - Nano Banana 2
--       name = 'LA - Nano Banana 2', model = 'gemini-3.1-flash-image-preview', platform = 'Gemini' (绑定 LA 密钥)
--   - LA - Nano Banana 2.1
--       name = 'LA - Nano Banana 2.1', model = 'gemini-nano-banana-2.1', platform = 'Gemini' (绑定 LA 密钥)
--   - ZCH - Nano Banana 2
--       name = 'ZCH - Nano Banana 2', model = 'gemini-3.1-flash-image-preview-token', platform = 'Gemini' (绑定 ZCH 密钥)
--   - RH - Nano Banana 2
--       name = 'RH - Nano Banana 2', model = 'rh-nano-banana-2', platform = 'RunningHub' (绑定 RunningHub 密钥)
--   - 豆包 Seedream 5.0
--       name = '豆包 Seedream 5.0', model = 'doubao-seedream-5-0-260128', platform = 'DouBao' (绑定火山方舟密钥)
--   - 豆包 Seedream 4.5
--       name = '豆包 Seedream 4.5', model = 'doubao-seedream-4-5-251128', platform = 'DouBao' (绑定火山方舟密钥)
--
-- 四、Worker 授权：
--   在「Image Worker 授权」页面保留现有 ID: 63，并勾选需要开放给当前租户的新增模型 ID 保存即可生效。
-- ========================================================================
