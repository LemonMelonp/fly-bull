# AI 生图接口文档（谷歌 Gemini）

> 模块：`yudao-module-ai`
> 相关接口：`POST /admin-api/ai/image/generate`、`GET /admin-api/ai/image/get-my`
> 说明：本文档面向前端，用于对接谷歌 Gemini 生图（支持多原图 / 多参考图）。

---

## 0. 通用约定

| 项 | 说明 |
| --- | --- |
| BaseURL | `{后端地址}/admin-api` |
| 鉴权 | 请求头 `Authorization: Bearer {token}`（需登录） |
| 租户 | 请求头 `tenant-id: {租户ID}`（多租户开启时必带） |
| Content-Type | `application/json` |
| 统一响应 | `{ "code": 0, "data": ..., "msg": "" }`，`code != 0` 为失败 |
| 平台 | 该接口仅支持平台为「Gemini」的模型 |

---

## 1. 提交生图任务

`POST /admin-api/ai/image/generate`

立即返回 `imageId`，图片为**异步生成**，前端需轮询接口 2 拿结果。
原有的「绘图」接口 `/admin-api/ai/image/draw` 保持不变，本接口是新增的生图通道。

### 1.1 请求参数

| 字段 | 类型 | 必填 | 默认 | 说明 |
| --- | --- | --- | --- | --- |
| `modelId` | Long | 是 | — | 模型编号（后台「模型配置」里的 ID，平台须为 Gemini、类型为「图片」） |
| `prompt` | String | 是 | — | 提示词，最长 2000 |
| `originalImages` | String[] | 否 | — | **原图地址数组**（要处理的主图）。**多张时会按原图分组分别生成**，每张原图各生成 `numImages` 张 |
| `referenceImages` | String[] | 否 | — | **参考图地址数组**，最多 14 张；不传 = 文生图，传了 = 图片编辑 / 图生图 |
| `aspectRatio` | String | 否 | `1:1` | 输出比例，取值见 1.2 |
| `imageSize` | String | 否 | `2K` | 输出分辨率：`1K` / `2K` / `4K` |
| `size` | String | 否 | — | 输出尺寸（如 `1536x2048`）。**填写后优先于 `aspectRatio`/`imageSize`**，由后端换算 |
| `numImages` | Integer | 否 | `1` | **每张原图**的生成张数，范围 1~8（内部串行调用，张数多时耗时长） |
| `options` | Map<String,String> | 否 | — | 预留扩展参数 |

### 1.2 aspectRatio 支持取值

`1:1`、`3:4`、`4:3`、`2:3`、`3:2`、`9:16`、`16:9`、`4:5`、`5:4`、`1:4`、`4:1`、`1:8`、`8:1`、`21:9`

> 传了非法值会**静默回退**到默认值（比例 `1:1`、分辨率 `2K`），不会报错。

### 1.3 size 常用换算（与谷歌官方一致）

| size | aspectRatio | imageSize |
| --- | --- | --- |
| `1536x2048` | 3:4 | 2K |
| `2048x1536` | 4:3 | 2K |
| `1152x2048` | 9:16 | 2K |
| `2048x1152` | 16:9 | 2K |
| `2048x2048` | 1:1 | 2K |
| `3072x3072` | 1:1 | 4K |
| 其他任意 `宽x高` | 按比例取最接近值 | 像素 > 300 万取 4K，否则 2K |

> 接口响应中的 `width` / `height` 也由 `aspectRatio` + `imageSize` 换算得出，可用于前端占位。

### 1.4 原图 / 参考图与生成分组

- **无原图**：纯文生图（只传 `prompt`），生成 `numImages` 张
- **1 张原图**：原图 + 参考图合并为**一次请求**，生成 `numImages` 张
- **多张原图**：**每张原图单独成组**分别请求（避免多张原图被模型混在一起），每组 = 1 张原图 + 全部参考图，各生成 `numImages` 张

> `picUrls` **按分组顺序返回**：先第 1 张原图的 `numImages` 张，再第 2 张原图的…以此类推。
> 总张数 = 原图张数 × `numImages`（无原图时 = `numImages`）。
> 单次请求的图片数（1 张原图 + 参考图）不能超过 14 张。

### 1.5 请求示例

```json
{
  "modelId": 1024,
  "prompt": "把人物背景换成雪山日落，保持人物不变",
  "originalImages": [
    "https://www.iocoder.cn/main.png"
  ],
  "referenceImages": [
    "https://www.iocoder.cn/style.png"
  ],
  "aspectRatio": "3:4",
  "imageSize": "2K",
  "numImages": 1
}
```

### 1.6 响应示例

```json
{
  "code": 0,
  "data": 123,
  "msg": ""
}
```

`data` 即 `imageId`，用于轮询。

### 1.7 失败响应示例

```json
{
  "code": 1040005004,
  "data": null,
  "msg": "模型(谷歌 Gemini) 所在平台(DouBao) 不支持生图"
}
```

---

## 2. 查询生成结果（轮询）

