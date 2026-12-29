<!--
  Copyright 1999-2026 Alibaba Group Holding Ltd.

  Licensed under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License.
  You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.
-->

# 集成与适配器规范

本文定义 Nacos 可选集成与适配器模块的共享规则。它覆盖暴露外部协议、消费外部资源来源，
或提供控制台侧 assistant workflow 的集成模块。

AI Registry adapter 已有独立的
[AI Registry 适配器规范](../ai/ai-registry-adaptor-spec.md)。本文只做关联，不重新定义 MCP
registry、skills.sh 或其他 AI Registry 协议兼容面。

## 1. 定位

集成适配器在外部系统/协议模型和 Nacos 标准领域模型之间进行转换。它不是 Nacos 领域语义的拥有者。

适配器责任：

- 暴露外部协议形态的读 API 或 push stream；
- 当某个集成是事实来源时，将外部资源投影为 Nacos 资源；
- 在已有 Nacos 领域之上提供可选 assistant 或管理 workflow；
- 记录启用方式、鉴权、响应形态和失败边界。

适配器不得在所属领域规范之外创建新的 Config、Naming、AI、安全或插件语义。

## 2. 通用规则

- Nacos 标准行为由领域规范定义，而不是由 adapter response payload 或 route convention 定义。
- 当外部协议要求其他响应形态时，外部协议 API 可以有意不使用 v3 `Result<T>` wrapper。
- 引入未鉴权端点、大范围数据暴露或额外端口的 adapter 应默认要求主动开启。
- 除非所属领域明确记录 adapter 是 source-of-truth writer，否则 adapter 失败必须与核心领域变更隔离。
- 双向或 ingest adapter 必须记录归属、reconciliation、幂等和删除行为。
- Adapter 鉴权、可见性和异常处理必须明确。外部协议接口面可以使用插件式 exception handler，
  但不得重新定义 v3 HTTP API 错误模型。
- 兼容与移除决策遵循[兼容与废弃策略规范](../design/compatibility-deprecation-spec.md)。

## 3. 当前集成模块

| 模块 | 状态 | 方向 | 标准语义归属 |
| --- | --- | --- | --- |
| Prometheus service discovery | 可选 adapter | Nacos Naming 到 Prometheus SD JSON | [Naming 规范](../naming/README.md) |
| CMDB compatibility | 兼容性集成 | 外部 CMDB label 到 Nacos 查询/过滤路径 | [Naming 规范](../naming/README.md) |
| Istio adapter | 可选 adapter | Nacos Naming 到 Istio MCP/xDS resource | [Naming 规范](../naming/README.md) |
| K8s Sync | 可选 ingest adapter | Kubernetes Service/Endpoints 到 Nacos Naming | [Naming 规范](../naming/README.md) |
| Copilot console integration | 可选控制台 assistant | Console workflow 到 LLM assistant service | [Console 规范](../console/console-spec.md)，[AI Registry 规范](../ai/README.md) |
| AI Registry adaptor | 可选协议 adapter | Nacos AI Registry 到外部 AI registry protocol | [AI Registry 适配器规范](../ai/ai-registry-adaptor-spec.md) |

## 4. Prometheus Service Discovery

`prometheus` 模块暴露从 Naming service 和 instance 数据生成的 Prometheus service-discovery payload。

当前启用方式和接口面：

- 通过 `nacos.prometheus.metrics.enabled=true` 启用；
- 暴露 `/prometheus`、`/prometheus/namespaceId/{namespaceId}` 和
  `/prometheus/namespaceId/{namespaceId}/service/{service}`；
- 返回 Prometheus 兼容 JSON，而不是 Nacos v3 `Result<T>`。

规则：

- Prometheus service discovery 是 Naming 数据的只读投影。
- Payload 形态遵循 Prometheus discovery 预期，不得作为标准 Naming API 使用。
- 当 Nacos auth 启用时，Prometheus 模块会为 Prometheus route 添加专用 Basic authentication 和
  authorization filter。
- `PrometheusApiExceptionHandler` 作为 adapter 专属 exception handler 是允许的，因为该接口面不是
  v3 HTTP API；它不得被复制到普通 Nacos 领域 controller。

## 5. CMDB Compatibility

