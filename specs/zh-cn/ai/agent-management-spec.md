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

# Agent 管理规范

本文档定义 Nacos AI Registry 中协议无关的 Agent 管理模型，并细化
[AI 资源模型规范](ai-resource-model-spec.md)、
[AI 资源生命周期规范](ai-resource-lifecycle-spec.md)和
[Naming 规范](../naming/README.md)。

本文档是 Agent 模型迁移的规范目标契约。服务端或 SDK 在对应行为实现之前不得声明支持
本契约。在相关能力声明之前，当前运行时契约仍以
[A2A Agent 规范](a2a-agent-spec.md)为准。

## 1. 范围与边界

本模型拆分三类具有不同生命周期的事实：

```text
Agent
  1 --- N AgentVersion
             1 --- N AgentCallInterface
                         1 --- N DECLARED Endpoint

Runtime publisher --- N RUNTIME Endpoint
RUNTIME Endpoint --- versionRange match ---> AgentVersion + AgentCallInterface
```

| 事实 | 职责 | 事实源 |
| --- | --- | --- |
| `Agent` | 稳定身份、目录元数据、owner、可见性和版本治理。 | `ai_resource` |
| `AgentVersion` | 一个版本化调用定义，只在 draft 阶段可修改。 | `ai_resource_version` 和 AI Storage |
| `AgentCallInterface` | 一个协议绑定及其声明地址。 | `AgentVersionContent` |
| `RuntimeEndpoint` | 活跃 publisher 的可调用地址和兼容版本范围。 | Naming 运行时状态 |

A2A 是首个协议 Adapter。通用 Agent 模型不得包含 A2A 专有 capability、skill、
security、task 或 message 字段的并集。这些字段保留在协议原生 descriptor 中。

本规范不定义 MCP 资源或实际远程调用。Nacos 返回调用元信息，但不代理 Agent message、
task、session、stream、retry 或 credential。Search、Discover、Watch 和运行时发布的
线上对象由 [RAD 协议规范](rad-protocol-spec.md)定义。Runtime 发布归属、物理存储、
Naming 映射、codec 和 revision 算法由
[Agent 存储规范](agent-storage-spec.md)定义。

## 2. 身份与校验

### 2.1 Agent 身份

Agent 标准身份为：

```text
namespaceId + resourceType=agent + agentName
```

`agentName` 是公开 `resourceName`，规则如下：

- 包含 1～64 个 `U+0020..U+007E` 范围内的可打印 ASCII 字符；
- 至少包含一个非空格字符；
- 按提交原值保存并区分大小写；
- 服务端不得 trim、lowercase、slug 或进行其他改写；
- 创建后不可变。

`displayName` 是可选的 Unicode 展示字段。`displayName` 缺失或为空白时，展示层必须
使用 `agentName`。`displayName` 不参与身份、鉴权、存储 key 或 Endpoint 匹配。

精确查询比较原始 `agentName`。过滤语义由对应 API Binding 定义：RAD Search 使用
literal substring 匹配；首版 Admin 列表复用共享 AI Resource 的名称模糊查询，
不新增 Agent 专用持久化运算符。

### 2.2 Version 身份

Agent Version 身份为：

```text
namespaceId + resourceType=agent + agentName + version
```

`version` 使用 `MAJOR.MINOR.PATCH[-PRERELEASE]`，最长 64 个字符：

- `MAJOR`、`MINOR`、`PATCH` 为 `0` 或不带前导零的正整数；
- `PRERELEASE` 包含一个或多个以点分隔的 `[0-9A-Za-z-]+` 标识，纯数字标识不得
  带前导零；
- 不接受由 `+` 引入的 build metadata；
- 原值保存并按大小写敏感比较；
- 包括兼容 facade 在内的所有 Agent 写入路径都执行这些规则。

Version 顺序首先按 major、minor、patch 数值比较。正式版高于同核心版本的 prerelease。
Prerelease 标识从左到右比较：纯数字标识按数值排序且低于非数字标识；非数字标识按
大小写敏感的 ASCII 顺序比较；其他部分相同时，标识更多的序列更高。

Version label 匹配 `[A-Za-z0-9][A-Za-z0-9._-]{0,63}` 并按大小写敏感比较。
`latest` 是服务端管理的保留指针，不能通过自定义 label 写入创建、替换或删除。

