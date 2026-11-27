# 跨环境卡片 ID 冲突排查（2026-11-05）

## 证据与边界

- 检查时项目 app.log 修改时间为 11 月 4 日 18:34:31；用户目录运行日志修改时间为 11 月 5 日 10:25:38。前者不是今天故障的实时证据。
- 最新运行日志中，10:13:02.321 的编号 527、10:22:14.243 的编号 533 更新参数均对应 AI 搭配方案输出、退回及状态 1。状态 1 只代表接口受理，不代表客户端展示最新内容。
- 两份日志均没有 outTrackId/bpm-card- 追踪值；未找到能把陈湘修图卡片与相同编号关联的证据，不能据此确认另一环境的实际记录或远端实例。
- 旧构造 bpm-card-{tenantId}-{clientId}-{logId} 在两库使用相同三元组时必然相同，与任务、模板、内容无关。
- 官方文档明确：一个 outTrackId 唯一标识一张卡片；新的 cardTemplateId/cardData 必须使用全新的 outTrackId，否则更改不会生效。
  https://open.dingtalk.com/document/development/create-and-deliver-cards
- 因此跨环境 ID 冲突是已确认结构缺陷，也是本次串卡的高置信嫌疑，但未获得远端旧实例证据，不能宣称生产因果闭环。

## 其他路径核对

- API 逐字段快照 OaCard，事件和 OaCard 为不可变 record；没有发现异步共享可变卡片对象证据。
- 数据库 content 来自 req.content；互动卡片变量来自 req.oaCard，二者不是同一个字段。数据库正文正确不能单独证明发出卡片变量正确。
- validateCardResponse 校验 success、outTrackId、唯一投放结果和收件场域，不校验模板/数据回显；官方响应也未承诺回显这些内容，因此无法识别复用旧实例。
- 本地五状态模板的动态变量/可视化/XML一致性测试 6 项通过，不等于已核验平台实际发布版本。

## 修复与追踪

- 每次通知构造一次 bpm-card-UUIDv4，同一 payload 的发送和日志始终复用同一个 ID，不再依赖数据库序列隔离。
- 现有 DO/schema 没有独立字符串卡片 ID 字段，task_id 是旧接口 bigint。未挪用 taskId、businessKey、errorMessage，未做 SQL 迁移。
- DINGTALK_CARD_TRACE 在 SEND、ACCEPTED、FAILED 记录 tenantId/clientId/logId/outTrackId/templateId/status/oaStatus 与白名单 BPM 任务和实例编号；不输出正文、姓名、链接、token 或钉钉绑定。
- UUID 映射依赖运行日志留存，数据库本身不能重建 UUID；日志丢失后不可恢复该映射。ACCEPTED 只是接口校验通过，不是终端送达回执。
- 不自动重试、不补发、不更新历史卡片。重复调用 send 会创建新日志和新卡片；旧实现本来每次 send 都新建日志，并非跨调用业务幂等。未来如增加重试，必须先独立持久化并复用原 ID，不能重新构造请求。

## 验证与生效

- 11 月 5 日 10:27:48～10:27:51：Dingtalk*Test 134 项全部通过，MavenExit=0、BUILD SUCCESS；git diff --check=0。
- 新回归覆盖两套独立配置在 tenant=1/client=48/logId=527、533 完全相同时产生不同实例 ID，以及同一请求序列化后 ID 不变。
- 未连数据库、未真实发送、未停止或重启服务、未提交推送；原有来源修复与模板映射保留。
- 需部署并重启相关后端后才对新通知生效；共享应用的环境应都升级。现存远端旧卡片不会因此改变。