`cmdb` 模块围绕外部 CMDB label 和 entity lookup 提供兼容性集成。它包含 `CmdbReader`、
`CmdbWriter` SPI、本地加载任务，以及 `/v1/cmdb/ops/label` 下的运维查询 route。

规则：

- CMDB label 是可选外部 metadata，不是标准 Naming service、instance 或 cluster metadata 模型。
- 新的 Naming selector 或 filtering 行为不得依赖 CMDB 作为标准路径。
- 除非后续 Naming 规范提升新的资源模型，否则 CMDB 集成应保持兼容性定位。

## 6. Istio Adapter

`istio` 模块将 Nacos Naming 资源映射为 Istio MCP 和 xDS resource stream。

当前启用方式和接口面：

- 模块加载由 `nacos.extension.naming.istio.enabled=true` 控制；
- 模块要求 Naming 或 microservice function mode；
- 独立 gRPC server 由 `nacos.istio.mcp.server.enabled` 控制；
- `nacos.istio.mcp.server.port` 默认是 `18848`；
- 模块根据 Nacos service 信息生成 ServiceEntry 相关 MCP/xDS payload 等 Istio resource。

规则：

- Nacos service 和 instance 语义仍由 Naming 规范定义。
- Istio MCP/xDS 响应形态遵循 Istio 和 Envoy 协议预期。
- Istio MCP/xDS stream 使用的初始快照和后续快照必须按已配置的 Istio 设置生成资源，
  包括在后续 Naming 变更事件发生前的首次连接。
- 实例注册或注销时，必须在对应 Naming 发布者索引更新后刷新 Istio 视图。
- 服务变化事件也会在客户端释放、健康状态及实例元数据变化时刷新 Istio 视图；服务元数据变化仍需订阅。
- Adapter 必须通过 debounce 和 push 行为容忍 Naming 变化，且不得成为权威 Naming store。
- 当启用该 adapter 时，部署文档必须记录端口暴露、鉴权和网络放置方式。

## 7. K8s Sync

`k8s-sync` 模块把 Kubernetes Service 和 Endpoints resource 投影到 Nacos Naming resource。

当前启用方式和行为：

- 通过 `nacos.k8s.sync.enabled=true` 启用；
- 可以在 Kubernetes 集群内运行，也可以通过 `nacos.k8s.sync.outsideCluster=true` 和
  `nacos.k8s.sync.kubeConfig` 在集群外运行；
- 使用 Kubernetes informer 监听所有 namespace；
- 在 `DEFAULT_GROUP` 中创建 Nacos service；
- 创建 `ephemeral=false` 的持久 Nacos instance。

规则：

- Kubernetes 是这条 adapter 路径的上游来源。Nacos 存储其投影后的 Naming 视图。
- Kubernetes informer 可能重放 add、update 和 delete event，因此更新必须具备幂等性。
- 删除处理必须移除由 Kubernetes resource 拥有的投影 Nacos instance/service。
- 没有明确 reconciliation 规则时，运维人员不应混合手动管理同一个投影 service。

## 8. Copilot Console Integration

`copilot` 模块为 prompt debug、prompt optimization、skill generation 和 skill optimization
提供控制台 assistant workflow。

当前启用方式和接口面：

- Copilot bean 对所有非 `server` 部署类型都会加载；`nacos.copilot.enabled` 默认 `true`，
  在运行时求值，设为 `false` 时拒绝新的助手请求，但仍可读取配置和连接表；配置写入由独立开关控制；
- 当 `nacos.deployment.type=server` 时不会加载该模块；
- 控制台 route 位于 `/v3/console/copilot/*`；
- 流式操作使用 server-sent events，而不是普通 JSON response wrapper；
- LLM 访问通过 `nacos.copilot.connections.<name>.*` 配置的部署侧模型连接提供；没有可用部署侧
  连接时回退到由已声明的 `nacos.copilot.apiKey`、`nacos.copilot.model`、已存旧字段或
  `COPILOT_API_KEY` 映射出的 `legacy` 连接；没有真实的旧配置声明时，不生成虚构的 `legacy`
  连接，也不输出废弃告警；
- `nacos.copilot.selectedConnection` 指定控制台选中的连接；
- AgentScope Studio 通过 `nacos.copilot.studioUrl` 和 `nacos.copilot.studioProject` 配置。

