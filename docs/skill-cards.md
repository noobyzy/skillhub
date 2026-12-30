# Skill Card 导入与独立部署

## 使用方法

1. 用有 `SUPER_ADMIN` 角色的浏览器账号登录，创建或加入目标团队命名空间。进入 `/dashboard/publish`，展开「批量导入技能与身份证」。
2. 选择配套的 `.tar.gz` 和 `.json`，选中目标团队。默认仅命名空间成员可见。敏感数据不得公开。
3. 点击「上传并预检」，核对来源路径、版本、冲突和警告。确认可接受的警告后提交。每个技能单独提交事务。中断后重新选择相同文件，已完成的项目会跳过。
4. 在 `/space/<namespace>` 选择分类，或在技能市场叠加关键词、命名空间和分类。进入带卡片的版本，查看「技能身份证」。无卡片版本仍显示原概述。
5. 请先检查安全审计。`dependency.is_ootb` 的 `yes` 仅表示无需额外配置，`no` 表示需要额外设置 URL、API、密钥或令牌等。未标注时不推断。卡片的安全性评分与平台扫描结果各自独立，不能据此认定脚本可以安全执行。管理员直接发布的版本可能在扫描有风险时仍可下载。

## 文件格式与更新

假设归档内有 `group/example/SKILL.md`，下面是一份最小卡片文件。批次内 `source.file_path` 的 `::` 后部分与归档路径一致。请使用规范的相对路径和普通文件。链接、重复路径、重复 JSON 键和无法匹配的卡片会被拒绝。卡片目录以外的合集文件留在原归档中。

```json
{
  "generated_at": "2026-01-01T12:00:00Z",
  "total_skills": 1,
  "cards": {
    "group/example": {
      "identity": { "name": "example", "description": "Example" },
      "source": { "file_path": "skills.tar.gz::group/example/SKILL.md" },
      "dependency": { "is_ootb": "no" },
      "capability": { "special_capability": ["软件工程", "通用办公"] }
    }
  }
}
```

- `GET /api/web/labels/capabilities` 返回 32 个专项能力和「其他」的映射。每张卡片选 1 至 3 个不同子项。「其他」只能单选。
- 版本依次取 `_meta.json`、`SKILL.md`、`0.0.1`。同批次重名时优先用目录名区分，必要时追加来源摘要。导入保留原始文件，另存版本快照 `skill_version.parsed_metadata_json.skillCard`，包含原卡片标识和批次生成时间。
- 同坐标、同版本、同文件路径及 SHA-256 时，卡片相同则跳过，有变化则只更新卡片。更新卡片仍需选择配套归档做核验。同版本文件不同则拒绝覆盖。其他所有者的同名技能需先处理归属冲突。
- Flyway V160、V161 创建能力映射和标签同步触发器。只用当前已发布版本生成自动标签，同类去重。切换版本或修改卡片时保留额外的手工标签。

## 单机部署

在现有 [部署配置](09-deployment.md) 基础上使用 Java 21、PostgreSQL 16、Redis 7 和独立扫描服务。构建后端用 `cd server && ./mvnw -pl skillhub-app -am package -DskipTests`，前端在仓库根目录执行 `make build-frontend`。正式环境关闭模拟认证和首次管理员初始化，数据库凭据与下载匿名标识密钥由服务器安全配置提供。更新前备份数据库、对象存储、旧 JAR 和前端目录，确认数据库与存储属于同一时间点。

仅在受控的专用实例启用大文件配置。下列变量供后端使用。已有 Spring 配置时把 `cards` 追加到活动配置列表。数据库迁移随应用启动执行。

```sh
SPRING_PROFILES_ACTIVE=cards
SKILLHUB_DATA_DIR=/data/skillhub
SKILLHUB_PUBLIC_BASE_URL=https://registry.example.org:8082
SKILLHUB_SECURITY_SCANNER_ENABLED=true
SKILLHUB_SECURITY_SCANNER_MODE=upload
SKILLHUB_SECURITY_SCANNER_URL=http://127.0.0.1:8000
SESSION_COOKIE_SECURE=true
```

