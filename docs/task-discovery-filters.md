# 任务检索与市场筛选

`POST /api/v1/skills/discover` 在首次调用时只要求 `task`。请求使用 HTTPS。程序携带有 `skill:read` 权限的 Bearer 令牌，网站使用会话 Cookie 和 `X-XSRF-TOKEN` 请求头。只授予 `skill:manage` 不能检索。命名空间和来源只会缩小当前读者的可见范围。

## 调用示例

在 PowerShell 7 中设置本机环境变量 `SKILLHUB_URL` 和 `SKILLHUB_API_TOKEN`。令牌只放在请求头中。下面的请求查找属于代码大类或具备数据分析能力的技能，同时要求卡片标注开箱即用且可操作性至少为 Average。

```powershell
$base = $env:SKILLHUB_URL.TrimEnd('/')
if (-not $env:SKILLHUB_API_TOKEN -or -not $base.StartsWith('https://')) { throw '请设置 HTTPS 地址与只读令牌' }
$body = @{
  task = '分析股票历史行情并整理成表格'
  mode = 'direct'
  limit = 3
  filters = @{
    labels = @('code')
    capabilities = @('数据分析')
    ootb = 'yes'
    quality = @{ actionability = @{ min = 'Average' } }
  }
}
$request = @{
  Method = 'Post'
  Uri = "$base/api/v1/skills/discover"
  Headers = @{ Authorization = "Bearer $env:SKILLHUB_API_TOKEN" }
  ContentType = 'application/json; charset=utf-8'
}
$result = Invoke-RestMethod @request -Body ($body | ConvertTo-Json -Depth 10)
$result.data.items | ConvertTo-Json -Depth 10
if ($result.data.nextCursor) {
  $body.cursor = $result.data.nextCursor
  $next = Invoke-RestMethod @request -Body ($body | ConvertTo-Json -Depth 10)
}
```

任务去除首尾空白后为 1 至 1000 个字符。`mode` 默认为 `direct`。`auto` 自动规划，`manual` 使用 2 至 8 个非空行。`namespace` 传 slug，`source` 可选 `all`、`platform` 或 `github`，`locale` 可用 `zh-CN`。`limit` 为 1 至 20 的整数，默认 8。`topK` 为 10 至 500 的整数，默认 100。

## 可选的 filters 对象

省略或传 `{}` 不增加条件。可见大类从 `GET /api/v1/labels` 获取，专项名称与所属大类的映射从 `GET /api/web/labels/capabilities` 获取。字典随部署变化，当前 8 个大类和 33 项专项能力合计 41 项。

| 字段 | 取值 | 规则 |
| --- | --- | --- |
| `labels` | 大类 slug 数组，例如 `["code","frontend"]` | 与专项能力合并，任意命中即可 |
| `capabilities` | 专项名称数组，例如 `["数据分析","PPT"]` | 选专项不会自动包括整个大类 |
| `ootb` | `yes`、`no` | 读取原始 `dependency.is_ootb`，人工“已配置”标记独立保留 |
| `os` | `["universal"]`、`["nonUniversal"]` 或同时选择两项 | 两个范围取并集，明确选择仅命中有效标注。保留旧字符串写法 |
| `supportedOs` | `win`、`linux`、`macos`、`Android`、`ios`、`HarmonyOS` | 仅在 `os` 包含 `nonUniversal` 时可用。非通用技能须同时支持全部所选系统 |
| `domain` | 高度通用、偏通用、均衡、偏专业、高度专业的数组 | 同一轴内任意命中 |
| `orientation` | 方法主导、偏方法、均衡、偏知识、知识主导的数组 | 与领域专属性同时满足 |
| `quality` | `safety`、`completeness`、`actionability`、`maintainability`、`cost_awareness` | 每项独立选择，所有指定维度同时满足 |

质量从低到高为 `Poor`、`Average`、`Good`。每个维度可用 `{"min":"Average"}` 表示至少 Average，或用 `{"in":["Poor","Good"]}` 精确选择多个等级。卡片安全性评级和平台安全扫描各自独立。

所有指定条件都在召回之前执行。未标注的值不能满足相应条件。未知字段、非法类型、空数组、无效字典值以及同时使用 `min` 和 `in` 返回 HTTP 400，`msg` 指明字段。合法零命中返回 HTTP 200 和 `data.items: []`。检索模型仍会判断任务匹配度，符合筛选的市场总数不等于任务推荐数。