生效配置在每次刷新时各读取一次三路输入，再按字段解析：部署配置、`copilot-config.json` 与
纯内置默认值（不能使用已绑定部署值的 properties bean）。全局字段按部署声明、已存值、默认值
的优先级解析；部署侧声明的凭据与选择同时带出来源，控制台可以区分部署值与已存值。因此升级时
已存在的旧 `copilot-config.json` 不会掩盖新部署配置中显式设置的值。

字符串字段为三态：某来源缺失该字段时继承更低来源；声明为 `null`、空串或纯空白表示清除，
并阻断所有更低来源。`false` 与 `0` 是实值，类型与必填校验仍然保留。全局 `enabled` 的部署
声明必须是合法 Boolean；非法或空白值会使运行时刷新失败并保留上一快照，而不是继承更低来源。
冷启动遇到该值时记录日志并以空快照（禁用）启动，不阻断服务启动。
部署连接声明绑定失败时，该连接仍以 `configValid=false` 的部署连接发布并保留绑定诊断，
从而替换同名的更低
来源连接，而不是丢弃声明后让旧值重新出现。已存文档按原始 JSON 读取，因此"未包含该字段"
与"显式清除该字段"可以区分；清除也不通过丢掉声明来表达，否则旧值会重新出现。已存 JSON
`null` 清除声明在保存其他字段时仍会保留。设置、连接表及其来源一次发布到同一快照。

升级影响：部署配置中的空白占位值现在表示清除，不再继承已存值；旧连接凭据优先级改为部署、
已存、环境变量，不再是环境变量优先。控制台配置 API 以 `configValid`/`invalidReason` 取代
`available`/`unavailableReason`，保存时的选择校验也不再要求连接已启用或可用。升级前请检查
已有占位值、凭据、控制台客户端及自定义集成。

`nacos.copilot.selectedConnection` 遵循同一三态规则：部署侧空值现在表示清除，路由使用
`Automatic`，而不再像上一版本那样让已存选择继续生效。连接表按来源独立合并：部署侧连接以完整
定义替换归一化名字相同的连接，不继承任何已存或旧配置字段。

模型连接规则：

- 部署侧连接使用 `nacos.copilot.connections.<name>` 前缀，字段包括 `providerId`、`model`、
  `apiKey`、`baseUrl`、`endpointPath`、`displayName`、`enabled`、`stream`、
  `enableThinking` 与 `options`；`<name>` 是连接名，`legacy` 是旧配置映射出的连接名，同名部署侧
  连接会替换它。
- 连接 ID 来自单个 `<name>` 段；此多连接能力尚未正式发布，不新增 ID 配置、生成标识或历史
  别名层。接受的 ID 输入由 ASCII 字母、数字、连字符和下划线组成，至少含一个字母或数字，
  忽略首尾空白。`CopilotConnectionIdUtil` 去首尾空白、按 `Locale.ROOT` 转小写并去掉
  连字符和下划线；canonical ID 只含小写 ASCII 字母和数字：`Prod-Qwen`、`PROD-QWEN`、
  `prod-qwen`、`prod_qwen` 与 `prodqwen` 都指向 `prodqwen`，不能表示不同连接。发现、去重、
  查找、校验、路由和 Console 输入共用这套规则；不拼接路径段或删除其他字符来纠正非法输入。
  空白选择仍表示显式清除。部署或已存的非法非空选择保留原值及其覆盖来源用于诊断，
  告警后回退，不视为清除或可路由 ID。
- 连接 `name`、合法选择及 Console API 接受并保存的选择使用 canonical ID，现有
  `displayName` 仅用于展示。高优先级来源仅改变拼写时不会改变公开 ID；UI 直接提交后端返回的
  ID，不自行实现归一化。模型、凭据、provider 名、URL、options 与展示名不参与 ID 归一化。
- DEPLOYMENT 内 canonical ID 相同的声明属于同一个 Spring 绑定块：不同字段合并，同一字段
  遵循 Spring 配置源优先级（JVM 系统属性高于环境变量，环境变量高于文件）。不要在同一来源
  用不同拼写重复声明同一字段，拼写不是独立的优先级规则。`a-bc` 与 `ab-c` 都指向 `abc`；
  需要并存的连接必须使用不同 canonical ID。修改模型或凭据无需更换 ID；改成不同 canonical
  ID 时需要同步修改选择。