### 数据盘和服务账户

单机默认数据根目录为 `/data/skillhub`。安装前先用 `mountpoint /data` 确认数据盘已挂载，并配置开机自动挂载。该根目录由 root 管理，权限 `0711`，各服务分别拥有自己的子目录。只把 `web/current` 设为站点根目录。源码、程序和系统日志保持原安装位置。

| 相对路径 | 用途 | 所有者 |
|---|---|---|
| `storage`、`imports` | 技能包、附件、分片和预检 | skillhub |
| `tmp`、`authoring`、`work` | 上传临时文件、校验工作区、应用工作目录 | skillhub |
| `scanner` | 扫描器临时文件 | skillscan |
| `nginx/body`、`nginx/proxy` | 请求体和代理临时文件 | www-data |
| `web/current` | 指向当前静态前端版本的符号链接 | root |
| `postgresql/16/main` | PostgreSQL 16 数据目录 | postgres |
| `redis` | Redis 持久化目录 | redis |

应用默认读写 `/data/skillhub/storage`。`STORAGE_BASE_PATH`、`SKILLHUB_CARDS_STAGING`、`SKILLHUB_UPLOAD_TEMP`、`SKILLHUB_AUTHORING_WORKSPACE_ROOT` 可分别覆盖具体路径。自定义 `SKILLHUB_DATA_DIR` 时也要同步调整 Nginx 和 systemd 模板中的绝对路径。开发环境如无权写入 `/data`，可以将 `SKILLHUB_DATA_DIR` 指向有写权限的开发目录。

在独立的 Debian 或 Ubuntu 部署中，先创建上表中的目录并分配权限。将 [systemd 配置](../deploy/cards/systemd/) 下的 `<服务名>.conf` 安装为 `/etc/systemd/system/<服务名>.service.d/60-skillhub-data.conf`，执行 `systemctl daemon-reload`。配置包含挂载依赖、临时目录和 Redis 写入权限。必须另外设置 PostgreSQL 的 `data_directory` 和 Redis 的 `dir`。

迁移已有实例时，先确认数据库和 Redis 专用于本项目，备份配置、数据库、持久化文件和技能包。停止应用写入，保存 Redis 快照，关闭数据库与缓存服务后保留属主和权限复制数据，逐文件校验再切换目录。保留原目录直至验收完成。启动后核对 `SHOW data_directory`、`redis-cli CONFIG GET dir`、`/api/v1/health`、已发布版本及文件摘要。恢复业务写入后回退时要先同步新增数据。

### 网关和扫描服务

扫描服务单独设置 `SKILLHUB_SCANNER_MAX_UPLOAD_SIZE_BYTES=9223372036854775807`。网关、Spring multipart 和发布策略均需同步调整。实际容量仍受磁盘、内存、Java 数据结构及超时限制。暂存目录仅供后端服务账户读写，浏览器以 4 MiB 分片上传并校验摘要，服务定期回收超过 24 小时的批次。预检计划驻留当前进程，重启后重新预检。多实例需要保证同批请求落到同一进程。

[独立 Nginx 配置生成器](../deploy/cards/render-nginx.py) 复用仓库的请求头和访问日志规则。它假定后端仅在本机 8080 端口监听，前端 `web/dist` 部署到 `/data/skillhub/web/current`，证书和私钥分别位于 `/etc/ssl/certs/skillhub.crt` 和 `/etc/ssl/private/skillhub.key`。在独立站点上运行 `python3 deploy/cards/render-nginx.py registry.example.org`，将域名替换为实际地址。检查输出后安装到 Nginx 的 HTTP 配置目录，运行 `nginx -t` 后重载。该配置使用 HTTPS 8082 作为主入口，保留 HTTPS 443，HTTP 80 除证书验证路径外重定向到 8082，取消本实例的固定请求体限制。请按访问范围设置网络边界，监控磁盘与扫描队列。

## 在独立部署中启用按任务找技能