`GET /admin-api/ai/image/get-my?id={imageId}`

建议**每 3~5 秒轮询一次**；`4K` 或 `numImages` 较大时单次可能耗时数分钟，
请设置超时上限（如 10 分钟）。

### 2.1 响应示例

```json
{
  "code": 0,
  "msg": "",
  "data": {
    "id": 123,
    "userId": 1,
    "platform": "Gemini",
    "model": "gemini-3.1-flash-image-preview",
    "prompt": "把人物背景换成雪山日落，保持人物不变",
    "width": 1536,
    "height": 2048,
    "status": 20,
    "publicStatus": false,
    "picUrl": "http://xxx/1.png",
    "picUrls": ["http://xxx/1.png"],
    "originalImages": ["https://www.iocoder.cn/main.png"],
    "referenceImages": ["https://www.iocoder.cn/style.png"],
    "errorMessage": null,
    "options": { "aspectRatio": "3:4", "imageSize": "2K", "numImages": 1 },
    "buttons": null,
    "finishTime": "2026-10-07 12:00:00",
    "createTime": "2026-10-07 11:59:30"
  }
}
```

### 2.2 关键字段说明

| 字段 | 说明 |
| --- | --- |
| `status` | `10` 进行中 / `20` 已完成 / `30` 已失败 |
| `picUrl` | 结果图地址，**兼容字段，等于 `picUrls[0]`** |
| `picUrls` | 本次生成的全部图片地址数组，**按分组顺序排列**（多原图时：第 1 张原图的 N 张 → 第 2 张原图的 N 张…） |
| `originalImages` | 本次使用的原图地址数组 |
| `referenceImages` | 本次使用的参考图地址数组 |
| `options` | 本次实际生效的 `aspectRatio` / `imageSize` / `numImages` |
| `errorMessage` | 失败原因（含谷歌安全策略拦截原因，如 `PROHIBITED_CONTENT`） |
| `width` / `height` | 由 `aspectRatio` + `imageSize` 换算出的像素宽高（如 `3:4` + `2K` → 1536×2048），前端可直接用它做占位 |

> 注意：`options` 中所有值均为**字符串类型**（后端 VO 定义如此）。

### 2.3 轮询状态判断建议

```text
status === 10 → 继续轮询
status === 20 → 展示 picUrls
status === 30 → 展示 errorMessage
data === null → 该记录不属于当前登录用户（或已删除）
```

---

## 3. 错误码

| code | 含义 |
| --- | --- |
| `1040005003` | AI 生图失败：`{具体原因}`（谷歌返回的错误 / 内容被安全策略拦截） |
| `1040005004` | 模型所在平台不支持生图（模型平台不是 Gemini） |
| `1040005005` | 原图 + 参考图合计最多 14 张 |
| `1040001000` | 模型不存在 |
| `1040001001` | 模型已禁用 |
| `1040000001` | API 密钥已禁用 |

> 提交接口只做参数与平台校验，**真正的谷歌调用失败会体现在接口 2 的
> `status=30` + `errorMessage`**，前端需要处理这种情况。

---

## 4. cURL 示例

```bash
curl -X POST 'http://localhost:48080/admin-api/ai/image/generate' \
  -H 'Authorization: Bearer xxx' \
  -H 'tenant-id: 1' \
  -H 'Content-Type: application/json' \
  -d '{
    "modelId": 1024,
    "prompt": "把人物背景换成雪山日落",
    "originalImages": ["https://www.iocoder.cn/main.png"],
    "referenceImages": ["https://www.iocoder.cn/style.png"],
    "aspectRatio": "3:4",
    "imageSize": "2K",
    "numImages": 1
  }'
```

---

## 5. 前端注意点

1. **参考图必须是公网可访问的 URL**，后端会下载并转 base64 传给谷歌；
   本地 `blob:`、`data:` 需前端先上传拿到 URL。
2. **单次请求**的图片数（1 张原图 + 全部参考图）最多 14 张，超过会被后端拒绝（`1040005005`）。
3. `numImages > 1` 或**多原图**都是**串行**调用，耗时 ≈ 单张耗时 × 总张数，前端注意超时与进度提示。
4. `4K` 明显慢于 `2K`，建议默认 `2K`、提供手动切换。
5. 生成中的记录会出现在「我的绘图」列表里（`status=10` 进行中）。

---

## 6. 服务端配置前置条件

在后台完成以下配置后，本接口才可用：

1. **API 密钥**：`AI 大模型` → `API 密钥` → 平台选择「谷歌 Gemini」，
   密钥填 Google AI Studio 的 API Key；如需代理/中转，填「自定义 API URL」。
2. **模型配置**：`AI 大模型` → `模型配置`，平台「谷歌 Gemini」、类型「图片」、
   模型标识 `gemini-3.1-flash-image-preview`，关联上面的密钥。
3. **数据库**：执行 `sql/mysql/ai-image-gemini.sql`，为 `ai_image` 表补充
   `pic_urls`、`reference_images`、`original_images` 三个字段。