## 结果与续页

每个 `data.items[]` 均保留 `namespace`、`slug`、`latestVersion`、`displayName`、`summary`、`source`、`rank`、`matchType`、`fitReason`。固定字段示例如下。

```json
{
  "metadata": {"name":"report","description":"Build a report"},
  "labels": [{"slug":"knowledge-work","type":"RECOMMENDED","displayName":"知识工作"}],
  "evaluation": {
    "ootb":"yes","os":"universal","supportedOs":["win","linux","macos","Android","ios","HarmonyOS"],"capabilities":["数据分析"],
    "domain":"偏专业","orientation":"偏方法",
    "quality":{"safety":"Good","completeness":"Average","actionability":"Good","maintainability":"Good","cost_awareness":null}
  },
  "download": {
    "type":"api",
    "url":"https://registry.example/api/v1/skills/team/report/versions/1.0.0/download?skillId=101",
    "obsUri":"obs://example-bucket/skillhub/packages/101/202/bundle.zip"
  }
}
```

`metadata` 取推荐版本 SKILL.md 的声明，平台显示名和简介可能不同。`labels` 取平台关联，`evaluation` 取推荐版本卡片。缺失的标量保留为 `null`，缺失的列表返回 `[]`。

部署时将 `SKILLHUB_PUBLIC_BASE_URL` 设为可信 HTTPS 地址。缺少合法 HTTPS 配置时 `url` 为 `null`。下载用 SkillHub 身份发起 GET，`skillId` 用于消除同名歧义。遇到跨域重定向时，不向外站转发 SkillHub 令牌。OBS 路径来自该版本的实际 ZIP 键，只有部署开启 `SKILLHUB_STORAGE_S3_EXPOSE_OBS_DIRECTORY` 且适配器能确认对象存在时才提供。禁用展示、临时打包、非 OBS 后端或对象不可核实时 `obsUri` 为 `null`。直接访问 OBS 需要独立的读取权限，且不经过 [SkillHub 下载统计及审计](./05-business-flows.md#3-下载流程)。

存在 `nextCursor` 时，即使本页为空也可以继续。保持身份、任务、模式、范围和筛选参数一致，数组去重或调整顺序不影响续页。条件变动后从第一页开始。分步结果保留 `steps`、`stepIds` 和 `stepMatches`。`recommendation.primary` 与 `minimum` 使用跨页累计的 1 基位置，0 表示未覆盖。自动拆解首屏可用 `X-Discovery-Progress: true`。详见 [接口说明](./06-api-design.md#按任务发现技能)。

## 网页使用

在技能市场点击“高级筛选”，可组合大类、专项、环境、定位和质量条件。点“应用筛选”更新市场列表。任务模式下点击“查找技能”提交，避免修改条件时自动发送任务。已选条件可单独移除或全部清空。任务正文不会写入网址。收藏页沿用个人收藏范围。

市场 `GET /api/web/skills` 接收相同对象的 JSON 字符串作为 `filters` 查询参数。用标准 URL 编码一次。仍支持原有的多个 `label` 参数，与新对象中的大类和专项取并集。分页、排序与命名空间参数沿用原接口。


## 系统范围与具体系统

`{"os":["universal","nonUniversal"],"supportedOs":["win","linux"]}` 同时匹配通用技能，以及支持 Windows 和 Linux 的非通用技能。两个分支共用权限、版本、能力组、开箱即用、定位和质量限制。省略范围还包含系统未标注、空或无法判读的版本。明确双选仅包含有效标注。选择“全部”清空两个字段。

旧字符串等于对应的单元素数组，两个数组均按固定顺序去重。顺序及重复值不影响续页，增减任一集合需要重新检索。空数组、null、非法标识、非字符串元素均返回 HTTP 400。`supportedOs` 仅允许数组，去重后须含 1 至 5 项，选满六项应改选 `["universal"]` 并省略二级字段。合法零命中时返回 HTTP 200。

`evaluation.os` 仍为单个分类字符串或 null。`evaluation.supportedOs` 始终返回命中版本的完整系统列表，顺序为 `win`、`linux`、`macos`、`Android`、`ios`、`HarmonyOS`。缺失、空或无效标注返回 `[]` 且 `os` 为 `null`。