- 推荐文件和纯环境变量配置都直接使用 `prodqwen` 等 canonical ID 作为 key 和选择，展示名放
  在 `displayName`。Spring Boot 标准环境变量形式把点号换成下划线、去掉连字符并转大写，
  例如 `NACOS_COPILOT_CONNECTIONS_PRODQWEN_MODEL`、
  `NACOS_COPILOT_CONNECTIONS_PRODQWEN_APIKEY`。高优先级显式空值阻断低优先级，`false` 是
  实值。`PROD_QWEN` 不是单个 ID `prod-qwen` 的通用编码：环境枚举把下划线视为路径分隔符
  （`prod.qwen`），没有匹配的文件声明时无法发现该连接。已知前缀的覆盖行为不等于支持这种
  纯环境变量声明；不承诺自动探测、路径拼接或拼写纠错。
- 连接按来源合并：部署侧连接替换同名的旧配置连接；聚合器对任一 reader 返回的重复连接
  保留第一个并告警。
- 选择顺序为：`nacos.copilot.selectedConnection` 指定的连接、第一个可运行的部署侧连接、
  第一个可运行的 `legacy` 连接。是否可运行在调用时基于当前快照判断，而不是在刷新或保存时
  判断。连接先按优先级、再按连接名排序，因此同一来源内的并列顺序是确定的。回退结果不会
  写回已存选择，请求失败也不会自动换连接重试。
- 加载与刷新时只校验连接声明，不做 DNS 查询或 provider 探测：`providerId` 与 `model`
  必填，声明的 `baseUrl` 必须是含 scheme 与 host 的合法 URI。`legacy` 凭据按部署、已存、
  `COPILOT_API_KEY` 的顺序解析；最高声明层的显式清除阻断所有更低来源，已存清除不能抹掉
  部署凭据。声明校验失败的连接标记为 `configValid=false` 并保留 `invalidReason`，不影响
  其他连接继续服务。
- 被禁用的连接、没有凭据的连接，以及 provider 或客户端无法构造的连接仍为
  `configValid=true`：这些是调用时条件，不是声明违约。清除凭据会阻断 provider 自己的环境
  变量兜底；调用时仍缺少必需凭据则明确失败，而不是恢复环境变量值。
- 调用时按当前快照选择：能运行时使用选中连接，否则使用第一个可运行的已启用部署侧连接，
  再否则使用第一个可运行的 `legacy` 连接。provider 解析、客户端构造和凭据存在性检查都在
  调用时进行，因此保存不会等待 provider。
- 出站地址限制在实际调用路径执行：最终请求目标（包括 provider 默认端点或环境变量端点）、
  重定向及 DNS 变化都必须使用 https 且解析到公网地址，除非其 host 命中
  `nacos.copilot.base-url.allowlist`。自动重定向被关闭：首个目标在建立连接之前检查，
  每次重定向的下一个目标也在下一次连接之前检查，因此被拒绝的跳转不会收到任何 TCP 连接。
  允许 host 之间的重定向仍会跟随（最多 5 跳）；301/302/303 将非 GET、非 HEAD 方法改写为 GET，
  307/308 保留方法与 body，scheme、host 或端口变化时丢弃 `Authorization`/`Proxy-Authorization`。
  数字及旧式 IPv4 字面量按地址而非域名处理。出站请求不使用 HTTP 代理，因此由受控解析
  结果负责。provider 边界在实现变更中说明。
- 调用失败日志记录连接名、阶段与脱敏原因。Nacos 的日志、trace、诊断及流式 payload 不包含
  凭据或上游原始响应；页面只提示"不可用"或"请求失败"。脱敏仅覆盖 Nacos 自身的输出：
  固定版本 SDK 的 AgentScope transport 在向上传递失败之前会以 ERROR 级别记录上游原始
  body，直到该 SDK 日志被修复。本轮只做基本防护，避免外部调用阻塞服务；更细的并发与
  稳定性工作不在本轮范围。
- 生效的 `enabled` 为 false 时 Copilot 拒绝新请求，因此路由不返回活动连接，但连接表
  仍保留供管理查看。
- 连接字段只在运行时从部署配置读取；通过通用配置接口写入 `copilot-config.json` 的同名字段
  不会覆盖部署连接。
- 刷新只作用于当前节点；在一个控制台保存不会隐式刷新其他控制台。各节点需要相同的连接配置与
  provider 依赖，并对齐存储服务地址、命名空间及读写权限；共享已存配置不等于运行快照同步。