### 2.3 Endpoint 身份

DECLARED 和 RUNTIME 来源使用同一个 `Endpoint` 值对象。在一个 Agent 协议分组中，其
自然身份为：

```text
(namespaceId, agentName, protocol,
 normalizedHost(uri), effectivePort(uri), normalizedTransport)
```

不存在公开 `endpointId`。URI path、query、metadata、priority 和 weight 不参与身份，
同一 publisher 可以更新这些字段。

## 3. Agent 资源

Agent 资源包含以下字段：

| 字段 | 必选 | 含义 |
| --- | :---: | --- |
| `namespaceId` | 是 | Nacos Namespace 隔离边界；1～128 个 `[A-Za-z0-9_-]` 字符。 |
| `agentName` | 是 | 稳定公开身份。 |
| `displayName` | 否 | Unicode 展示名称。 |
| `description` | 否 | 目录描述。 |
| `iconUrl` | 否 | 目录图标 URI。 |
| `provider` | 否 | 提供方 `name` 和 `url`；它不是管理 owner。 |
| `tags[]` | 否 | 公开目录标签；RAD Search 使用精确匹配。 |
| `extensions` | 否 | 用于公开 Agent 级扩展的命名空间化 `Map<String, JsonValue>`。 |
| `status` | 是 | `enable` 或 `disable`。 |
| `owner` | 是 | 管理 owner。 |
| `scope` | 是 | 共享可见性 scope；默认 `PUBLIC` 或 `PRIVATE`，插件扩展遵循可见性规范。 |
| `versionInfo` | 只读 | editingVersion、reviewingVersion、完整 labels 映射与 onlineVersions[]。 |
| `metaVersion` | 只读 | 与 AI Resource 模型共享的单调元数据修订号；首版 Agent Admin API 不暴露条件写入参数。 |
| `createTime`、`updateTime` | 只读 | 审计时间。 |

固定以下不变量：

- Agent 元数据不内嵌协议 descriptor、Endpoint、健康状态或完整版本历史。
- `tags` 是本版本唯一的公开通用分类列表。
- `extensions` 不影响身份、鉴权、版本选择、Endpoint 选择或默认检索。其中不得包含
  credential 或服务端内部状态。
- 更新目录或扩展字段会推进 `metaVersion`，但不会创建 Agent Version。
- 协议 Adapter 只能在首次创建 Agent 时使用 native descriptor 初始化调用方未提供的
  目录字段。后续 descriptor 更新不得覆盖独立治理的 Agent 元数据。

`versionInfo.onlineVersions[]` 使用 AgentVersionSummary 的目录视图，仅包含 version、labels[]、protocols[]。
latest 来自 labels["latest"]，在线数量从列表派生。完整标签映射可以保留指向非在线版本的标签；
目录条目仅投影在线标签。公开模型不再包含并列 versionCatalog 或独立 onlineCnt。
底层 version_info 与 ext.versionCatalog 的存储格式仍由显式转换保持，不能直接序列化公共 DTO 替代。

## 4. Agent Version 与生命周期

### 4.1 Version 元数据与内容

Agent Version 暴露以下元数据：

| 字段 | 必选 | 含义 |
| --- | :---: | --- |
| `namespaceId`、`agentName`、`version` | 是 | 精确版本身份。 |
| `status` | 是 | 共享 AI Resource Version 状态。 |
| `publishPipelineInfo` | 只读 | 序列化的审核 Pipeline 执行过程与结果；尚未执行 Pipeline 时省略。 |
| `callInterfaces[]` | 是 | 有序协议绑定；至少一个。 |
| `author` | 否 | Version 作者。 |
| `changeDescription` | 否 | Version 变更说明。 |
| `contentDigest` | 只读 | Version 持久化内容 bytes 的 SHA-256 摘要。 |
| `createTime`、`updateTime` | 只读 | 审计时间。 |

完整存储 payload 是一个 `AgentVersionContent` 对象：

```text
AgentVersionContent
  kind = AgentVersionContent
  schemaVersion = 1
  callInterfaces[]
```

服务端将校验后的对象一次序列化为 UTF-8 JSON；同一份 bytes 用于持久化、计算 `size`，并以
`sha256:<lowercase hex>` 生成摘要。读取时直接校验 AI Storage 返回 bytes 的摘要，不重新
序列化对象。存储规范化和校验规则由 [Agent 存储规范](agent-storage-spec.md)定义。