登录后打开 `/search`，取消「仅收藏」和分类筛选，选择「按任务找技能」。默认搜索当前账号可见、可下载的所有来源。显式选择来源时沿用筛选。输入 `@high-stars 提取 YouTube 视频字幕并总结内容` 可限定命名空间。任务限 1,000 个字符。索引更新或上游临时不可用时，可重试或手动切回「关键词搜索」。

### 任务搜索方式

在技能市场选择「按任务找技能」后，自行选择输入方式。系统不会根据长度自动切换模式。三种模式都支持开头的 @namespace 限定和来源筛选。总长度上限为 1,000 个 Unicode 字符。

| 方式 | 输入示例 | 处理方式 |
|---|---|---|
| 单段任务（默认） | 提取 YouTube 字幕并总结内容 | 沿用原先的精确查找、关键词与向量召回、证据筛选，不调用任务拆解 |
| 自动拆解 | 将访谈录音转写、整理到 Excel，最后制作汇报 PPT | LLM 提炼摘要、1–8 个有序步骤和必要约束 |
| 手动分步 | 分三行输入录音转写、整理表格、制作 PPT | 每个非空行是一个步骤，支持 2–8 步，保留顺序，跳过自动拆解 |

后两种模式将概述和步骤组成一次批量向量请求，按步骤分别进行关键词和向量检索。各步骤先按倒数排名融合，保留最多 15 个候选，概述保留最多 30 个。按轮次交错取出各列表的候选，按版本去重并应用整体 topK。筛选模型每批最多处理 20 个候选，在同一请求内为每个匹配的步骤给出文档片段编号、1–100 的匹配分和是否属于核心用途。分步页面一次接收最多 20 个技能，避免因展示上限过小而再次筛选同批候选。直接查找仍为每页最多 8 个。继续加载才会筛选下一批。点击卡片定位、展开依据和计算组合均无需请求模型。

#### 自动拆解进度

提交自动拆解后，页面显示已用时间和当前阶段。服务端依次报告拆解任务、检索候选技能、筛选匹配技能、汇总推荐。规划完成时即可阅读子任务清单。模型一次处理整批候选，因此不会按子任务逐条倒计时。没有候选时跳过筛选。命中缓存或汇总耗时很短时，阶段可能一闪而过。已用时间从提交开始计时，不用于推测完成比例。

进度和结果通过一次请求传输，不轮询，也不额外调用模型。出现中断或模型超时时，可以在页面重试。关闭结果面板会停止浏览器读取，已在模型端执行的调用可能仍会完成。反向代理需允许流式响应，读取超时应长于模型调用时限。使用本地模型代理时，更新生成的代理配置以避免旧的 29 秒限制提前中断 LLM 请求。

#### 如何读分步推荐