- Console 单例初始化完成后，运行时读取已存配置复用 Console API 的 `ConfigProxy`，使用相同
  的目标地址、上下文路径、认证及归一化的 `nacos.copilot.config.namespace`（默认 `public`）。
  注册读取器后会刷新 manager，包括 merged 部署中从父上下文复用的 manager；接入之前仍可
  使用存储自身初始化的 maintainer client，但该客户端不再承担 Console 运行时读取。

推荐的文件配置：

```properties
nacos.copilot.connections.prodqwen.providerId=dashscope
nacos.copilot.connections.prodqwen.model=qwen-max
nacos.copilot.connections.prodqwen.apiKey=${QWEN_API_KEY}
nacos.copilot.connections.prodqwen.displayName=Production Qwen
nacos.copilot.selectedConnection=prodqwen
```

纯环境变量配置（无需文件声明）：

```text
NACOS_COPILOT_CONNECTIONS_PRODQWEN_PROVIDERID=dashscope
NACOS_COPILOT_CONNECTIONS_PRODQWEN_MODEL=qwen-turbo
NACOS_COPILOT_CONNECTIONS_PRODQWEN_APIKEY=<key>
NACOS_COPILOT_SELECTEDCONNECTION=prodqwen
```

配置刷新规则：

- merged 部署在配置文件变化时发布 `ServerConfigChangeEvent`，Copilot 订阅该事件并重新绑定
  `nacos.copilot.*`，连接表、`selectedConnection`、`enabled` 等运行时部署配置一并生效。
  控制台写入开关 `nacos.copilot.console-config-write-enabled` 只在启动时读取，不随此事件刷新。
- `selectedConnection` 无法解析到可运行连接时，路由在调用时回退到默认选择顺序并输出告警。
  刷新本身只重新绑定声明，不做 DNS 查询或客户端构造。
- 纯控制台部署不监听配置文件，必须重启生效。
- 运行中删除的配置键不会在刷新时消失，需要重启；环境变量不会触发热更新。

控制台配置 API 规则：

- 从 Nacos 3.4.0 起，`POST /v3/console/copilot/config` 已废弃且默认关闭。该接口仅为临时兼容
  保留，将在未来版本中移除，具体版本尚未公布。请迁移到部署配置（`nacos.copilot.connections.*`、
  `nacos.copilot.selectedConnection`，以及按需配置的 Studio 设置）。
- 部署侧布尔配置项 `nacos.copilot.console-config-write-enabled` 默认为 `false`。需要临时恢复写入时，
  设置 `nacos.copilot.console-config-write-enabled=true`，并重启每个提供该 API 的 Console 或
  merged 实例。迁移完成后删除该配置项或设为 `false`，并再次重启这些实例。关闭写入不会删除、
  清空或改写已存文档，也不改变已存值的读取与解析。已存旧版凭据仍按既有优先级和显式清除规则
  参与路由，无需开启写入或重新提交密钥。
- 写入关闭时，通过现有鉴权检查的合法 POST 返回 HTTP 403 / `API_FUNCTION_DISABLED`（Nacos 错误码
  `40001`），并提示改用部署配置。仅更新连接选择的请求也会被拒绝。被拒绝的请求不写入存储，
  不改变运行时配置。开启写入后，既有鉴权、补丁合并和凭据脱敏规则仍然适用。
- `GET /v3/console/copilot/config` 新增布尔字段 `writeEnabled`，反映响应实例的启动时写入开关，
  与 Copilot 运行时开关和调用方权限无关。仍返回已存字段（`model`、`studioUrl`、
  `studioProject`、`selectedConnection`）、生效选择 `effectiveSelectedConnection` 及其
  来源 `selectedConnectionSource`、脱敏后的连接列表，以及路由得到的
  `activeConnection`（Copilot 被禁用或没有可用连接时为 `null`）。Server state 中的
  `copilot_enabled` 反映当前运行时快照的开关，而不是缓存的部署值或连接可用性；未初始化快照
  报告禁用。每个连接只暴露 `name`、`providerId`、`displayName`、`model`、
  `source`、`enabled`、`configValid`、`invalidReason`、`apiKeyConfigured` 和
  `actualSource`。`configValid` 只表示声明是否符合契约，不代表远端已验证可达；被禁用、
  缺少或已清除凭据、provider 不可达都不会使声明无效，`invalidReason` 仅在
  `configValid=false` 时出现。已保存的 apiKey 以掩码返回。缺失的可编辑字段使用内置表单
  默认值，而不是部署值；加载这些默认值不会将其持久化，已存的显式 null 仍表示清除。连接元数据中既不包含
  凭据，也不包含 `actualSource` 背后的值。`legacy` 连接从 `COPILOT_API_KEY` 解析到密钥时
  `actualSource` 为 `ENVIRONMENT`，密钥由部署配置声明时为 `DEPLOYMENT`，来自控制台
  已存值时为 `CONSOLE`，连接没有凭据时为 `null`。