### 4.2 生命周期规则

创建 draft 是 Resource 和 Version 的统一创建入口：

- Agent metadata 不存在时，创建 draft 会同时创建 `ai_resource` metadata。首个 draft
  必须直接包含 `callInterfaces`；因为不存在可属于该 Agent 的源 Version，
  `basedOnVersion` 非法。同一请求可以初始化可选目录 metadata；enabled 状态、当前 owner
  和默认 scope 由服务端派生，内置可见性策略默认 `PUBLIC`。创建请求不增加 scope 参数；
  可以在草稿阶段通过独立 scope 操作改为私有后再发布。等价首建草稿重试保留已存 owner
  和 scope。请求上下文没有 identity（例如关闭鉴权）时，服务端使用
  `nacos` 作为 owner；
- Agent metadata 已存在时，draft 创建遵循普通 editing slot 规则，并在直接内容和一个
  精确源 Version 之间二选一。目录 metadata 属于 Agent 更新生命周期，后续 draft 请求
  不接受这些字段。

本版本不提供独立的 metadata-only 或 `createAgent` 操作。首个和后续 draft 创建均返回
`AgentVersionDetail`。

Agent Version 使用共享生命周期：

| 状态 | 内容可修改 | 可进入普通 RAD 发现 |
| --- | :---: | :---: |
| `draft` | 是 | 否 |
| `reviewing` | 否 | 否 |
| `reviewed` | 否 | 否 |
| `online` | 否 | 是 |
| `offline` | 否 | 否 |

`ai_resource_version.status` 是生命周期事实源。`publishPipelineInfo` 只记录审核执行过程
和结果。

一个 Agent 最多存在一个 editing Version 和一个 reviewing Version。Draft 进入
reviewing 后内容冻结。Reviewed、online 和 offline 内容不得原地更新。本版本契约不提供
强制替换同 Version 内容的操作。

`latest` 是服务端管理的 label，并且必须始终指向 online Version。以下 Agent
专属规则细化通用 AI 生命周期规则：

- 每次标准 publish 或 online 转换成功后，都将目标 Version 设为 `latest`；
- legacy A2A 发布的 `setAsLatest=false` 是首版唯一例外，并保留当前有效的
  `latest`；
- 即使通过上述兼容路径发布，首个 online Version 仍然会建立 `latest`；
- 删除或下线当前 `latest` 时，选择剩余 online Version 中 SemVer 最大的一个；
- 删除最后一个 online Version 时删除 `latest`；
- 删除或下线当前 `latest` 之外的 online Version 时，不触发重算。

online 状态或 label 变化时，服务端必须在一次逻辑更新中重建 `versionCatalog`。只要存在
online Version，就必须存在且仅存在一个有效的 `latestVersion`，并且它必须出现在
`onlineVersions` 中。

Agent 元数据、Agent Version 定义和 Runtime Endpoint 之间不互相拥有生命周期。删除或
disable Agent 定义会改变读取投影，但不会删除仍然活跃的运行时 publisher 状态。

Agent 目录 Search document 是可重建派生状态，不是新的事实源。以下成功提交会按
`(namespaceId, agent, agentName)` 调度一个合并的 `search_index` 任务：创建 Agent、目录
metadata 或治理字段更新、Version publish/online/offline/delete、common latest 或自定义
label 变化、legacy A2A facade 产生 canonical 定义变化，以及 Agent 删除。任务重新读取最新事实，
投影 common latest 和全部 online Version 的目录；连续变化只推进任务 revision。

Runtime Endpoint register/deregister、Publisher heartbeat、健康状态和 Runtime revision 不得调度
该任务，也不得写入 Agent 目录索引。调度失败不回滚已经成功的 Agent 生命周期操作，持久任务重试和
Reconciliation 按 [AI 资源检索规范](ai-resource-search-spec.md)最终收敛。Agent 不存在、disabled
或没有 online Version 时，正确的索引结果是删除派生文档。

## 5. CallInterface 与 Declared Endpoint

### 5.1 AgentCallInterface

每个 Agent Version 包含一个有序、非空的 `callInterfaces[]` 列表。每项包含：

