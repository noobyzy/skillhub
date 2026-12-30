# SkillHub 任务检索 API 调用指南

**API v1 · 版本实测 2026-12-30 · Python 3**

向 `POST https://registry.example/api/v1/skills/discover` 发送自然语言任务。服务在当前账号有权读取、可下载的已发布技能中推荐匹配项。接口只推荐技能，不执行任务或自动安装软件。

| 手头有什么 | 选择 | 调用方式 |
| --- | --- | --- |
| 一个明确目标 | `direct` 单段检索 | 只填 `task` 即可，适合单一需求 |
| 一个包含多个目标的任务 | `auto` 自动拆解 | 输入完整描述，服务规划 1 至 8 步 |
| 已经列好的步骤 | `manual` 手动分步 | 把 2 至 8 个非空步骤放进同一个字符串，用换行分隔 |

**阅读顺序**　先完成鉴权，再任选第 2 至 4 节的一段 Python 代码独立运行。第 5 至 6 节列出参数及全部 76 个筛选值，第 7 至 10 节介绍返回字段、续页、进度流和排错。

## 1. 准备环境与身份

### Python 程序、Agent 或服务端

1. 登录 [SkillHub](https://registry.example/)，进入 [控制台的 API 令牌管理](https://registry.example/dashboard/tokens)。创建令牌时填写未使用的名称与有效期。请确认授权列表中包含 `skill:read`。仅有 `skill:manage` 无法调用。
2. 在安全位置保存完整令牌。列表中的前缀不能用于鉴权。通过运行环境设置 `SKILLHUB_API_TOKEN`，请求头格式为 `Authorization: Bearer <完整令牌>`。不要把令牌写入源码、URL、请求 JSON 或日志。
3. 安装 `requests`。当前部署使用自签名证书。向管理员获取并核验对应的 PEM 证书文件，在运行脚本的进程中设置 `REQUESTS_CA_BUNDLE` 指向该文件。以下命令中的证书路径需要按实际位置填写。不要关闭 TLS 校验。

```shell
python -m pip install requests
```

**PowerShell 7**　以下方式只设置当前进程的环境变量，输入令牌时隐藏字符。

```powershell
$env:SKILLHUB_API_TOKEN = Read-Host '输入 SkillHub 令牌' -MaskInput
$env:REQUESTS_CA_BUNDLE = 'C:\certs\skillhub.crt'
```

**Bash**

```bash
read -rsp '输入 SkillHub 令牌 ' SKILLHUB_API_TOKEN
echo
export SKILLHUB_API_TOKEN
export REQUESTS_CA_BUNDLE=/path/to/skillhub.crt
```

账号须处于启用状态。命名空间成员关系、技能可见性和最新版本可下载性会在服务端校验。指定 `namespace` 不会增加权限。任务文本和候选信息可能交由已配置的模型处理，请勿在任务中填写口令或密钥。

### 同站点网页

已登录的 SkillHub 页面可以使用会话 Cookie。POST 时附带 Cookie，并将 `XSRF-TOKEN` Cookie 的值放在 `X-XSRF-TOKEN` 请求头中。外部 Python 脚本使用上面的 Bearer 方式即可，不需要浏览器 Cookie。请勿用同一个带会话 Cookie 的客户端混合这两种鉴权方式。请求体为 UTF-8 JSON，`requests.post(..., json=payload)` 会设置 `Content-Type: application/json`。

### 为自动化程序单独签发只读令牌

网页默认令牌还包含发布、删除和命名空间管理等权限，实际操作仍受账号权限约束。仅做检索的程序可用已登录的网页会话和上述 CSRF 请求头向 `POST /api/v1/tokens` 发送以下 JSON。把 `name` 换成当前账号下未使用的名称，最长 64 个字符。将 `expiresAt` 改为需要的未来时间。

```json
{
  "name": "discovery-reader-01",
  "scopes": ["skill:read"],
  "expiresAt": "2027-03-31T16:00:00Z"
}
```

**注意同名轮换。** 通过接口创建同名令牌会撤销当前账号下原有的同名令牌，名称不区分大小写。请勿反复发送上面的请求。仅在创建时读取并安全保存 `data.token`，通过令牌管理页面撤销不再使用的令牌。不要在第三方网页或共享终端中操作。

### 如何看待示例数据

以下三组响应均来自使用线上卡片快照的隔离验收环境，使用只读令牌实际请求首屏，调用方可以读取成员技能。公开版保留了每页全部结果的结构、原始时间、版本、类型、分类、评价、步骤、分数与分配。空间名、技能标识、名称、描述、匹配原文和两个下载位置已匿名化，游标与请求 ID 已替换。示例中的 `example`、`skill-1`、对象路径和占位游标不能直接使用。用自己的令牌运行代码即可查看当前账号的真实返回。权限、候选库和模型变化都可能影响结果。

## 2. 单段检索 · direct

检索股票行情分析工具，要求开箱即用、具备“数据分析”能力，可操作性至少为 Good。本例只取第一条。去掉 `filters` 可查看不指定业务筛选条件的推荐。

```python
import json, os
import requests

url = "https://registry.example/api/v1/skills/discover"
token = os.environ["SKILLHUB_API_TOKEN"]
headers = {"Authorization": f"Bearer {token}", "Accept-Language": "zh-CN"}
payload = {
    "mode": "direct",
    "task": "查询 A 股历史行情，分析股票涨跌幅",
    "filters": {
        "ootb": "yes",
        "capabilities": ["数据分析"],
        "quality": {"actionability": {"min": "Good"}}
    },
    "limit": 1,
    "locale": "zh-CN"
}
response = requests.post(
    url, headers=headers, json=payload,
    timeout=(10, 300), allow_redirects=False,
)
response.raise_for_status()
result = response.json()
print(json.dumps(result, ensure_ascii=False, indent=2))
```

**版本实测 · HTTP 200**

```json
{
  "code": 0,
  "msg": "获取成功",
  "data": {
    "items": [
      {
        "namespace": "example",
        "slug": "skill-1",
        "latestVersion": "1.0.1",
        "displayName": "示例技能 1",
        "summary": "<平台简介已隐藏>",
        "source": "platform",
        "rank": 1,
        "matchType": "semantic",
        "fitReason": "<匹配依据已隐藏>",
        "metadata": {
          "name": "package-1",
          "description": "<原始描述已隐藏>"
        },
        "labels": [
          {
            "slug": "knowledge-work",
            "type": "RECOMMENDED",
            "displayName": "知识工作"
          }
        ],
        "evaluation": {
          "ootb": "yes",
          "os": "universal",
          "supportedOs": [
            "win",
            "linux",
            "macos",
            "Android",
            "ios",
            "HarmonyOS"
          ],
          "capabilities": [
            "金融",
            "数据分析"
          ],
          "domain": "高度专业",
          "orientation": "方法主导",
          "quality": {
            "safety": "Good",
            "completeness": "Good",
            "actionability": "Good",
            "maintainability": "Good",
            "cost_awareness": "Good"
          }
        },
        "download": {
          "type": "api",
          "url": "https://registry.example/api/v1/skills/example/skill-1/versions/1.0.1/download?skillId=101",
          "obsUri": "obs://example-bucket/example/packages/version-1/bundle.zip"
        }
      }
    ],
    "nextCursor": "<请使用自己响应中的游标>"
  },
  "timestamp": "2026-12-30T08:40:15.676613195Z",
  "requestId": "<请求 ID 已隐藏>"
}
```

这次返回一条语义匹配结果，`evaluation.capabilities` 同时包括“金融”和“数据分析”。存在 `nextCursor`，仍可继续检索。

## 3. 自动拆解 · auto

把销售分析与制作演示文稿写在一起。每一步的候选都必须属于知识工作或代码大类，且完整度至少为 Average。

```python
import json, os
import requests

url = "https://registry.example/api/v1/skills/discover"
token = os.environ["SKILLHUB_API_TOKEN"]
headers = {"Authorization": f"Bearer {token}", "Accept-Language": "zh-CN"}
payload = {
    "mode": "auto",
    "task": "读取销售表，分析异常，生成PPT",
    "filters": {
        "labels": ["knowledge-work", "code"],
        "quality": {"completeness": {"min": "Average"}}
    },
    "limit": 2,
    "locale": "zh-CN"
}
response = requests.post(
    url, headers=headers, json=payload,
    timeout=(10, 300), allow_redirects=False,
)
response.raise_for_status()
result = response.json()
print(json.dumps(result, ensure_ascii=False, indent=2))
```

**版本实测 · HTTP 200**

```json
{
  "code": 0,
  "msg": "获取成功",
  "data": {
    "items": [
      {
        "namespace": "example",
        "slug": "skill-1",
        "latestVersion": "1.0.2",
        "displayName": "示例技能 1",
        "summary": "<平台简介已隐藏>",
        "source": "platform",
        "rank": 1,
        "matchType": "semantic",
        "fitReason": "<匹配依据已隐藏>",
        "metadata": {
          "name": "package-1",
          "description": "<原始描述已隐藏>"
        },
        "labels": [
          {
            "slug": "knowledge-work",
            "type": "RECOMMENDED",
            "displayName": "知识工作"
          }
        ],
        "evaluation": {
          "ootb": "yes",
          "os": "nonUniversal",
          "supportedOs": [
            "win",
            "linux",
            "macos"
          ],
          "capabilities": [
            "数据分析"
          ],
          "domain": "偏通用",
          "orientation": "方法主导",
          "quality": {
            "safety": "Good",
            "completeness": "Good",
            "actionability": "Good",
            "maintainability": "Good",
            "cost_awareness": "Good"
          }
        },
        "download": {
          "type": "api",
          "url": "https://registry.example/api/v1/skills/example/skill-1/versions/1.0.2/download?skillId=101",
          "obsUri": "obs://example-bucket/example/packages/version-1/bundle.zip"
        },
        "stepIds": [
          1
        ],
        "stepMatches": [
          {
            "stepId": 1,
            "score": 95,
            "specialist": true,
            "fitReason": "<步骤依据已隐藏>"
          }
        ]
      },
      {
        "namespace": "example",
        "slug": "skill-2",
        "latestVersion": "0.0.1",
        "displayName": "示例技能 2",
        "summary": "<平台简介已隐藏>",
        "source": "platform",
        "rank": 2,
        "matchType": "semantic",
        "fitReason": "<匹配依据已隐藏>",
        "metadata": {
          "name": "package-2",
          "description": "<原始描述已隐藏>"
        },
        "labels": [
          {
            "slug": "knowledge-work",
            "type": "RECOMMENDED",
            "displayName": "知识工作"
          }
        ],
        "evaluation": {
          "ootb": "yes",
          "os": "universal",
          "supportedOs": [
            "win",
            "linux",
            "macos",
            "Android",
            "ios",
            "HarmonyOS"
          ],
          "capabilities": [
            "PPT"
          ],
          "domain": "高度专业",
          "orientation": "方法主导",
          "quality": {
            "safety": "Good",
            "completeness": "Good",
            "actionability": "Good",
            "maintainability": "Good",
            "cost_awareness": "Good"
          }
        },
        "download": {
          "type": "api",
          "url": "https://registry.example/api/v1/skills/example/skill-2/versions/0.0.1/download?skillId=102",
          "obsUri": "obs://example-bucket/example/packages/version-2/bundle.zip"
        },
        "stepIds": [
          2
        ],
        "stepMatches": [
          {
            "stepId": 2,
            "score": 95,
            "specialist": true,
            "fitReason": "<步骤依据已隐藏>"
          }
        ]
      }
    ],
    "nextCursor": "<请使用自己响应中的游标>",
    "steps": [
      "读取销售表数据并识别其中的异常记录",
      "基于异常分析结果生成PPT演示文稿"
    ],
    "recommendation": {
      "primary": [
        1,
        2
      ],
      "minimum": [
        1,
        2
      ]
    }
  },
  "timestamp": "2026-12-30T08:40:26.551296591Z",
  "requestId": "<请求 ID 已隐藏>"
}
```

服务把任务拆成两步。`primary = [1, 2]` 表示两个步骤分别推荐累计结果中的第 1、2 项。可用 `nextCursor` 继续获取匹配。模型也可能规划出不同的步骤。

## 4. 手动分步 · manual

先提取 PDF 表格，再整理成 Excel。同时勾选通用与非通用，查找支持 Windows 和 Linux 的技能。Python 字符串中的 `\n` 表示一次换行。两个步骤共同使用一个候选窗口、分页游标和结果列表。完整度使用 `in` 指定两个可接受等级。

```python
import json, os
import requests

url = "https://registry.example/api/v1/skills/discover"
token = os.environ["SKILLHUB_API_TOKEN"]
headers = {"Authorization": f"Bearer {token}", "Accept-Language": "zh-CN"}
payload = {
    "mode": "manual",
    "task": "提取 PDF 文档中的表格\n把表格整理成 Excel 文件",
    "filters": {
        "quality": {"completeness": {"in": ["Average", "Good"]}},
        "os": ["universal", "nonUniversal"],
        "supportedOs": ["win", "linux"]
    },
    "limit": 2,
    "locale": "zh-CN"
}
response = requests.post(
    url, headers=headers, json=payload,
    timeout=(10, 300), allow_redirects=False,
)
response.raise_for_status()
result = response.json()
print(json.dumps(result, ensure_ascii=False, indent=2))
```

**版本实测 · HTTP 200**

```json
{
  "code": 0,
  "msg": "获取成功",
  "data": {
    "items": [
      {
        "namespace": "example",
        "slug": "skill-1",
        "latestVersion": "0.0.1",
        "displayName": "示例技能 1",
        "summary": "<平台简介已隐藏>",
        "source": "platform",
        "rank": 1,
        "matchType": "semantic",
        "fitReason": "<匹配依据已隐藏>",
        "metadata": {
          "name": "package-1",
          "description": "<原始描述已隐藏>"
        },
        "labels": [
          {
            "slug": "knowledge-work",
            "type": "RECOMMENDED",
            "displayName": "知识工作"
          }
        ],
        "evaluation": {
          "ootb": "yes",
          "os": "universal",
          "supportedOs": [
            "win",
            "linux",
            "macos",
            "Android",
            "ios",
            "HarmonyOS"
          ],
          "capabilities": [
            "通用办公"
          ],
          "domain": "高度专业",
          "orientation": "方法主导",
          "quality": {
            "safety": "Good",
            "completeness": "Good",
            "actionability": "Good",
            "maintainability": "Good",
            "cost_awareness": "Good"
          }
        },
        "download": {
          "type": "api",
          "url": "https://registry.example/api/v1/skills/example/skill-1/versions/0.0.1/download?skillId=101",
          "obsUri": "obs://example-bucket/example/packages/version-1/bundle.zip"
        },
        "stepIds": [
          1
        ],
        "stepMatches": [
          {
            "stepId": 1,
            "score": 95,
            "specialist": true,
            "fitReason": "<步骤依据已隐藏>"
          }
        ]
      },
      {
        "namespace": "example",
        "slug": "skill-2",
        "latestVersion": "0.0.1",
        "displayName": "示例技能 2",
        "summary": "<平台简介已隐藏>",
        "source": "platform",
        "rank": 2,
        "matchType": "semantic",
        "fitReason": "<匹配依据已隐藏>",
        "metadata": {
          "name": "package-2",
          "description": "<原始描述已隐藏>"
        },
        "labels": [
          {
            "slug": "knowledge-work",
            "type": "RECOMMENDED",
            "displayName": "知识工作"
          }
        ],
        "evaluation": {
          "ootb": "yes",
          "os": "nonUniversal",
          "supportedOs": [
            "win",
            "linux",
            "macos"
          ],
          "capabilities": [
            "通用办公"
          ],
          "domain": "高度专业",
          "orientation": "方法主导",
          "quality": {
            "safety": "Good",
            "completeness": "Good",
            "actionability": "Good",
            "maintainability": "Good",
            "cost_awareness": "Good"
          }
        },
        "download": {
          "type": "api",
          "url": "https://registry.example/api/v1/skills/example/skill-2/versions/0.0.1/download?skillId=102",
          "obsUri": "obs://example-bucket/example/packages/version-2/bundle.zip"
        },
        "stepIds": [
          2
        ],
        "stepMatches": [
          {
            "stepId": 2,
            "score": 98,
            "specialist": true,
            "fitReason": "<步骤依据已隐藏>"
          }
        ]
      }
    ],
    "nextCursor": "<请使用自己响应中的游标>",
    "steps": [
      "提取 PDF 文档中的表格",
      "把表格整理成 Excel 文件"
    ],
    "recommendation": {
      "primary": [
        1,
        2
      ],
      "minimum": [
        1,
        2
      ]
    }
  },
  "timestamp": "2026-12-30T08:40:09.589502621Z",
  "requestId": "<请求 ID 已隐藏>"
}
```

本次首屏的两个候选分别来自通用和非通用范围。第一项支持全部六种系统，第二项支持 Windows、Linux 和 macOS。`[1, 2]` 表示两个步骤分别首选第一项、第二项。若只要非通用技能，改用 `"os": ["nonUniversal"]` 并保留 `supportedOs`。想比较市场总数时可接着运行第 7 节的市场查询。

## 5. 请求字段

首次请求只要求 `task` 和合法身份。最小请求体为 `{"task":"将会议纪要整理成待办清单"}`。

| 字段 | JSON 类型 | 范围、默认值与用途 |
| --- | --- | --- |
| `task` | 字符串，必填 | 去除首尾空白后为 1 至 1000 个 Unicode 码点。手动模式有额外行数规则 |
| `mode` | 字符串 | `direct`（默认）、`auto`、`manual` |
| `namespace` | 字符串 | 一个有权访问的命名空间 slug，不加 `@`。省略表示全部可见空间 |
| `source` | 字符串 | `all` 全部（任务接口默认）、`platform` 平台管理、`github` GitHub 同步管理 |
| `locale` | 字符串 | 有效语言标签，如 `zh-CN`、`en-US`、`ko-KR`、`ru-RU`。用于匹配理由，省略时使用请求语言。`Accept-Language` 影响响应消息和标签显示名。原始描述不自动翻译 |
| `limit` | 整数 | 1 至 20，默认 8。多步共用每页上限 |
| `topK` | 整数 | 10 至 500，默认 100。召回阶段保留的候选上限，不保证最终返回这么多项 |
| `cursor` | 字符串 | 首屏省略。续页原样发送上一次的 `data.nextCursor`，最长 68 个字符 |
| `filters` | 对象 | 省略或传 `{}` 表示不增加业务筛选条件。三种模式共用 |

`limit` 与 `topK` 必须是 JSON 整数。数字字符串、浮点数、未知字段、错误的枚举拼写会导致 HTTP 400。请省略不用的筛选字段，不传 `null` 或空数组。

## 6. 筛选字典与组合

当前共 12 个筛选字段、76 个选项。业务条件先限定召回范围，再进行排序与匹配。未标注的值无法满足相应条件。模型可能不推荐任何候选，因此符合筛选条件的市场数量可能多于任务推荐数量。

### 6.1 开箱即用与系统 · 10 项

| 字段 | 可选值 | 含义 |
| --- | --- | --- |
| `ootb` | `"yes"`、`"no"` | 无需或需要额外配置 URL、API 密钥或令牌等。使用原始卡片 `dependency.is_ootb`，管理员“已配置”标记单独保留 |
| `os` | `["universal"]`、`["nonUniversal"]`、`["universal","nonUniversal"]` | 可选字符串数组。两个范围取并集。省略表示不限范围，包含未标注的技能 |
| `supportedOs` | `win`、`linux`、`macos`、`Android`、`ios`、`HarmonyOS` | 可选字符串数组，仅在 `os` 包含 `nonUniversal` 时允许。非通用技能须同时支持全部已选系统，通用技能仍保留 |

| 界面名称 | Windows | Linux | macOS | Android | iOS | HarmonyOS |
| --- | --- | --- | --- | --- | --- | --- |
| 系统标识 | `win` | `linux` | `macos` | `Android` | `ios` | `HarmonyOS` |

**一次查找所有支持 Windows 的技能。** 在“高级筛选 → 环境与定位”同时勾选“通用”和“非通用”，再勾选 Windows。请求中的 `filters` 传 `{"os":["universal","nonUniversal"],"supportedOs":["win"]}`。继续勾选 Linux 后，通用技能仍全部保留，非通用技能须同时支持 Windows 和 Linux。两类均须满足访问权限及其他筛选条件。

| 条件 | 参与筛选的版本 | 市场实测数量 |
| --- | --- | ---: |
| 省略两项 | 不限系统，包含未标注项 | 259 |
| `"os":["universal"]` | 全部六种系统 | 211 |
| `"os":["nonUniversal"]` | 一至五种系统 | 48 |
| 两类都选，不选具体系统 | 仅有有效系统标注的版本 | 259 |
| 两类都选，勾选 Windows | 通用 211 加非通用 45 | 256 |
| 两类都选，勾选 Windows 和 Linux | 通用 211 加非通用 40 | 251 |

以上为验收快照中同一成员在同一命名空间、`source=all` 下的 `data.total`。任务检索还要按相关性推荐，实际条数可能更少。当前快照全部有标注，因此不选和双选的数量恰好相同。

**兼容与续页。** 新调用请用数组。旧字符串 `"os":"universal"` 和 `"os":"nonUniversal"` 分别等同于对应单元素数组。两个数组均按集合去重，交换顺序、重复选项或切换等价写法可以续页。增减范围或具体系统后需从首屏重新检索。网页取消“非通用”会清空二级条件。“全部”清除两项限制。

**错误处理。** 标识区分大小写。两个字段均不可传空数组、`null`、非字符串元素或未知标识。`supportedOs` 只接受数组，去重后允许 1 至 5 项。未选择非通用时传入该字段，或选满六种系统都会返回 HTTP 400。`msg` 指向出错字段。需要全部六种时仅传 `{"os":["universal"]}`。合法零命中返回 HTTP 200，任务检索仍需检查 `nextCursor`。

**返回规则。** `data.items[].evaluation.os` 仍为单个分类字符串或 `null`。`evaluation.supportedOs` 按上表系统顺序返回推荐版本实际支持的完整列表。例如请求 Windows 和 Linux 时，`xlsx` 仍返回 `["win","linux","macos"]`。卡片缺失、空或含未知标识时返回 `"os": null` 和 `"supportedOs": []`，不匹配任何明确的系统条件。

### 6.2 大类与专项能力 · 41 项

`labels` 传英文 slug 数组，`capabilities` 传原始专项名称数组，大小写和空格需一致。下表来自线上 `GET /api/v1/labels` 和 `GET /api/web/labels/capabilities`，前者也可用 `GET /api/web/labels`。这些字典接口可匿名读取，返回值分别位于 `data` 中的大类数组和专项名称到大类 slug 的映射。接入方可定期读取字典以跟随分类调整。

| 大类 | labels 可选值 | capabilities 可选值 |
| --- | --- | --- |
| 系统操控 | `system-control` | `CUA`、`软件操控`、`鸿蒙设备操控` |
| 知识工作 | `knowledge-work` | `PPT`、`互动教育`、`人工智能与机器学习`、`数学解题与计算`、`数据分析`、`方案策划`、`知识获取`、`科研研究`、`通用办公`、`金融` |
| 前端产物 | `frontend` | `3D建模`、`游戏生成`、`网页设计`、`轻应用生成` |
| 代码 | `code` | `安全`、`开发和运维工具`、`数据系统`、`昇腾算子生成`、`软件工程` |
| 专业工作 | `professional` | `AI4Chip Design`、`医疗健康`、`工程设计与制造`、`法律政策` |
| 多模态理解 | `multimodal-understanding` | `图片理解`、`视频理解`、`音频理解` |
| 多模态生成编辑 | `multimodal-generation` | `图片生成编辑`、`视频生成编辑`、`音频生成编辑` |
| 其他 | `other` | `其他` |

大类与专项内部和彼此之间均取并集。`{"labels":["code"],"capabilities":["数据分析"]}` 可命中任意代码类技能，也可命中其他大类中具备数据分析专项的技能。它不会自动纳入整个知识工作大类。重复命中同一版本只返回一次。

### 6.3 领域与方法定位 · 10 项

| 数组字段 | 五个可选值，按轴顺序列出 |
| --- | --- |
| `domain` 领域专属性 | `高度通用`、`偏通用`、`均衡`、`偏专业`、`高度专业` |
| `orientation` 方法与知识倾向 | `方法主导`、`偏方法`、`均衡`、`偏知识`、`知识主导` |

单轴内多选取并集，两个轴都传入时必须分别满足。两个“均衡”属于不同字段。

### 6.4 质量 · 15 项

| `quality` 下的字段 | 含义 | 从低到高 |
| --- | --- | --- |
| `safety` | 安全性 | `Poor`、`Average`、`Good` |
| `completeness` | 完整度 | `Poor`、`Average`、`Good` |
| `actionability` | 可操作性 | `Poor`、`Average`、`Good` |
| `maintainability` | 可维护性 | `Poor`、`Average`、`Good` |
| `cost_awareness` | 成本意识 | `Poor`、`Average`、`Good` |

每个维度恰好选择一种写法。`{"min":"Average"}` 接受 Average 或 Good，`{"in":["Average"]}` 仅接受 Average，`{"in":["Poor","Good"]}` 可选择不连续的等级。不同维度同时满足。卡片安全性评价独立于平台的安全扫描。

### 6.5 完整组合示例

以下对象可直接用作 `payload["filters"]`。任一大类或专项能力命中即可通过能力条件。其余条件均需同时满足，所有分步都会应用同一组条件。如果只有最后一步需要 PPT，建议在任务文本中描述该步骤。

```json
{
  "ootb": "yes",
  "os": ["universal", "nonUniversal"],
  "supportedOs": ["win", "linux"],
  "labels": ["knowledge-work", "code"],
  "capabilities": ["数据分析", "PPT"],
  "domain": ["偏专业", "高度专业"],
  "orientation": ["方法主导", "偏方法"],
  "quality": {
    "safety": {"min": "Good"},
    "completeness": {"in": ["Average", "Good"]},
    "actionability": {"min": "Good"},
    "maintainability": {"min": "Average"},
    "cost_awareness": {"min": "Average"}
  }
}
```

## 7. 读取推荐结果

| 字段 | 说明 |
| --- | --- |
| `code`、`msg` | 成功时 `code = 0`。`msg` 为本地化提示，程序请使用状态码与字段判断 |
| `timestamp`、`requestId` | 服务端时间与请求追踪标识。排查错误时保留这两项，无需提供凭证 |
| `data.items` | 本页结果数组。`[]` 是合法结果 |
| `data.nextCursor` | 可继续时提供的游标，缺失时停止 |
| `data.steps` | 分步模式的步骤文本，按执行顺序排列 |
| `data.recommendation.primary` | 每个步骤的首选技能位置 |
| `data.recommendation.minimum` | 覆盖已匹配步骤时尽量少用技能的分配，同一位置可重复出现 |

每个 `items[]` 的固定内容与筛选开关无关。缺失的声明和评价标量保留为 `null`，标签和专项列表为空时返回 `[]`。分步专用字段在单段检索中通常省略。

| 结果字段 | 说明 |
| --- | --- |
| `namespace`、`slug`、`latestVersion` | 命名空间、技能标识和本次命中的可下载版本 |
| `displayName`、`summary`、`source` | 平台显示名、简介和来源，来源为 `platform` 或 `github` |
| `rank`、`matchType`、`fitReason` | 本页从 1 开始的序号，匹配方式 `exact` 精确、`lexical` 词法、`semantic` 语义、`hybrid` 融合，以及匹配理由 |
| `metadata.name`、`metadata.description` | 该版本 SKILL.md 声明的原始名称和描述。原名可能与平台 slug 不同 |
| `labels[]` | 大类项，含 `slug`、`type`、`displayName` |
| `evaluation` | 该版本的 `ootb`、`os`、`supportedOs`、`capabilities`、`domain`、`orientation` 和 `quality`。质量响应直接给出各等级字符串 |
| `download.type`、`download.url` | `api` 和指向同一版本的 HTTPS 地址，可能带消歧用的 `skillId`。请原样使用返回地址 |
| `download.obsUri` | 同一 ZIP 在对象存储中的位置。未开放位置展示、对象不存在、临时打包或无法确认持久化对象时为 `null` |
| `stepIds[]` | 匹配的步骤编号，从 1 开始 |
| `stepMatches[]` | `stepId` 对应步骤，`score` 为 1 至 100 的匹配分，`specialist` 表示是否为核心专长，`fitReason` 给出该步依据。匹配分不能当作成功概率 |

### 下载指定版本

以有权限的 SkillHub 身份 GET `download.url`。可能直接返回 ZIP，也可能返回 HTTP 302。请核对跳转目标，跨站下载不得转发 SkillHub 令牌或 Cookie。临时下载地址也不要写入日志。直接用 OBS SDK 或 obsutil 访问 `obsUri` 需要单独的 OBS 读取权限，不计入 SkillHub 下载统计。

### 市场关键词查询

`GET /api/web/skills` 可使用同一 `filters` 对象的 JSON 字符串。`requests` 的 `params` 会完成 URL 编码。保留旧参数 `label`（可重复），与 `filters.labels` 及 `filters.capabilities` 一并取并集。`q` 为关键词，`namespace`、`source` 可选，`sort` 可用 `relevance`、`downloads`、`newest`，`page` 从 0 开始，`size` 默认 20，`include=labels` 返回标签。市场响应为 `items`、`total`、`page`、`size`，任务检索使用游标。

```python
# 接在第 4 节后运行，复用 headers 和 payload，比较同一组范围和系统条件
market = requests.get(
    "https://registry.example/api/web/skills",
    headers=headers,
    params={"source": "all", "page": 0, "size": 1,
            "filters": json.dumps(payload["filters"], ensure_ascii=False)},
    timeout=(10, 60), allow_redirects=False,
)
market.raise_for_status()
print(market.json()["data"]["total"])
```

## 8. 续页与跨页分配

有 `nextCursor` 时，即使本页 `items` 为空也可能有后续结果。除加入游标外保持身份、任务、模式、范围、语言、数量和筛选条件不变。等价的选项重排、去重不会改变语义。分步游标由当前服务进程暂存，最长 10 分钟，也可能因重启或缓存淘汰提前失效。权限、模型或候选顺序变化可能使旧游标无效。收到游标错误时需重新从首屏开始。

分配数组按步骤排列，数字为**所有已加载页顺序拼接后的 1 基位置**。`0` 表示暂未覆盖。每次续页后，即使当前页为空，也用最新分配替换旧分配。不要用本页 `rank` 直接索引分配结果。

```python
# 接在任一主示例后运行。最多再读取两页，控制调用次数
data = result["data"]
items = list(data["items"])
for _ in range(2):
    cursor = data.get("nextCursor")
    if not cursor:
        break
    page = requests.post(
        url, headers=headers, json={**payload, "cursor": cursor},
        timeout=(10, 300), allow_redirects=False,
    )
    page.raise_for_status()
    data = page.json()["data"]
    items.extend(data["items"])

print("累计候选数", len(items))
for name, positions in data.get("recommendation", {}).items():
    print(name, [items[pos - 1]["slug"] if pos else None for pos in positions])
```

## 9. 自动拆解进度流

仅 `mode="auto"` 的首屏支持请求头 `X-Discovery-Progress: true`。默认返回一个 JSON 响应包。开启进度流后应检查 `Content-Type`，若为 `application/x-ndjson` 则逐行解析。中间事件包含 `stage` 和 `steps`，最后一行为正常响应包或错误包。阶段依次为 `PLANNING`、`RETRIEVING`、`SELECTING`、`ASSEMBLING`，没有候选时可能跳过筛选。连接建立后即使 HTTP 已返回 200，末行的 `code` 仍可能非零。

```python
# 复用第 3 节的 url、headers 和 payload，替换该节发请求及打印结果的部分
with requests.post(
    url, json=payload, stream=True,
    headers={**headers, "X-Discovery-Progress": "true"},
    timeout=(10, 300), allow_redirects=False,
) as response:
    response.raise_for_status()
    if "application/x-ndjson" in response.headers.get("Content-Type", ""):
        result = None
        for line in response.iter_lines(chunk_size=1):
            if not line:
                continue
            event = json.loads(line)
            if "stage" in event:
                print(event["stage"], event.get("steps", []))
            elif "code" in event:
                result = event
        if result is None:
            raise RuntimeError("响应中断，未收到最终结果")
    else:
        result = response.json()
    if result["code"] != 0:
        raise RuntimeError(result.get("msg", "检索失败"))
    print(json.dumps(result["data"], ensure_ascii=False, indent=2))
```

## 10. 排查错误与空结果

| 观察到的情况 | 建议操作 |
| --- | --- |
| TLS 证书校验失败 | 确认 HTTPS 地址与证书一致，并检查 `REQUESTS_CA_BUNDLE` 路径、证书有效期及可信来源 |
| HTTP 200，`items=[]` | 先看 `nextCursor`。再检查当前账号可见范围、来源、筛选条件与具体任务是否匹配。服务不会自动放宽硬条件 |
| HTTP 400 | 检查 `msg` 中的字段路径、大小写、JSON 类型、空列表、未知字段、冲突操作符、步骤行数或过期游标 |
| HTTP 401 | 检查完整 Bearer 令牌、有效期和账号状态。网页重新登录 |
| HTTP 403 | 核对 `skill:read`、命名空间权限和会话的 CSRF 请求头 |
| HTTP 429 | 降低并发，稍后再试。此部署的已登录任务查询与市场搜索共用每 60 秒 60 次的搜索限额 |
| HTTP 5xx 或模型不可用 | 保留请求 ID，稍后有限重试。也可切回市场关键词查询 |

捕获 `requests.HTTPError` 时可通过 `exc.response.status_code` 查看状态码。如果响应是 JSON，可查看 `exc.response.json().get("msg")`。不要打印包含身份信息的请求头。

**实测错误**　发送 `{"task":"分析销售表","filters":{"os":"linux"}}` 返回 HTTP 400。`os` 只接受覆盖范围。

```json
{
  "code": 400,
  "msg": "请求字段 filters.os 无效。",
  "data": null,
  "timestamp": "2026-12-30T06:28:30.757772724Z",
  "requestId": "<请求 ID 已隐藏>"
}
```

**实测空结果**　发送 `{"task":"分析销售表","source":"github"}` 返回 HTTP 200。结果取决于当时的可见数据。

```json
{
  "code": 0,
  "msg": "获取成功",
  "data": {
    "items": []
  },
  "timestamp": "2026-12-30T06:28:33.748793524Z",
  "requestId": "<请求 ID 已隐藏>"
}
```
