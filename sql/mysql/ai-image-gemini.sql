-- ========================================================================
-- 谷歌 Gemini 生图接入：ai_image 表新增「原图」「参考图」「多图结果」字段
--
-- 说明：
--   1. pic_urls        —— 一次生成多张时的结果图片地址数组（pic_url 冗余第一张，兼容旧逻辑）
--   2. reference_images —— 参考图地址数组（最多 14 张），用于图片编辑 / 图生图
--   3. original_images  —— 原图地址数组（多原图时按原图分组生成）
--   4. 字段以 JSON 字符串形式存储，与 AiImageDO 上的 JacksonTypeHandler 对应
--   5. 类型使用 text 而非 varchar：varchar 会占用行大小额度，
--      ai_image 已有字段较多，varchar(4096) 会触发
--      「1118 - Row size too large」错误；TEXT/BLOB 不计入 65535 行大小限制
--
-- 适用数据库：MySQL 5.7+
-- ========================================================================

-- 【按需选择其一执行】
-- MySQL 不支持 ADD COLUMN IF NOT EXISTS，重复执行会报「1060 Duplicate column name」，
-- 因此已加过的列请从语句中删除后再执行。

-- ---------- 增量：若 pic_urls / reference_images 已存在，只需执行这一句 ----------
ALTER TABLE `ai_image`
    ADD COLUMN `original_images` text NULL COMMENT '原图地址数组（谷歌 Gemini 生图）' AFTER `reference_images`;

-- ---------- 全量：三个字段都未添加时执行（已加过会报 1060） ----------
-- ALTER TABLE `ai_image`
--     ADD COLUMN `pic_urls` text NULL COMMENT '生成结果图片地址数组（一次生成多张时）' AFTER `pic_url`,
--     ADD COLUMN `reference_images` text NULL COMMENT '参考图地址数组（谷歌 Gemini 生图，最多 14 张）' AFTER `pic_urls`,
--     ADD COLUMN `original_images` text NULL COMMENT '原图地址数组（谷歌 Gemini 生图）' AFTER `reference_images`;