| 字段 | 必选 | 含义 |
| --- | :---: | --- |
| `protocol` | 是 | 规范 protocol token；同一 Version 内唯一。 |
| `protocolVersion` | 否 | 快速协议协商值；不作为接口身份。 |
| `descriptorMediaType` | 是 | `nativeDescriptor` 的媒体类型。 |
| `nativeDescriptor` | 是 | 完整协议原生 descriptor。 |
| `endpointSourceOrder[]` | 是 | 恰好包含 `RUNTIME` 和 `DECLARED` 各一次，顺序表示推荐偏好。 |
| `endpointSets[]` | 否 | 至多一个 DECLARED Set，包含 Adapter 派生的静态 Endpoint。 |

规范 protocol token 匹配 `[A-Za-z0-9][A-Za-z0-9-]{0,31}`，并按大小写敏感比较。
CallInterface 唯一性、Endpoint 发布、RAD filter 和 Naming serviceName 组合使用相同 token。

`callInterfaces[]` 顺序是默认协议偏好。重新排序会改变 `contentDigest`。第一个仍有可用
Endpoint 的接口是 SDK 默认选择候选。

`endpointSourceOrder` 不包含重复项，语义如下：

- `[RUNTIME, DECLARED]` 优先使用运行时地址，并以声明地址作为后备；
- `[DECLARED, RUNTIME]` 优先使用声明地址。

单来源、空、null、重复项及未知值均非法。

来源顺序属于单个 CallInterface，而不是整个 Version，仅表达默认推荐偏好。它不限制来源可达性或 Runtime 发布。
发现 Filter 可以单选任一来源；无 Filter 返回两个 Set 并保留空 Set。Filter 数组顺序不覆盖定义顺序，
管理始终可以查询 Runtime Endpoint。

### 5.2 Endpoint 值对象

| 字段 | 必选 | 含义 |
| --- | :---: | --- |
| `uri` | 是 | 完整可调用 URI。 |
| `transport` | 是 | 规范 transport token。 |
| `priority` | 否 | 数值越小优先级越高。 |
| `weight` | 否 | 同一 priority 内 Endpoint 的负载权重。 |
| `metadata` | 否 | 扁平的 zone、environment、data center 和扩展 label。 |

URI 包含非空 scheme 和 host。port 必须显式给出，或能根据 scheme 解析成 `1..65535`
范围内的有效默认值。DNS host 使用大小写无关的 canonical 形式；IP literal 使用稳定的
IPv4 或 IPv6 表达。

Adapter 从 `nativeDescriptor` 派生并校验 `endpointSets[source=DECLARED].endpoints`。客户端不得独立编辑这两种
表达。同一自然 Endpoint 多次出现时，第一次 descriptor 出现位置决定列表位置，而 native
descriptor 仍由 canonical content 完整表达。

### 5.3 AG-UI HTTP/SSE Console 绑定

Next Console 为通过标准 `HttpAgent` HTTP Server-Sent Events（SSE）传输调用的
Agent 提供 AG-UI 预设。该预设创建一个 `AgentCallInterface`，映射如下：

| Agent 字段 | AG-UI HTTP/SSE 映射 |
| --- | --- |
| `protocol` | 规范 token `ag-ui`，同时用于 RAD `protocolsAny` 和 `protocols` 过滤。 |
| `protocolVersion` | 省略；预设不推断 AG-UI 版本。 |
| `descriptorMediaType` | `application/json`。 |
| `nativeDescriptor` | `{ "url": "<完整运行 URL>" }`。 |
| `endpointSets[source=DECLARED].endpoints[0].uri` | 同一个完整运行 URL，包括部署相关路径。 |
| `endpointSets[source=DECLARED].endpoints[0].transport` | 规范 token `HTTP+SSE`，同时用于 RAD `transports` 过滤。 |

运行 URL 必须是绝对的 `http` 或 `https` URI。相对 URL、user-info、fragment
和非 HTTP scheme 均无效。Console 校验现有 Endpoint URI 约束，并在构造描述符和
声明 Endpoint 时保留输入路径。二者是同一输入的两个投影，不得独立编辑。