- 同一命名空间、技能标识和版本只展示一张完整卡片。优先放在它作为首选且得分最高的步骤，没有入选时放在得分最高的步骤。其他步骤可以跳到卡片或单独展开该步的文档依据。保留没有结果的步骤。
- **首选**考虑所有已加载步骤的分配。每个步骤采用模型给的匹配分，核心用途加 3 分，整套分配中每个不同技能再加 5 分。总分最高的方案胜出。两个步骤可以共用技能，明显更差的替代项不会仅因去重而成为首选。页面显示原始匹配分，不能将它解释为向量相似度或成功概率。
- **最少安装组合**先最小化技能数，再比较匹配分与核心用途加分之和。例如建表、公式汇总和绘图各自可以有不同首选，若一个技能能支持三步，组合只列这个技能。计算范围限于已加载且具备文档依据的匹配，未扣除本机已安装技能。没有匹配的步骤不会被计入覆盖范围。点击组合中的名称只定位到技能卡片，不会自动安装或执行。
- 继续加载后两套分配都会重新计算。最多 8 个步骤对应 256 种覆盖状态，服务端通过动态规划精确求解，方案相同时保留先得到的结果。详情见[接口中的跨页位置](06-api-design.md#按任务发现技能验证环境)。

自动拆解的摘要、步骤及约束按账号、任务摘要键和模型身份在本进程内缓存，最多 10 分钟、512 项。手动模式直接读取各行。计划和向量均不替代权限检查。模型可将一项要求细分，若步骤顺序必须精确控制，请选手动分步。

此配置使用 PostgreSQL 全文检索与 `qwen3-embedding-4b` 的 512 维向量召回候选，再由 `qwen3.8-flash` 筛选。原生阈值过滤器与大模型筛选器互斥。可以另行启用下文的重排步骤。保留原有可见性、下载就绪条件和卡片显示，卡片评分与 `is_ootb` 不参与排序。推荐结果也可能包含安全扫描标记的技能，安装前请查看审计。

- 同一账号在同一进程内重复搜索或翻页时，最多复用 10 分钟的查询向量。每页重新查库、校验可见性和版本，并用当前文档筛选。查询向量缓存按账号、任务和向量代际的摘要隔离，最多保留 512 项和 8,388,608 个向量文本字符，不保存任务原文、权限判断或推荐结果。缓存到期、进程重启或容量不足时会重新计算。
- 更换筛选模型后请重新搜索。翻页时若候选顺序真的发生变化，网页会保留已展示结果并提示从头重试。登录失效或访问被拒绝时清空展示。模型超时或返回的引用无效时仍会提示重试，也可切换到关键词搜索。
- 建索引时，模型网关会收到符合条件的公开及命名空间技能的名称、标识、摘要和关键词。查询时会收到任务内容。每批最多向筛选模型发送 20 个可见候选的名称、最多 512 字符的描述和最多 1,000 字符的正文。网关使用 HTTP 时，这些请求及上游密钥以明文传输。仅用于已授权的网关与数据范围，优先使用受信任的 HTTPS 网关。
- 模型请求限制每段引用最多 160 个字符。服务端接受最多 200 个 Unicode 码点，仍要求逐字来自候选文档、非空、单行且没有控制字符。单条引用无效时保留其他有效推荐。非空推荐全部无效或响应格式损坏时提示重试。界面展示完整的推荐理由。
- 先备份数据库、后端和前端，在隔离环境验收。以下示例适用于已部署本项目的 Ubuntu 主机和 PostgreSQL 16，使用具有权限的系统账号执行。数据库名应按环境替换。前端开关在构建时生效，后续重建也需要保留它。

```sh
apt-get install --no-install-recommends postgresql-16-pgvector
runuser -u postgres -- psql -v ON_ERROR_STOP=1 -d skillhub -c 'CREATE EXTENSION IF NOT EXISTS vector'
VITE_SKILLHUB_DISCOVERY_ENABLED=true make build-frontend

# 在已导出 LLM_API_URL 和 LLM_API_KEY 的受限会话中执行。生成器拒绝覆盖既有文件。
dir=/data/skillhub-ops/discovery
python3 deploy/cards/render-discovery.py "$dir"
ln -s "$dir/relay.conf" /etc/nginx/conf.d/skillhub-model.conf
nginx -t && systemctl reload nginx
install -D -m 644 deploy/cards/70-discovery.conf /etc/systemd/system/skillhub.service.d/70-discovery.conf
systemctl daemon-reload
# 部署更新后的后端并重启，待索引完成后发布 web/dist。
systemctl restart skillhub
```

使用上面的默认静态配置时，生成目录权限为 `0700`，配置权限为 `0600`。Nginx 在 `127.0.0.1:981` 上通过独立凭据接收请求，只转发两个模型接口。应用的 `discovery.env` 只持有本机凭据。`relay.conf` 含上游密钥，不要分享配置、`nginx -T` 输出或环境变量。上游密钥轮换时在新的私有目录中重新生成两份文件，一起替换，检查 Nginx 配置后重载并重启应用。`deployment-v1` 是本次部署的向量版本标识，模型权重或向量语义变化时应更换标识并重建索引。

### 首页模型设置

单实例可选择在生成新配置时加上 `--settings-dir /data/skillhub/providers`。先以应用系统用户为所有者创建权限 0700 的独立目录。该选项会额外向权限 0600 的 `discovery.env` 写入部署默认服务地址、上游密钥和独立生成的设置加密密钥。开启后，Embedding 和 LLM 客户端直接访问部署默认服务或相应的管理员覆盖地址，原回环代理仍可用于可选重排。不要分享环境文件。旧版静态配置保持原行为。

已部署的站点也可以保留原有配置并注入以下环境变量。

- `SKILLHUB_DISCOVERY_SETTINGS_DIR` 为专用设置目录，`SKILLHUB_DISCOVERY_SETTINGS_KEY` 为 Base64 编码的 32 字节随机密钥。文件和密钥需要分开备份。请保留原密钥，重新生成密钥后无法读取旧覆盖文件。
- `SKILLHUB_DISCOVERY_EMBEDDING_PROVIDER_URL` 和 `SKILLHUB_DISCOVERY_EMBEDDING_PROVIDER_KEY` 配置实际的初始向量服务，`SKILLHUB_DISCOVERY_SELECTOR_PROVIDER_URL` 和 `SKILLHUB_DISCOVERY_SELECTOR_PROVIDER_KEY` 配置实际的初始聊天服务。若省略则沿用静态 endpoint 和 secret。初始向量服务必须与原向量空间一致，改变权重时同时更新 revision。
- `SKILLHUB_DISCOVERY_TRUSTED_ORIGINS` 可列出经部署方信任的内部服务，按逗号分隔，填写协议、主机和端口。其他新服务要求公网 HTTPS，禁用重定向。仅向获准接收任务、技能元数据和文档片段的服务发送请求。HTTP 仅适用于已信任的网络，传输内容未加密。
- 开启 512 维向量模式、筛选模型和前端任务入口，重启应用。以超级管理员身份打开首页或 /skills 的「模型设置」。分别选择 Embedding 和 LLM，填写 OpenAI 兼容的基础地址（通常以 /v1 结尾）、密钥、模型名、并发数与超时。保存时不进行付费探测，建议用真实搜索验证。服务端不会返回旧密钥。同地址留空沿用，更换地址必须重新输入。
- 两套配置的并发上限各为 1–64，默认各 4。单次请求超时范围为 1–120 秒，默认向量 30 秒、LLM 60 秒。管理员保存的自定义超时继续生效，恢复部署默认值后 LLM 为 60 秒。自动拆解中的规划、筛选各有独立的 60 秒默认时限，完整请求可能超过一分钟。索引和查询共用向量限额，规划和筛选共用 LLM 限额。达到上限立即提示重试。新设置对后续请求生效。多个管理员同时编辑时，过期版本会被拒绝。
- 修改向量服务地址或名称将切换索引代际。后台每批重建至多 16 个技能，直至全部就绪。服务必须支持 512 维，错误维度会被拒绝。恢复部署默认值可复用仍然有效的旧向量。仅更换密钥、调整限额、修改 LLM 不会触发向量重建。两套配置均可单独恢复默认值。

检查 `/.well-known/clawhub.json` 是否声明 `skill-discovery-v1`。在数据库执行 `SELECT generation, count(*), min(vector_dims(embedding)), max(vector_dims(embedding)) FROM skill_discovery_embedding GROUP BY generation` 核对维度与条数。用成员和非成员账号分别测试，确认非成员看不到受限技能。回退时恢复前端和旧 JAR，移除 `70-discovery.conf`，重载 systemd 并重启应用。停用本机转发并重载 Nginx，向量表可保留。

### 可选的三级检索

[查看隔离环境的推荐效果与延迟对照评估](skill-discovery-reranking-evaluation.md)。

生成配置时，`python3 deploy/cards/render-discovery.py --rerank "$dir"` 会在单独的新目录中同时生成重排配置和本机转发规则。默认省略 `--rerank` 时保持原有检索方式。修改前应核实网关有权接收任务与候选信息，并在隔离环境对比推荐命中和延迟。

启用后，`SKILLHUB_DISCOVERY_RERANKER_ENABLED=true` 与向量召回、大模型筛选同时生效，`SKILLHUB_DISCOVERY_FILTER_ENABLED` 仍为 `false`。重排使用 `qwen3-reranker-4b`，要求网关的 `/v1/rerank` 能接收 `model`、`query`、`documents`、`top_n` 和 `return_documents`，返回 `results` 数组，每项包含从零开始的 `index` 和有限数值 `relevance_score`。

- 仅发送任务和融合召回前 100 个可见候选的名称与简介。重排请求不包含正文、用户身份、卡片或凭据字段。命名空间成员可见的名称和简介也在此范围内。
- 按相关性分数降序排列，同分保留原顺序，不设分数阈值。若 API 请求超过 100 个候选，后续候选仍保持融合排序。大模型每批最多处理 20 个，精确技能标识匹配直接返回。
- 每次翻页重新召回并校验当前权限。三级模式在本机最多保存 1,024 份版本 ID 顺序，保留 5 分钟，避免模型分数波动导致重复重排。缓存失效或切换实例后重新计算顺序。版本、权限或顺序变化导致游标失效时，重新发起查询。重排服务异常或返回分数不完整会触发现有 503 提示。关闭重排可恢复两级方案，向量索引无需重建。

## 命令行下载

详情页提供 Linux 单行命令，在当前目录校验并解压到同名子目录，已有目录时停止。目标机需要 Bash、curl、GNU coreutils 和 unzip。公开版本使用直接下载地址。受限版本通过 HTTPS 生成十分钟一次性授权，兑换时核对账号、权限、版本及可下载状态。请勿分享命令或将其粘贴到日志。授权过期或使用后点击「重新生成」。

默认使用网页的源地址及部署路径。跨主机使用时，应从目标机可达的站点打开页面，或设置网页运行时 `appBaseUrl` 为可达的 HTTPS 地址。使用公共可信证书时留空 `SKILLHUB_CARDS_DOWNLOAD_PIN`。独立自签名部署需要从可信渠道核对网页证书，可在后端设置该变量为以下命令输出的公钥指纹。更换密钥时同步更新。生成的 curl 命令将固定该公钥并仅对该主机直连。

```sh
printf 'sha256//'
openssl x509 -in /etc/ssl/certs/skillhub.crt -pubkey -noout |
  openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | openssl base64 -A
printf '\n'
```

## 复验

- 在测试数据库执行 `psql -X -v ON_ERROR_STOP=1 -f deploy/cards/test-labels.sql`。脚本创建临时测试用的独立模式，验证手工标签、同类去重、切换版本及历史卡片隔离，最后回滚。
- 运行 `make test-backend-app` 时需要可用的 Docker 测试环境。单独核对导入逻辑可在 `server` 下执行 `./mvnw -pl skillhub-app -am -Dtest=CardImportStagingTest,RouteSecurityPolicyRegistryTest,SkillPublishServiceTest,SkillDownloadServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- 在 `web` 下执行 `pnpm run lint`、`pnpm exec vitest run` 和 `pnpm run build`。浏览器核对不同配置状态、象限、评级展开和分类筛选。重复上传原文件应全部跳过。用两个请求同时兑换一张票据应仅有一次成功。

## 直接使用公网 IPv4 的 HTTPS

[Let’s Encrypt 的 IP 证书](https://letsencrypt.org/2026/03/11/shorter-certs-certbot/) 使用 `shortlived` 配置，有效期约六天。请先取得 IP 管理者的授权并阅读订户协议。签发后证书的 IP 会公开。访问 `https://公网IP:8082/` 使用同一份 IP 证书，端口不写入证书。

使用此部署的 HTTP-01 方式时，公网验证节点必须能访问这台实例的 TCP 80。检查云安全组、上游防火墙及地址映射。请避免更改其他实例共用的安全组，也无需对外暴露数据库、Redis、扫描器或后端端口。验证节点的来源地址会变化，详见 [Let’s Encrypt 集成指南](https://letsencrypt.org/docs/integration-guide/#firewall-configuration)。管理终端能访问不代表验证节点也能访问。本机回访公网地址超时也不能单独证明公网入口不可用。

1. 先按上文安装默认站点配置。在 `/var/www/skillhub-acme/.well-known/acme-challenge/` 建立 Nginx 可读取的专用目录，保持由 root 写入。80 端口仅在该路径提供验证文件，其余请求跳转至 HTTPS。
2. 将支持 IP webroot 的 Certbot 5.4 或更新版本安装在 `/opt/skillhub-certbot` 的独立 Python 环境。下面的保留地址需要替换为站点实际的公网地址。先用测试环境验证，通过后再去掉 `--dry-run` 完成签发。

```sh
ip=192.0.2.1
/opt/skillhub-certbot/bin/certbot certonly --dry-run \
  --required-profile shortlived --webroot -w /var/www/skillhub-acme \
  --ip-address "$ip" --cert-name "$ip"
```

3. 在 `/etc/letsencrypt/live/$ip` 核对证书链、私钥和 IP。使用 `python3 deploy/cards/render-nginx.py --letsencrypt "$ip"` 生成站点配置。保留原配置备份，通过 `nginx -t` 后重载。用正常的系统信任链验证网页和 API。若原实例配置了自签名公钥指纹，请移除后端的 `SKILLHUB_CARDS_DOWNLOAD_PIN` 并重启后端，避免换钥时影响下载。
4. 安装以下定时器。它每六小时检查一次到期情况，Certbot 决定何时续期，成功续期后检查配置并重载 Nginx。请保持 HTTP-01 验证路径可达，监控服务失败和证书到期时间。

```sh
install -m 644 deploy/cards/skillhub-certbot@.service deploy/cards/skillhub-certbot@.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now "skillhub-certbot@$ip.timer"
/opt/skillhub-certbot/bin/certbot renew --cert-name "$ip" --dry-run
systemctl list-timers "skillhub-certbot@$ip.timer"
```

## 在线维护已发布的 Skill

登录后，在最新发布版详情页选择「在线编辑」。超级管理员、具备读取权限且属于该空间的技能管理员、该空间的管理员及所有者可以使用。普通成员、单独的用户管理角色或 API 令牌不具备此入口权限。归档、隐藏、GitHub 同步托管及历史版本不能作为这里的编辑基准。

- 文件树将根目录的 SKILL.md 排在最前面。点击文件夹展开或折叠，悬停后点加号可在该目录新建文件。选中文件树后可用上下键移动、左右键折叠或展开、回车打开、Insert 在当前目录新建。拖动文件栏右边缘可调宽，双击恢复。
- 搜索文件名或路径会展开匹配分支。搜索框右侧可切换「只看变更」，目录旁的圆点表示包含改动。点击「定位当前文件」可以清除筛选并跳回正在编辑的文件。手机上点击「文件」展开，选择文件后自动收起。
- 可以编辑 UTF-8 文本，预览 Markdown 和常见图片，替换文件或将删除操作暂存到新版本。新建文件时可填写子目录。根目录的 SKILL.md 必须保留。按 Ctrl / ⌘ + F 在编辑器里查找或替换。单个改动文件限 10 MiB，写入文件合计限 32 MiB。未提交的修改只保留在当前页面。
- 点击「检查变更」核对文件，填写未使用的新版本号。纯数字分段版本要求递增。新版本自动同步 SKILL.md 和已有 _meta.json 的版本信息。提交后沿用原有审核、扫描和发布流程。新版本拥有独立的文件目录、ZIP 和校验值。原版本仍按原有权限访问。若已有其他提交或待审记录，请先处理版本冲突。
- 对于原始卡片 dependency.is_ootb 为 no 的版本，提交时由修改者勾选「我确认本版本已完成配置，开箱即用」。也可以在没有文件变更的情况下选择「更新配置状态」来添加或取消确认，仍需新版本号。此标记由人确认，系统不运行 Skill、不验证密钥。后续版本需重新确认。已确认版本将服务端确认时间记录在版本元数据 configuredAt 中，保留原始卡片及评级。
- 写入文件的配置随包分发，能读取或下载该版本的用户可以查看。历史版本会保留旧值。SKILL.md 和元数据可能参与搜索和模型推荐。只填写获准分发的配置。敏感凭据建议保留环境变量引用。取消标记不会删除文件里的内容或撤销已分发的凭据。
