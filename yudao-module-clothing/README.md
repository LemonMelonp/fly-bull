# 商品上新 Demo 后端

## 启动前准备

1. 执行 `sql/mysql/clothing-demo.sql` 创建业务表。
2. 在流程表单中分别创建“样衣交付”和“确认样衣”表单。
3. 创建并发布流程模型，模型标识必须是 `clothing_new_product`。
4. 第二步表单类型选择“业务表单”：
   - 表单提交路由：`/clothing/task/create`
   - 表单查看地址：`/clothing/task/detail`
5. 流程设计必须使用以下用户任务节点 ID：
   - 样衣交付：`sample_delivery`，绑定“样衣交付”流程表单
   - 确认样衣：`sample_confirm`，绑定“确认样衣”流程表单
6. 第一轮建议先使用超级管理员验证 Demo。普通测试角色至少需要：
   - `clothing:task:create`、`clothing:task:update`、`clothing:task:query`
   - `clothing:sample-delivery:query`、`clothing:sample-delivery:approve`
   - `clothing:sample-confirm:query`、`clothing:sample-confirm:approve`
   - `bpm:process-instance:query`、`bpm:task:query`

节点绑定的表单 ID 不写在服装业务代码中。审批详情会通过 Flowable 当前任务的 `formKey` 动态加载对应流程表单。