此预设仅覆盖使用 HTTP POST 和 SSE 响应的 AG-UI，不声明支持 AG-UI binary、
Webhook 或 WebSocket 传输。`HttpAgent` 向此 URL 发送 `RunAgentInput` JSON 请求体，
携带 `Accept: text/event-stream` 并读取 AG-UI 事件流。包括凭据在内的请求头属于
客户端配置，此预设不得将其加入描述符或 Endpoint metadata。参见
[AG-UI 架构](https://docs.ag-ui.com/concepts/architecture)和
[`HttpAgent` 契约](https://docs.ag-ui.com/sdk/js/client/http-agent)。

### 5.4 OpenAI-compatible Chat Completions Console 绑定

Next Console 将一个 Chat Completions 部署映射为一个 `AgentCallInterface`。
预设使用 `protocol=openai-chat-completions` 和 `descriptorMediaType=application/json`，
省略 `protocolVersion`。

| 输入 | 映射 |
| --- | --- |
| Chat Completions URL | 必填。将完整 HTTP(S) URL 同时写入 `nativeDescriptor.url` 和唯一的 DECLARED Endpoint 的 `uri`。 |
| 模型 ID 或别名 | 去掉首尾空白后将模型名写入 `nativeDescriptor.model`。未填写时省略该字段，由调用方按需提供。 |
| 流式支持 | `nativeDescriptor.streaming` 为 `true` 表示支持，为 `false` 表示明确不支持。支持情况未知时省略该字段。 |

普通 JSON 响应和 SSE 流共用同一 POST 地址和 `transport=HTTP`。
调用方通过请求字段 `stream: true` 选择流式响应。来源顺序默认为
`[DECLARED, RUNTIME]`，也可调换。

URL 遵循第 5.2 节的 Endpoint URI 约束。保留网关路径和非敏感查询参数，
不要求或自动追加路径后缀。URL、描述符和 Endpoint metadata 均不得包含凭据。
调用方在发起请求时自行提供凭据。控制台不探测远程服务。

仅在预设可无损表达已有接口时回显为预设，允许服务端规范化 Endpoint URI 和补齐默认值。
含扩展描述符、其他传输类型、多个端点或自定义端点属性的接口保留 Custom 编辑方式。
仅修改草稿说明并保存时，必须保留描述符、来源顺序和声明端点配置，包括优先级、权重和元数据。
参见 [RAD 示例](./rad-protocol-spec.md#136-openai-compatible-chat-completions)。

### 5.5 Agent Client Protocol（ACP）Registry Console 绑定

Next Console 提供 Agent Client Protocol（ACP）预设，用于从 ACP Registry 索引导入单条
Agent 条目。`agent-client-protocol` 是存储模型和 RAD 过滤使用的协议 token；Console 展示为
`ACP`。本绑定不覆盖已并入 A2A 的 Agent Communication Protocol（#14804）。

该预设创建一个 `AgentCallInterface`，映射如下：

| Agent 字段 | ACP Registry 映射 |
| --- | --- |
| `protocol` | 规范 token `agent-client-protocol`，同时用于 RAD `protocolsAny` 和 `protocols` 过滤。 |
| `protocolVersion` | 可选的 ACP 线协议版本，与 Registry 条目 `version`（Agent 发布版本）相互独立；留空时省略。 |
| `descriptorMediaType` | `application/json`。 |
| `nativeDescriptor` | `{ "registry": <registry entry>, ... }`。条目保留 `id`、`name`、`version`、`distribution` 及其他未知字段；仅显式配置远程时添加 `remote`。 |
| `endpointSets[source=DECLARED].endpoints` | 纯 stdio 条目省略；显式配置远程调用时，包含恰好一个由 `nativeDescriptor.remote` 派生的 Endpoint。 |
| `endpointSourceOrder` | 由用户选择声明优先或运行时优先。 |

导入单条条目时，使用 Registry `id` 预填 `agentName`，允许单独调整；未手动修改时
预填值跟随 Registry `id`，手动修改后继续编辑条目 JSON 会保留手填名称。预览与提交共用 Nacos
身份约束：1～64 个可打印 ASCII 字符（0x20～0x7E），且不能全为空格。Registry `name` 用作 `displayName`，
预览与提交按服务端 128 个 Unicode 码点的展示名限制校验其码点数；原始条目（包括 `id` 和 `name`）
保持不变。`version` 投影为 Agent Version，`description` 投影为 Agent 描述。可选的 `protocolVersion`
遵循服务端 1～64 个非空白可打印 ASCII 字符（0x21～0x7E）约束，留空时省略。
之后修改 Agent Version 时不会改写条目 version：Console 会提示警告，并将两者独立保存。
粘贴整个 Registry 索引、数组、非对象 JSON、缺少 `id`、`name`、`version` 或 `distribution`
的条目、非法语义化版本，以及不含受支持分发方式（`binary`、`npx` 或 `uvx`）的条目，
都会给出明确可操作的校验错误。每个 binary 平台必须提供非空字符串 `archive`（绝对 URI）
与 `cmd`；校验错误明确指出平台及字段，即使存在其他可用分发方式也不会跳过。

ACP Registry 的分发信息不是可调用 Endpoint 信息。归档 URL、包名、可执行文件路径、参数和
环境变量保留在 `nativeDescriptor.registry` 内，不得转换为声明 Endpoint。纯 stdio 条目因此
没有声明 Endpoint，客户端基于 Registry 描述符在本地启动分发。

远程调用是面向显式暴露 ACP 远程传输部署的可选扩展。发布者必须同时填写 `remote.uri` 和
`remote.transport`，或同时留空；不设默认传输协议。填写后，Console 按现有 Endpoint URI 和
transport 规则校验，并从该组合派生 `endpointSets[source=DECLARED].endpoints`。两种表达
不得独立编辑。只有显式提供的远程 URI 才能成为声明 Endpoint；归档地址和包地址永不成为
Endpoint。

已有自定义 `agent-client-protocol` 配置只有在可无损回填时才自动使用 ACP 预设：协议 token
精确匹配、JSON descriptor media type、descriptor 仅含 `registry` 和可选 `remote`、Registry
条目合法、endpoint source order 合法，并且要么没有 `endpointSets`（纯 stdio），要么恰好
有一个与 remote 配置匹配的声明 Endpoint。其余配置继续在 Custom 模式编辑；仅修改草稿说明
后重新保存时，保留原 descriptor 和 Endpoint 表达。未编辑的 Custom 接口直接复用完整原始
定义，包括 Endpoint 优先级、权重、metadata、健康状态、bindings 和来源集合信息。

Registry 条目、`remote` 和 Endpoint metadata 中不得保存凭据、token 或其他敏感信息。参见
[ACP Registry 格式](https://github.com/agentclientprotocol/registry/blob/main/FORMAT.md)和
[ACP 传输](https://agentclientprotocol.com/protocol/transports)。


## 6. 管控面读取模型

管控 API 使用有界视图，而不是一个无界聚合对象：

| 视图 | 包含 | 不包含 |
| --- | --- | --- |
| `AgentSummary` | 展示、治理、统一 versionInfo；详情可带 extensions，列表省略它。 | Descriptor、Endpoint、完整历史。 |
| `AgentOverview` | AgentSummary 详情投影和有界的 Version Summary page。 | Version payload 和 Runtime Endpoint。 |
| `AgentVersionSummary` | Version、status、审核 Pipeline 结果、author、change description、digest 和时间。 | CallInterface payload。 |
| `AgentVersionDetail` | 精确 Version 元数据和完整 CallInterface。 | Runtime Endpoint。 |
| `RuntimeEndpointSnapshot` | 一个 Agent 和 protocol 的原始运行时快照，可按 Version 过滤。 | Descriptor、publisher identity、最终可发现性结论。 |

`RuntimeEndpointSnapshot` 不分页，包含：

```text
namespaceId / agentName / version?
callInterface {
  protocol,
  endpointSets[] {
    source = RUNTIME, lastUpdatedTime,
    endpoints[] { uri, transport, priority, weight, metadata,
      bindings[] { runtimeVersion, versionRange }, enabled, healthy }
  }
}
```

Console 展示状态由两个布尔值推导，不返回 state 字段。按顺序判定：`enabled=false` 为 `DISABLED`；否则 `healthy=false` 为 `UNHEALTHY`；
其他项为 `AVAILABLE`。`lastUpdatedTime` 使用本次构建 Snapshot 的 Naming `ServiceInfo.lastRefTime`，
因此同一 Snapshot 的全部 item 共享同一个 Service 投影观察时间。它不是单个 Endpoint 的分布式事实或
缓存校验器；Naming 每次重建该 Service 投影时都可能改变它。跨节点相等性和 Watch 去重使用由内容
派生的 `sourceRevision`。

`protocol` 必填。没有 `version` 时，Snapshot 对该 protocol 下每个 Endpoint 自然键返回一个有效项
及其全部 Version binding；指定 `version` 时，只保留命中该 Version 的 binding，并在没有
剩余 binding 时移除该项。没有实例时返回空 `callInterface.endpointSets[0].endpoints[]`。Snapshot 不应用
`endpointSourceOrder`，也不声明某一项可发现。Console 只把 Version detail 和 Snapshot 作为
独立读取事实进行组合。

RAD Catalog、Discover 和 Watch 对象属于数据面视图，只由
[RAD 协议规范](rad-protocol-spec.md)定义。特别是，`AgentDiscoveryResult` 将一个 online
Version 定义与允许的 DECLARED 和 RUNTIME Endpoint set 组合，但不作为事实保存。

### 6.1 统一模型与查询边界

管理与发现共用具体 Java 类型 `AgentCallInterface → EndpointSet → Endpoint`，source 放在 Set。
定义只包含 DECLARED Set，并保留完整 endpointSourceOrder，包括 RUNTIME 优先策略。
Runtime 查询在 callInterface 下返回恰好一个 RUNTIME Set，空结果也保留 Set；无需存在 Agent
定义，省略 descriptor。外层 RuntimeEndpointSnapshot 保留身份和可选 version，Console 另保留
namingServiceRef。删除嵌套的 SnapshotItem 地址包装。

管理返回 enabled，将 Naming 观察时间统一放到 EndpointSet；本轮管理结果省略 sourceRevision。
Discover/Watch 必须返回 sourceRevision，endpointSourceOrder 和观察时间省略或为 null；Endpoint 输出 enabled=true，不再包含派生的 state 字段。
其过滤、bindings 并集、来源顺序、空 Set 和判等规则保持。共用类型不意味着合并 API，也不意味着
管理和发现共用同一个贡献筛选算法。

### 6.2 写入政策与定义存储

Runtime 注册/完整替换接受 healthy/enabled，均缺省 true，显式 null 非法；healthy 表示当前贡献的上报健康值，不是永久健康开关。
ACTIVE HTTP heartbeat 保留显式上报值；后续继续遵循现有 Naming 活性及恢复规则。
DECLARED 接受但不持久化 healthy/管理状态，读取返回 healthy/enabled=true；注销仅读取自然键业务字段，忽略共享 Endpoint 其他属性。输入 bindings 逐字段继承 Batch 默认值；EndpointSet revision 和观测值由服务端维护。定义提交的 sourceRevision 忽略。
非法 JSON 类型、身份、URI、metadata、批次版本仍报错。只调用 Java setter 不发送请求。

内部保留 AgentVersionContent 容器，成员复用统一类型。存储显式投影完整定义和声明地址，排除
Runtime、健康、管理字段、revision 和观察时间；读取校验同步采用新格式。不支持 BETA 存储/导出
升级兼容。digest 基于实际保存 bytes，所有派生引用应一致。Artifact 经投影导出相同定义结构；
原生 A2A AgentCard 保持。输入归一化移除维护字段，读取复制保留各视图允许的字段。

### 6.3 验收

[完整测试方案](../../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_TEST_PLAN.md)按 16 组
跟踪契约、存储、运行时、Watch、旧 A2A、迁移、索引、导出、Console 和 transport；执行证据与
计划分开记录。历史 A2A 迁移仍在范围内，真实故障恢复和集群故障注入继续延期。
默认发现协议并集问题 MODEL-D01 单独登记，本轮不改变该行为。

## 7. 容量与安全

目标管控模型在写入任何 Agent 或 Version 事实之前执行以下上限：

| 字段 | 上限 |
| --- | ---: |
| `displayName`、`provider.name` | 128 Unicode code point。 |
| `description` | 2048 字符。 |
| Icon、provider 或 declared Endpoint URI | 2048 字符。 |
| 公开 tag | 32 项，每项 64 字符。 |
| Agent `extensions` | 32 项；key 128 字符；序列化后的 UTF-8 JSON 合计 16 KiB。 |
| `protocol`、`protocolVersion` | 32 和 64 字符。 |
| 每个 Version 的 CallInterface | 16。 |
| 每个 CallInterface 的 Declared Endpoint | 64。 |
| Endpoint metadata | 32 项；key 64、value 256 字符。 |
| `AgentVersionContent` | 1 MiB。 |

`biz_tags` 只保存用户设置的公开 tag，不保存服务端派生索引；序列化后的 JSON 不得超过
1024 字符。

Descriptor、extension 和 Endpoint metadata 不得包含明文 credential。审计记录不得记录
完整 native descriptor、security scheme 或敏感 Endpoint metadata。Runtime 发布和物理存储
上限由 [Agent 存储规范](agent-storage-spec.md)定义。

## 8. A2A 兼容边界

迁移后，旧 A2A API 是 Agent 模型上的兼容 facade，不再创建第二个 AgentCard 事实源。

| A2A 值 | Agent 模型投影 |
| --- | --- |
| AgentCard name 和 version | `agentName` 和 Agent Version 身份。 |
| 完整 AgentCard | A2A CallInterface `nativeDescriptor`。 |
| A2A protocol version | CallInterface `protocolVersion` 和 native descriptor。 |
| Root URL 和 supported/additional interface | Adapter 派生的 declared Endpoint。 |
| `registrationType=URL` | Declared-first 来源顺序。 |
| `registrationType=SERVICE` | Runtime-first 来源顺序。 |
| Runtime A2A endpoint version | `runtimeVersion` 和精确 `[version]` range。 |

A2A 兼容 facade 只支持 A2A protocol，因此旧 A2A latest 和通用 Agent latest 使用同一个 label。
Adapter 根据 native descriptor 和适用的 Endpoint 投影重建旧查询 DTO。URL 形态读取使用
declared 地址，service 形态读取使用 runtime 地址；不存在 runtime 地址时使用 declared 地址
作为兼容后备。

通过旧 API 发起的新写入执行本规范的身份、Version、不可变和容量规则。为保留代码优先的
A2A 发布能力，它们可以使用有审计的内部直接 online 转换，但不得覆盖已经发布 Version 中
不同的内容。

Runtime A2A 发布和注销投影由 [Agent 存储规范](agent-storage-spec.md)定义。

历史 Config Row、历史 Naming Layout、混合 Member 运行、事实源切换、回滚和异常历史身份遵循
[历史 A2A 升级迁移规范](a2a-upgrade-migration-spec.md)。`AUTO` 同步期间，已经完整对账的 Agent
可以通过标准读取可见，但终态切流前，普通 Agent Mutation 不得修改
`legacy-a2a-migration-v1` 事实。独立创建且冲突的标准 Agent 永远不被覆盖。这些迁移限制不放宽
本目标模型的身份、生命周期、校验、存储、Search 或 Visibility 规则。

临时迁移实现计划在 Nacos 4.0 删除；已经标准化的 Agent 事实和纯 AgentCard Adapter 在删除后
继续有效。

Agent 和 AgentSpec 可以通过通用资源关系互相引用，但不互相拥有生命周期。本版本不增加
Agent 专用 `sourceRef`、`defaultInterfaceId`、`interfaceId`、`descriptorDigest` 或随机
Endpoint 标识。

Java 绑定的统一 Agent/RAD 包、抽象字段基类和具体模型边界遵循
[Agent API 规范 — Java 模型绑定](./agent-api-spec.md#java-模型绑定)。
该组织方式不重命名协议/schema 概念，不改变存储或发现语义。

### 序列化器无关的公开模型（Schema 0.5.0）

可选引用属性允许省略或 null，不产生额外业务含义。Endpoint priority/weight/healthy/enabled 为非 null 生效值，默认依次为 0/1/true/true，priority 按升序优先。定义存储保留显式投影，排除健康、bindings、enabled 和观测字段；管理运行时查询保留 Naming 的实际健康及启用状态。Java 版本派生方法采用 onlineCnt()/latestVersion()，JSON 仍只有 labels 与 onlineVersions 等事实字段。

采用[管理 Schema 0.5.0](../../schemas/ai/agent/agent-management.schema.json)。[Artifact Schema 0.5.0](../../schemas/ai/agent/agent-artifact.schema.json) 引用该公开结构，Artifact payload schemaVersion 仍为 1.0。历史 Schema 通过 Git tag/commit 追溯。

共享 JSON Schema 保留默认 PUBLIC/PRIVATE 契约。AgentModelValidator 内部通过 AgentScopeProvider 查询允许值，调用方签名不变；没有 Provider 时仅接受内置值。声明额外 scope 的部署同步扩展自己的 Schema 发行版本，开源 Schema 不放宽为接受任意字符串。