- `selectedConnectionSource` 在部署配置声明了 `nacos.copilot.selectedConnection` 时为
  `DEPLOYMENT`，生效选择来自控制台已存值时为 `STORED`，没有配置任何选择时为 `NONE`。
  部署配置优先于已存值，因此控制台保存的选择会保留，但在部署声明存在期间不生效；
  `Automatic` 同理，它会清除已存选择，但不能覆盖部署值。API 同时返回生效选择和来源，
  让控制台可以解释该状态，而不是把已存值当作正在使用的值展示。部署值为空或仅含空白时
  表示清除，选择变为 `Automatic`，已存选择不再生效；由于没有选中连接，生效来源仍为 `NONE`。
  已存选择非空但生效选择为空且来源为 `NONE` 时，控制台提示已存选择当前未生效、有效偏好为
  `Automatic`，不会修改已存选择，也不会将所有 `NONE` 状态都归因于部署配置。
- 开启写入时，`POST /v3/console/copilot/config` 只接受 `apiKey`、`model`、`studioUrl`、
  `studioProject` 和 `selectedConnection`，其他字段被忽略；请求中缺失的字段保留已存值。
  只有提交的字段会写入已存文档，未提交的字段不会用部署值或默认值回填。控制台表单只提交
  用户实际编辑过的旧版字段，未改动的表单不会把加载到的默认值或掩码占位值当作新声明保存。
  连接选择器在加载、收到诊断或连接缺失时保留已存选择并显示提示，不会自动改成 `Automatic`；
  只有用户实际改动选择时才提交，因此保存其他字段不会清除选择。路由回退不会写回已存选择。
- apiKey 为三态：缺失或掩码值保留已存密钥；非空值替换密钥；空值清除已存密钥，并标记
  `legacy` 连接不再回退到 `COPILOT_API_KEY`。没有已存密钥时提交空值是无操作，避免未改动的
  旧版控制台表单开始阻断环境变量。部署配置显式设置的 `nacos.copilot.apiKey` 仍按既有优先级
  生效。控制台拒绝与加载时掩码不同、但仍包含 `******` 的局部修改，提示输入完整新密钥或
  清空字段，不能将这种修改报告为成功更换密钥。
- `selectedConnection` 写入前会校验并归一化；空值为 `Automatic` 保存 JSON `null` 清除声明，
  保存其他字段时仍保留。部署未声明选择时路由回到默认顺序。非空值必须符合 ID 语法并指向
  已声明的连接，保存的是其 canonical ID；语法非法或连接未声明时返回 HTTP 400。被禁用、
  不可用或没有凭据的连接可以保存，其使用后果在调用时提示。当 `legacy` 已存在于最近一次
  刷新的连接表时，新增凭据并同时选择 `legacy` 属于合法更新，在本次保存发布的快照上生效；
  本次请求才首次声明的连接需等到下一次刷新后才能被选中。GET 返回归一化后的已存选择，但
  不改写文档；未提交选择字段的其他补丁保留原有已存声明。
- 选择校验读取最近一次刷新得到的连接表，不接触任何 provider，也不解析 DNS。保存过程不做
  DNS 查询、客户端构造、provider 探测或 Studio 等待。顺序为：校验 → 持久化 → 解析声明 →
  原子发布快照 → 返回成功；解析声明只应用三态规则与契约检查，不含外部 I/O。`GET` 反映
  已发布的连接表，不存在"校验中"的中间状态。`configValid`/`invalidReason` 在同一版本取代
  `available`/`unavailableReason`；控制台 UI、API 客户端与集成都必须同步升级。
- 已存文档无法读取或不是合法 JSON 对象时，读取接口返回 HTTP 503 / `SERVER_ERROR`；开启
  写入时，保存请求在写入前被拒绝。不返回凭证细节或虚构默认值。JSON 后的多余内容也视为
  非法文档。
- 保存依次执行：校验补丁、读取已存文档、仅持久化补丁字段，然后统一解析并原子激活新快照，
  才返回成功。持久化前读取失败时拒绝保存，不写入；持久化失败时内存配置不变。已有文档时，
  本地及远程保存都以其 MD5 做 compare-and-set，冲突时重新读取并应用补丁。文档缺失时，首次
  发布采用普通创建或更新语义，不保证并发首次发布互不覆盖。持久化成功后本地读取偶发失败仍是
  延后处理的缺口：只记录
  日志，不做补偿，也不引入额外状态协议。运行时激活抛出异常时，API 返回 HTTP 500 /
  `SERVER_ERROR`，明确说明 "stored but not activated" 并附脱敏原因类别（部署绑定失败、配置
  状态非法或其他刷新失败），不返回异常原文或配置值；节点保留上一份快照，直到再次刷新。
- AgentScope Studio 初始化独立且异步。每次尝试运行在独立 worker 上，由时限 watchdog
  放弃超时未完成的尝试，因此挂起的 Studio 不会阻塞保存、模型调用或新端点的初始化。过期或
  被替换的尝试永远不会激活其端点，迟到的完成结果也会与 manager 解耦。SDK 不提供取消订阅时
  同步调用的接口，被放弃的尝试可能占用其 worker 直到 SDK 自身超时；该 worker 不会复用于
  最新配置。`StudioManager.shutdown()` 也不会注销 SDK 全局的 `StudioMessageHook`，因此
  端点清空后迟到的完成可能仍残留该 hook；Nacos 关闭仍会释放 client 与 WebSocket 资源。
  配置被替换或清空后，迟到的初始化不得激活已被替换的配置。
- `writeEnabled=false` 时，两套控制台 UI 均以只读方式展示已存旧字段，显示迁移指引且不允许
  保存 Copilot 配置。新版控制台仍显示连接状态，并禁用连接选择器。开启写入后，即使当前没有
  运行时 `LEGACY` 连接，仍可编辑已废弃的密钥与模型字段，但 UI 仍须提示接口计划移除。新部署
  应声明 `nacos.copilot.connections.*`。
- 真实的 `LEGACY` 连接每次刷新都会输出带 `nacos.copilot.connections.*` 迁移提示的废弃告警，
  弃用窗口内继续服务。纯默认值，以及仅命名为 `legacy` 的部署连接，都不会触发该告警。

规则：

- Copilot 是控制台侧 assistant 集成。它不重新定义 AI Registry resource lifecycle、Config
  语义或 Naming 语义。
- Copilot console route 仍必须遵循 Console API 鉴权和 AI `SignType` 规则。
- Copilot 返回的 prompt/skill artifact 必须通过所属 AI resource API 校验后，才能成为标准资源。
- API key 和模型凭据不得通过 trace、metrics、server state 或 assistant stream payload 暴露。
  凭据管理响应必须保持为带明确读写鉴权的 Console API 操作。
- 保存接受所有满足类型、结构、必填及声明/引用规则的配置。禁用状态、缺少凭据与实际可达性
  属于调用时问题；管理员负责所选择的配置值及其使用后果。
- 主动探测、健康缓存、revision、重试、failover、额外并发限制及额外来源类型不在本轮范围。

## 9. 与 AI Registry Adaptor 的边界

AI Registry 协议兼容由
[AI Registry 适配器规范](../ai/ai-registry-adaptor-spec.md)负责。该 adapter 可以暴露外部 registry
protocol route、绑定额外端口，或遵循外部响应形态。其行为仍必须遵守本文的主动开启、安全和
事实来源规则。

## 10. 相关规范

- [Nacos 设计规范](../design/nacos-design-spec.md)
- [兼容与废弃策略规范](../design/compatibility-deprecation-spec.md)
- [Naming 规范](../naming/README.md)
- [Console 规范](../console/console-spec.md)
- [AI Registry 规范](../ai/README.md)
- [AI Registry 适配器规范](../ai/ai-registry-adaptor-spec.md)
- [可观测钩子规范](../design/foundation-observability-hooks-spec.md)
