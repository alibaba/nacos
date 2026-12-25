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

# Remote Agent Discovery 协议规范

| 项目 | 值 |
|---|---|
| 状态 | 实验性；对协议版本 `0.5.0` 具有规范性 |
| 协议版本 | `0.5.0` |
| 范围 | Remote Agent 搜索、发现、订阅和运行时端点发布 |
| 目标 | 通过少量稳定对象返回 Agent 调用描述和当前可用地址 |

本文定义 Nacos Remote Agent Discovery（RAD）协议与传输无关的核心语义。
HTTP、gRPC 和 SDK Binding 可以使用各自的本地类型，但线上字段和可观察行为必须与
本文等价。

## 1. 定位与范围

RAD 回答两个问题：

1. 目标未知时，哪些 Agent 可能满足需求；
2. 选定 Agent 版本后，哪些调用协议和端点当前可用。

RAD 返回调用远程 Agent 所需的元数据，但不代理调用，也不定义 Agent 消息、任务或
会话协议。

### 1.1 操作

RAD 0.5.0 定义五个操作：

| 操作 | 输入 | 输出 | 语义 |
|---|---|---|---|
| `Search` | `AgentSearchRequest` | `AgentCatalogPage` | 分页搜索候选 Agent |
| `Discover` | `AgentDiscoveryRequest` | `AgentDiscoveryResult` | 返回一个 Agent 版本的完整调用快照 |
| `Watch` | `AgentDiscoveryRequest` | 逻辑 `AgentDiscoveryResult` 流 | 通过 Binding 定义的失效提示与重新查询流程观察完整替换快照 |
| `Register` | `AgentEndpointRegistrationBatch` | 成功或错误 | 完整替换当前发布者的运行时 Endpoint Batch |
| `Deregister` | `AgentEndpointDeregistrationBatch` | 成功或错误 | 从发布者期望 Batch 中移除 Endpoint 自然键 |

`Watch` 复用 `Discover` 请求作为公开输入，并以 Discover 结果作为逻辑输出。传输
Binding 可以只投递变化提示，并要求 Consumer 执行一次经过鉴权的 Discover，之后才向
应用发布新的完整快照。此类传输信封不属于 RAD 根消息。

### 1.2 范围外内容

RAD 0.5.0 不定义 Agent 管理生命周期、客户端连接与重连、内部存储、历史兼容、
MCP、调用代理、凭据、重试或负载均衡。Agent 资源和版本语义由
[Agent 管理规范](./agent-management-spec.md)定义。

## 2. 公共约束

### 2.1 命名空间

每个操作都在且只在一个生效命名空间中执行。

- 顶层请求只携带一次 `namespaceId`。
- 嵌套的 Agent 引用、Filter 和 Endpoint 不重复携带该字段。
- Binding 可以从客户端配置或请求上下文取得该值，但必须在进入 RAD 核心语义前将
  缺省命名空间规范化为 `public`。
- 缓存、订阅、鉴权和发布者贡献键必须包含生效命名空间。

`namespaceId` 遵循 Nacos 公共 Namespace 契约，包含 1～128 个
`[A-Za-z0-9_-]` 字符。

### 2.2 Agent、Protocol 与 Label 身份

Agent 的公开身份是 `(namespaceId, agentName)`。

`agentName` 必须：

- 包含 1～64 个可打印 ASCII 字符；
- 至少包含一个非空格字符；
- 按大小写敏感的原值进行比较；
- 不执行 trim、转小写、slug 或其他改写。

`protocol` 包含 1～32 个字符并匹配
`[A-Za-z0-9][A-Za-z0-9-]{0,31}`。`label` 包含 1～64 个字符并匹配
`[A-Za-z0-9][A-Za-z0-9._-]{0,63}`。两者均大小写敏感。

`latest` 是保留 Label，用于解析 Agent 当前的 latest 版本。它不得出现在
`AgentVersionSummary.labels` 中。

### 2.3 Agent 版本

Agent 版本采用 `MAJOR.MINOR.PATCH[-PRERELEASE]`，总长不超过 64 个字符。
核心数值标识不得包含前导零。Prerelease 标识由 `.` 分隔，每一项匹配
`[0-9A-Za-z-]+`；只包含数字的 Prerelease 标识不得带前导零，除非它恰好是 `0`。

RAD 0.5.0 不接受 build metadata。版本身份和比较均大小写敏感，顺序遵循 SemVer
优先级，不得先将版本转换为固定宽度整数。

### 2.4 版本范围

`versionRange` 使用 Maven/POM 风格的区间括号，但每个边界必须是第 2.3 节定义的
Agent 版本，比较使用 RAD SemVer，而不是 Maven `ComparableVersion`。

| 形式 | 匹配规则 |
|---|---|
| `[1.0.6]` | 只匹配 `1.0.6` |
| `[1.0.0,1.0.6]` | `1.0.0 <= version <= 1.0.6` |
| `[1.0.0,2.0.0)` | `1.0.0 <= version < 2.0.0` |
| `[1.0.0,)` | `version >= 1.0.0` |
| `(,2.0.0)` | `version < 2.0.0` |

RAD 0.5.0 只接受一个精确版本或一个连续区间，不接受多个版本或区间的并集。表达式
不得包含空格，并且至少包含一个边界。缺失下界时使用 `(`，缺失上界时使用 `)`。

上下界都存在时，下界必须早于上界。只有两端均为闭区间时才允许上下界相等，此时
服务端将 `[version,version]` 规范化为 `[version]`；其他上下界相等的形式均非法。
`[1.0.0,2.0.0)` 只承诺所述 SemVer 比较，Prerelease 版本仍按 SemVer 优先级判断。
服务端存储并比较规范化后的形式。

### 2.5 协议版本协商

Binding 通过其文档或 Nacos 能力协商声明支持 RAD 0.5.0。RAD 根消息本身不携带
协议版本或 Schema 版本字段。

## 3. 公共模型

### 3.1 根消息

Schema 只暴露以下六个根消息：

| 根消息 | 用途 |
|---|---|
| `AgentSearchRequest` | `Search` 请求 |
| `AgentCatalogPage` | `Search` 结果 |
| `AgentDiscoveryRequest` | `Discover` 和 `Watch` 请求 |
| `AgentDiscoveryResult` | `Discover` 和 `Watch` 完整快照 |
| `AgentEndpointRegistrationBatch` | `Register` 的完整期望 Batch |
| `AgentEndpointDeregistrationBatch` | `Deregister` 的 Publisher Client 期望状态命令 |

语言 Binding 可以复用字段完全等价的本地类型。例如 Java 可以使用
`Page<AgentSummary>` 实现 `AgentCatalogPage`，不必再引入一个分页类。

### 3.2 通用 JSON 规则

- 可选引用值允许省略或显式 `null`，均表示未提供；必填值及 Endpoint priority、weight、healthy、enabled 不得为 null。
- 普通对象不接受未知属性。
- 只有 `nativeDescriptor` 和明确声明的 `metadata` Map 是开放内容。
- 可选请求数组一旦出现就至少包含一项；必需的响应集合为空时明确返回 `[]`；Schema 声明
  `minItems: 1` 的可选响应集合为空时省略该字段。
- 空 Filter 对象 `{}` 表示不进行过滤。
- 空 Metadata 对象 `{}` 规范化为省略该字段；空 `metadataSelector` 等价于不进行
  Metadata 过滤。

### 3.3 `AgentSearchRequest`

| 字段 | 必选 | 语义 |
|---|:---:|---|
| `namespaceId` | 是 | 生效命名空间 |
| `agentNameContains` | 否 | 对 `agentName` 执行大小写敏感的字面量子串匹配 |
| `tagsAll[]` | 否 | Agent 包含全部给定 Tag |
| `protocolsAny[]` | 否 | 至少一个 online Version 暴露任一给定调用协议 |
| `pageNo` | 否 | 从 1 开始的页码，缺省为 `1` |
| `pageSize` | 否 | 每页数量，缺省为 `20`，最大为 `100` |

按 Protocol 筛选是 RAD 的结果语义，不规定物理索引实现。实现可以读取 online Version
目录，也可以维护独立的派生索引，但不得把 Protocol 值编码为公开 Agent tag。

`%`、`_` 等对底层查询语言具有特殊含义的字符必须作为普通字面量处理。

### 3.4 `AgentCatalogPage`、`AgentSummary` 与 `AgentVersionSummary`

`AgentCatalogPage` 继续使用 `totalCount / pageNumber / pagesAvailable / pageItems[]`。
每个条目使用 AgentSummary 的发现目录视图：

```text
agentName / displayName? / description? / iconUrl? / provider? / tags?
versionInfo {
  labels { latest: version, customLabel?: version }
  onlineVersions[] AgentVersionSummary { version, labels[]?, protocols[] }
}
```

- onlineVersions 按 SemVer 降序完整列出全部在线版本，版本不重复；protocols 非空且不重复。
- labels 映射只保留指向在线版本的标签，必须有 latest；单版本 labels[] 不含 latest。
  两处标签是同一事实的查询投影，必须一致。没有标签的条目可省略 labels[]。
- 不返回 namespaceId、管理字段、extensions、editingVersion、reviewingVersion、descriptor 或 Endpoint。
  同一个 Java AgentSummary/AgentVersionInfo/AgentVersionSummary 类型按查询场景投影字段。
- latest 从 versionInfo.labels["latest"] 读取，在线数量由 onlineVersions 长度给出；
  不再返回顶层 latestVersion/versions 或独立 onlineCnt。
- 在线版本数量没有产品级硬上限，不能静默截断；保留 Binding 的响应大小限制及对应错误。
- Search 不承诺存在健康 Endpoint；发现选择器和 Endpoint 语义保持本规范后续章节的现状。

### 3.5 `AgentReference`

| 字段 | 必选 | 语义 |
|---|:---:|---|
| `agentName` | 是 | 生效命名空间中的 Agent 名称 |
| `version` | 否 | 选择一个在线的精确版本 |
| `label` | 否 | 在请求时将 Label 解析为一个在线版本 |

`version` 与 `label` 互斥。定义元数据始终解析为一个精确在线版本。两者都缺失时，
定义使用当前 latest，但 Runtime Endpoint 的兼容目标集合包含全部在线版本。显式
`label=latest` 的语义不同：定义和 Runtime Endpoint 都严格限制为当前 latest。
精确 version 或其他 label 同样只使用一个解析版本。

### 3.6 `AgentDiscoveryFilter`

Filter 的全部字段都是可选字段：

| 字段 | 语义 |
|---|---|
| `protocols[]` | 允许的调用协议 |
| `protocolVersion` | 与候选接口进行精确匹配 |
| `transports[]` | 允许的传输类型 |
| `endpointSources[]` | 允许的 `RUNTIME` 或 `DECLARED` 来源 |
| `metadataSelector` | Endpoint Metadata 包含全部精确键值 |

同一数组内按 OR 匹配，不同字段之间按 AND 匹配。Filter 只裁剪一次发现结果，不会
选择另一个 Agent 版本，也不执行负载均衡。

### 3.7 `Endpoint`

所有操作复用一个 `Endpoint` 模型：

| 字段 | 必选 | 语义 |
|---|:---:|---|
| `uri` | 是 | 完整绝对调用 URI，最长 2048 个字符 |
| `transport` | 是 | 规范化传输类型，包含 1～64 个 `[0-9A-Za-z+-]` 字符；例如 A2A `HTTP+JSON` |
| `priority` | 否 | 越小越优先，整数 `0..2147483647`，缺省为 `0` |
| `weight` | 否 | 同一 Priority 内的权重，数字 `0..10000`，缺省为 `1` |
| `metadata` | 否 | 最多 32 个扁平字符串键值 |
| `healthy` | 生效值 | 非 null boolean，缺省 true；Runtime 返回当前聚合健康，Declared 仅假定可用，不代表探活。 |
| `enabled` | 生效值 | 非 null boolean，缺省 true；Runtime 注册允许指定，Naming 运维覆盖优先；发现排除 disabled contribution。 |

上下文规则：

- Register 允许提交 `healthy` 和 `enabled`，均缺省 true、显式 null 非法。bindings 按第 3.12 节继承 Batch 默认值；EndpointSet revision 和观测时间由服务端维护。
- `DECLARED` Endpoint 返回生效值 `healthy=true`、`enabled=true`，不表示探活结果，也不进入版本定义存储。
- `RUNTIME` 发现结果中的 Endpoint 必须包含 `healthy`。
- Deregister 只读取 `uri` 和 `transport`，忽略共享 Endpoint 的其他属性；允许直接传入查询得到的 Endpoint。它们是公开对象中代表 Endpoint
  自然键的字段。它是 Publisher Client 的便利命令；Nacos Binding 先将其应用到
  本地期望状态，再发送完整替换 Batch。

运行时 Endpoint 不使用 `endpointId`。

发现结果复用 `Endpoint`，包含
`bindings[] { runtimeVersion, versionRange }`。`DECLARED` Endpoint 不包含该字段，
每个 `RUNTIME` Endpoint 的该字段非空。它是使该 Endpoint 命中当前发现目标集合的
enabled publisher binding 的有序去重并集；不会暴露 publisher 身份或存活时间。

### 3.8 Endpoint 自然键与规范化

运行时 Endpoint 的自然键是：

```text
(namespaceId, agentName, protocol,
 normalizedHost(uri), effectivePort(uri), normalizedTransport)
```

Path、Query、Metadata、Priority 和 Weight 不参与身份。同一分组内的两个 Endpoint
不能只依靠不同 Path 并存。

规范化规则：

- URI 包含 Scheme 和 Host，并具有显式或可推导的有效端口。`http` 和 `ws` 推导
  端口 `80`，`https` 和 `wss` 推导端口 `443`；其他 Scheme 必须显式提供端口。
- URI 不得包含 User-info 或 Fragment。
- Scheme 和 DNS Host 转为小写，DNS Host 使用 ASCII A-label。
- IPv4 和 IPv6 使用稳定文本形式。
- 输出 URI 必须显式包含生效端口。
- Transport 使用 Registry 接受的规范值，不自动转换大小写。
- Priority 和 Weight 在比较前分别物化为 `0` 和 `1`。
- Metadata 按 Key 排序后比较，Map 顺序不影响相等性。

### 3.9 `EndpointSet`

声明来源和运行时来源复用一个对象：

```text
EndpointSet {
  source = DECLARED | RUNTIME
  sourceRevision
  endpoints[] Endpoint
}
```

`source` 决定健康值的来源与运行时 binding 约束。`AgentDiscoveryResult` 不返回
`endpointSourceOrder`。Registry 按选中 Agent 版本声明的来源顺序输出
`endpointSets[]`，应用 Filter 后保持剩余来源的相对顺序。已经声明但当前为空的来源
仍以 `endpoints=[]` 和稳定的 `sourceRevision` 返回。

### 3.10 `AgentCallInterface` 与 `AgentDiscoveryResult`

```text
AgentDiscoveryResult
├── namespaceId / agentName / version / contentDigest
├── description? / tags?
└── callInterfaces[] AgentCallInterface
    ├── protocol / protocolVersion?
    ├── descriptorMediaType / nativeDescriptor
    └── endpointSets[]
        ├── source / sourceRevision
        └── endpoints[]
```

`AgentCallInterface` 与[Agent 管理规范](./agent-management-spec.md)共用 Java 类型及包含关系。
发现投影省略管理字段和来源顺序，包含解析后的 EndpointSet；Schema 约束按发现上下文定义。

规则：

- `version` 是提供定义元数据的在线精确版本。省略选择器时它仍为当前 latest，即使
  Runtime Endpoint 可以同时服务多个在线版本。
- 一个版本最多包含 16 个调用接口，Protocol 不重复。
- 调用接口保持 Agent 版本定义中的顺序。
- `nativeDescriptor` 可以是任意非 null JSON 值。
- `descriptorMediaType` 描述 `nativeDescriptor`。
- `endpointSets[]` 是本次发现快照的权威地址，`nativeDescriptor` 中的地址不得覆盖它。
- `description`、`tags` 来自当前 Agent 公共元数据，查询旧的精确版本时也是如此；
  与所选版本的 nativeDescriptor 描述独立。描述可选、最多 2048 字符；标签可选、
  大小写敏感且不重复，最多 32 个，每个 1..64 字符，无标签时省略或返回 null。
  即使过滤后 callInterfaces 为空，仍返回这些公共字段。
- 结果不返回 displayName、iconUrl、provider、Owner、Scope、Extensions 或发布者身份。
  复用当前链路已经读取的 Agent 元数据，不增加查询。

### 3.11 Digest 与 Revision

`contentDigest` 标识完整且不可变的版本内容：

- 格式为 `sha256:` 加 64 位小写十六进制字符。
- 覆盖有序调用接口、`nativeDescriptor`、内部来源顺序和声明 Endpoint。
- 不覆盖状态、latest、Label、管理元数据或运行时 Endpoint。
- Consumer 只比较完整值，不自行计算。

每个发现投影具有一个 `sourceRevision`，其作用域包含 namespace、Agent、定义版本、
protocol、source 和选择器语义：

- 它是不透明的相等性 Token，不能排序或跨作用域比较。
- Endpoint 成员、URI、Transport、Priority、Weight、公开 Metadata、健康状态或返回的
  Runtime binding 来源变化时必须改变。
- 心跳时间、发布者数量或内部存储 Revision 本身不要求它改变。
- 空 EndpointSet 也具有稳定 Revision。
- `DECLARED` 集合使用 Version `contentDigest`。Nacos `RUNTIME` 集合使用
  `murmur3-x64-128-v1:<32 lowercase hex>`，并按照
  [Agent 存储规范](agent-storage-spec.md)中的确定性投影契约生成。Consumer 仍把两种形式
  都视为 opaque，不自行计算。

### 3.12 Endpoint Batch

`AgentEndpointRegistrationBatch` 包含：

```text
namespaceId / agentName / protocol
runtimeVersion? / versionRange?    # 每个 Endpoint 的逐字段默认值
endpoints[]                       # 1..1000，每个 Endpoint 可输入一条绑定
```

每个 Endpoint 只有一条生效绑定。bindings 缺省或 null 时继承 Batch；提供列表时必须恰好含一个
非 null 对象，空列表、多条绑定、null 列表项均拒绝。逐字段计算：

```text
runtimeVersion = Endpoint.binding.runtimeVersion ?? Batch.runtimeVersion
versionRange   = Endpoint.binding.versionRange ?? Batch.versionRange
                 ?? exact(runtimeVersion)
```

仅缺省/null 表示继承，空字符串非法；提供的 Batch 默认字段本身须语法合法。最终 runtimeVersion
必须存在且被生效范围包含。不能在 Endpoint 覆盖前补 Batch 精确范围：2.0.0 可以继承
[1.0.0,2.0.0]，不能继承 [1.0.0,2.0.0)；Batch 无范围时才补 [2.0.0]。

每个 Publisher 对 `(namespaceId, agentName, protocol)` 提交完整期望快照；全部 Endpoint 的
生效绑定通过校验后才原子替换，任一非法则原发布不变。不同 Endpoint 可以携带不同版本对。
输入每 Endpoint 仅一条，查询仍可聚合多个 Publisher 的多条绑定。SDK 深复制并保存展开后的
绑定用于局部注销、缓存和 redo；HTTP/gRPC 服务端共用同一规则，不依赖 SDK 预处理。
预注册仍不要求 Agent/Version 存在。

`AgentEndpointDeregistrationBatch` 包含：

```text
namespaceId / agentName / protocol
endpoints[] { uri, transport }
```

`AgentEndpointDeregistrationBatch` 表示逻辑命令，不要求各语言 Binding 提供独立对象。
Java SDK 使用 agentName、protocol、List<Endpoint> 三个参数，namespace 由实例提供。Publisher Client
从本地缓存的 Registration Batch 中删除给定自然键，再注册完整的剩余 Batch。没有
Endpoint 剩余时，注销 `(namespaceId, agentName, protocol)` 下该 Publisher 的整份
Publication。Nacos Server 不针对该对象执行局部 read-merge-write。

## 4. Search

Search 必须：

1. 只返回调用方可见、已启用、至少存在一个在线版本且 latest 有效的 Agent；
2. 应用 `agentNameContains`、`tagsAll` 和 `protocolsAny`；
3. 按原始 `agentName` 进行大小写敏感的 ASCII 升序排序；
4. 对相同请求和数据快照提供稳定分页；
5. 返回 `totalCount`、`pageNumber`、`pagesAvailable` 和 `pageItems`；
6. 不加载或返回完整描述和 Endpoint。

`pageNo` 缺省为 `1`，`pageSize` 缺省为 `20` 且最大为 `100`。

Search 复用 [AI 资源检索规范](ai-resource-search-spec.md)定义的共享 Search Core，并将
请求固定为 `resourceType=agent`：

- `agentNameContains` 映射为大小写敏感的 `LITERAL_CONTAINS`，其中 `%`、`_` 和 escape
  char 均为普通字符；
- `tagsAll` 映射为大小写敏感的 `EXACT_ALL`；
- `protocolsAny` 映射为大小写敏感的 `EXACT_ANY`；
- 多类 filter 使用 AND 组合；过滤、可见性和当前性校验都必须在 total 和页截断前完成；
- Agent 的完整 online Version 目录来自当前 Search document，Runtime Endpoint、健康状态、
  Publisher 和心跳不进入 Search 索引或响应。

`nacos.ai.rad.search.mode` 可以选择 `AUTO`、`INDEX` 或 `SCAN`。`AUTO` 和 `INDEX` 在
Agent projection readiness 前后都使用共享索引；generation 未 READY 时返回当前快照，total
和分页可能不完整，同时输出不包含查询内容的限频诊断。`SCAN` 显式选择旧兼容路径。索引调用
失败不得按请求回退，单次请求也不得混合两条路径。三种模式必须保持本节的过滤、排序、可见性
和版本目录语义。

## 5. Discover

`AgentDiscoveryRequest` 包含：

```text
namespaceId
reference: AgentReference
filter?: AgentDiscoveryFilter
```

Registry 按以下顺序执行 Discover：

1. 在生效命名空间中按原值查找 `agentName`。
2. 使用 `version`、`label` 或 latest 解析一个定义版本。
3. 校验可见性、Agent Enabled 状态和定义版本 Online 状态。
4. 按定义版本顺序加载调用接口。这些接口是权威定义；latest 已移除的 protocol 不会
   被旧 Runtime Publication 重新带回。
5. 构建 Runtime 兼容目标集合。`version` 和 `label` 都缺失时包含全部当前在线版本；
   其他情况只包含解析出的精确版本，包括显式 `label=latest`。
6. 保留 `versionRange` 至少包含一个目标版本的 Runtime binding，并在每个 Endpoint
   返回命中 binding 的并集。
7. 排除 `enabled=false` 的运行时 Instance，保留 `healthy=true` 和
   `healthy=false` 的 Instance。
8. 聚合具有相同公开 Endpoint 自然键的匹配贡献。
9. 应用可选 Filter。
10. 按调用接口、来源、Priority 和稳定自然键返回完整快照。

过滤后无匹配结果的固定形态为：

| 无匹配层级 | 返回形态 |
|---|---|
| `protocols` 或 `protocolVersion` | `callInterfaces=[]` |
| `endpointSources` | 保留接口并返回 `endpointSets=[]` |
| `transports` 或 `metadataSelector` | 保留 EndpointSet 并返回 `endpoints=[]` |

`healthy=false` 的运行时 Endpoint 仍保留在结果中。只选择健康 Instance、应用
Priority 和 Weight，以及无健康 Instance 时是否回退，都属于 Consumer 职责。

## 6. Watch

Watch 使用与 Discover 相同的公开请求和完整结果，但它的 Wire Binding 是失效提示
协议，而不是业务数据流。

- Consumer 在向应用暴露初始完整 `AgentDiscoveryResult` 前执行经过鉴权的 Discover。
  `NOT_FOUND` 可以保留为有界的本地 Pending Intent，使之后创建或上线目标时可以恢复，
  且不改变公开 Watch 身份。
- Server 只记录已鉴权的 Active Watch Intent。变化生产者将匹配的 Projection 标记为
  Dirty；Transport 在执行前合并重复 Dirty 标记。
- 通知只包含 Watch 身份、事件类型以及可选的已观测 Projection Fingerprint，不得包含
  Agent Descriptor、Endpoint、Metadata、凭据或完整 Discover 结果。
- 收到通知后，Consumer 执行普通的、经过鉴权的 Discover。只有该结果可以替换本地
  Snapshot 并到达应用 Listener。
- Consumer 比较重新查询所得完整结果与缓存的 Canonical Fingerprint；相同则抑制回调，
  不同则原子替换缓存并发送一个完整替换快照。
- Fingerprint 只是相等性 Token，不是 Sequence、鉴权证明、Replay Cursor 或顺序保证。
  当最终公开 Projection 回到 A 时，A-B-A 变化可以被合并。
- 匹配的定义、Label、Runtime 注册、更新、注销、存活或可见性变化将受影响的 Projection
  标记为 Dirty；不改变公开 Projection 的内部变化不应触发应用回调。
- Server 终止条件或重新查询得到的 `NOT_FOUND`、`PERMISSION_DENIED`、
  `RESOURCE_EXHAUSTED`、`CONFLICT` 等结果通过 Binding 的 Unavailable/Terminal 路径
  投递，不得作为陈旧业务数据投递。这仅结束远程绑定，不结束已接受 Java SDK 订阅；
  SDK Listener 仅对合法 Discover 确认目标缺失交付 UNAVAILABLE，其他失败内部重试。
- 重连时重新注册完整的当前 Watch Intent。丢失、重复、过期或跨节点通知是安全的，
  因为每个被接受的 Hint 后都会执行 Current-fact Discover 和 Fingerprint 比较。

Nacos 将逻辑 AI Resource 失效与物理 Storage 可见性分开处理。已提交的 Agent 操作会
产生一个不含 Payload 的 Resource Hint，其中只包含 namespace、资源类型、逻辑名称、
`CREATE`/`UPDATE`/`DELETE` 操作以及是否同时修改了 Storage。该 Hint 在本节点发布并尽力
发送给当前集群 Peer；它不携带资源内容或鉴权结果，也不改变已提交操作的结果。

`AiResourceStorage` Provider 声明 `STRONG`、`EVENTUAL_WITH_NOTIFICATION` 或
`EVENTUAL_WITHOUT_NOTIFICATION` 之一。为保持源码兼容，未实现新增方法的 Provider 默认
为 `EVENTUAL_WITHOUT_NOTIFICATION`，Listener 注册方法默认为空实现。支持通知的最终一致
Storage 只报告匹配资源类型的内容已经在本节点可见；该回调不是业务事件，也不要求解析
逻辑资源身份。内置 Nacos Config Provider 将本地 Config 可见通知映射为该回调。

对于 Agent Watch，逻辑 Resource Hint 和 Storage 可见回调都会进入同一个节点内存中的
延迟合并 Projection Refresh。该 Refresh 只能存在于内存，不得写入 `ai_resource_task`
或其他持久任务表。因此 Storage 回调先到、Resource Hint 先到、重复到达或跨越多个合并
窗口都安全：过早的 Refresh 可能仍读取旧的 Current Fact，后续信号会再次刷新；相同
Fingerprint 会抑制应用回调。周期性的 Active Projection Reconciliation 会修复丢失的
集群 Hint，或没有 Storage 通知的 Provider 所留下的缺口。Runtime Endpoint 失效仍复用
Naming 收敛后的 Service Change Event。

Canonical Watch Key 包含生效 `namespaceId`、规范化 `AgentReference`、规范化 Filter
以及调用方所有的订阅身份。Visibility 是鉴权决策，不进入 Projection Key 或 Fingerprint。

Watch 实现必须提供可关联的运维日志链路。Consumer 记录订阅创建与移除、选中的 Binding、
收到的 Hint、Discover 刷新结果和 Unavailable 状态转换；Server 记录准入或拒绝、已鉴权的
请求形态、变化 Fanout 或首次订阅触发原因、投递结果、耗时，以及 Client ID、Remote Address
等可获取的订阅者身份。gRPC 投递结果需要区分 ACK 成功、ACK 失败和超时；HTTP Long Poll
没有独立 Watch ACK，因此需要区分变化响应、超时和取消。实现使用稳定的摘要关联 Token
表示 Watch 身份，并缩短 Fingerprint。日志不得包含 Descriptor、Endpoint 内容、凭据、
原始 Metadata Selector Value 或其他业务 Payload。请求准入、生命周期和成功的变化投递使用
Info；常规无变化完成细节和成功超时应保留在 Debug 级别，容量、Transport、超时和投递失败
使用 Warning。

Nacos Watch Binding 的 Fingerprint 格式为
`sha256-canonical-json-v1:<64-lowercase-hex>`。摘要输入是生效默认值已物化并经过
Canonical JSON 编码的完整公开 `AgentDiscoveryResult`。保留本规范定义的公开数组顺序，
Object/Map Key 排序；排除内部 Owner、Connection、Heartbeat、Task 和 Timestamp 字段。

description 和 tags 参与发现指纹；tags 按字符串值排序后比较，单纯调整顺序不触发回调，
缺省与 null 等价。元数据修改复用已有资源失效通知，仅在公开投影变化时通知订阅者；
不改变 contentDigest 或 Endpoint sourceRevision。0.5.0 中这两个字段都缺省时，指纹保持原值。

## 7. Register 与 Deregister

### 7.1 校验与预注册

Register 校验：

- 请求结构、Endpoint 约束、权限和容量；
- `runtimeVersion` 和 `versionRange` 合法，并且范围包含 Runtime Version；
- 同一 Batch 不存在重复自然键；
- 请求不提交或覆盖 `protocolVersion`。

Register 校验只面向本次提交的完整 Batch，不扫描其他 Publisher，也不在写入前为
Endpoint 自然键建立 Reservation。

Register 不要求 Agent、Runtime Version、范围边界、范围内 Version 或对应调用接口
已经存在，因此支持 Endpoint 预注册。

预注册只创建运行时 Publication，不隐式创建 Agent、Version 或调用接口，也不会提前
进入普通 Discover。Discover 仍然要求 Agent 可见且 Enabled、目标 Version Online，
并且调用接口允许 `RUNTIME` 来源；它使用目标版本自身的描述和 `protocolVersion`。

Agent 和 Version 定义不拥有 Publication 生命周期。定义的创建、上线、下线或删除只
改变发现投影；Publication 本身由 Register、Deregister 和发布者存活状态管理。

### 7.2 Batch、幂等与原子性

一个注册 Batch 是当前 Publisher 对以下身份提交的完整期望 Publication：

```text
(namespaceId, agentName, protocol)
```

Batch 的 `runtimeVersion` 和 `versionRange` 是可选默认值，每个 Endpoint 展开成一组生效值；
不属于额外的 Publication 身份，也不形成服务端管理的 Binding Group。

规则：

- Binding 先校验全部 Endpoint，再为当前 Publisher 和 Publication 身份原子应用一个完整 Batch。
- Register 替换此前 Batch，未提交的 Endpoint 会被删除。
- 同一发布者重复提交相同内容时成功但不产生变化。
- Endpoint 字段、Runtime Version 或 Range 的变化通过完整 Batch 替换表达。
- 同一 Batch 出现重复自然键时整体拒绝。
- Publisher Client 串行修改本地期望 Batch。部分 Deregister 和 Version 替换都在
  本地计算新 Batch，再使用 Register 完整覆盖。
- 期望 Batch 变空时，Binding 删除当前 Publisher 在该 Service 下的整份 Publication。
- 注销本地不存在的 Contribution 成功且不发起远程变更。

单 Endpoint 操作使用长度为 1 的 `endpoints[]`；RAD 不定义单独的单条命令。

Nacos Server 路径只是 Naming 上的数据结构 Adapter：它把完整 Endpoint Batch
转换成 Naming Instance，再调用 Naming Batch Register 或整份 Publication
Deregister。它不读取此前 Publisher Payload、不做增量 Merge、不增加 Agent Service
Lock，也不在写入时扫描其他 Publisher。Admission 路径只统计当前 Publisher Client
全部已发布完整 Agent Batch 中的 Runtime Endpoint 条目，并结合操作前条目数以及目标
Batch 的既有和请求条目数执行每 Client 软水位判断；该检查与同一 Client 的 Naming Batch
替换必须串行执行。

### 7.3 Naming Publication 与多发布者

Publisher Transport 提供不透明的发布者身份和存活语义，发布者身份不进入发现结果。

每个 Publisher 对一个 `(namespaceId, agentName, protocol)` Naming Service 最多
贡献一份完整 Batch；其中每个 Endpoint 只有一组 singular `runtimeVersion` 和 `versionRange`，
不同 Endpoint 和不同 Publisher 可以贡献不同 pair。Nacos 读取路径从 Naming `ServiceStorage` 加载完整内部
Service 投影，保留 Range 命中目标 Version 的 Contribution，再按公开 Endpoint 自然键聚合
查询时 Binding。Agent 代码不直接遍历 Naming Client Index。

AP 收敛后能够投影为同一个公开 Endpoint 的 Contribution 必须具有相同的规范化 URI、
Transport、Priority、Weight 和 Metadata。Register 不执行跨 Publisher 的写前扫描。
当收敛后的 `ServiceStorage` 投影包含冲突 Payload 时，受影响的读取或 Watch 返回
`CONFLICT`，不得任意选择一个值。移除任一冲突 Publication 后，投影随 Naming
正常收敛恢复。健康状态在匹配的有效 Contribution 间聚合：

- 至少一个健康贡献时得到 `healthy=true`；
- 全部贡献都不健康时得到 `healthy=false`；
- 移除一个发布者时只移除其贡献；
- 发布者数量变化但公开 Endpoint 未变化时，不改变 `sourceRevision`。

## 8. 顺序与容量

调用接口使用版本定义顺序，EndpointSet 使用声明的来源顺序，Endpoint 先按 Priority
升序，再按稳定自然键排序。健康状态不改变顺序，Weight 不参与 Registry 排序。

一个版本最多包含 16 个调用接口；一个声明 EndpointSet 最多包含 64 个 Endpoint；
一个运行时 EndpointSet 和一个 Endpoint Batch 分别最多包含 1000 个 Endpoint。
在线版本列表没有独立的产品上限，遵循第 3.4 节的响应大小规则。

每个 Publisher Client 默认具有 100 个 Runtime Endpoint 发布条目的软水位。Server
`application.properties` 使用
`nacos.ai.rad.capacity.publication.max-publications-per-client` 配置该水位。准入在一个完整
Registration Batch 执行前读取 Client 当前条目数；当前值低于水位时，整个已校验 Batch
原子放行，即使完成后超过水位。一旦 Client 已达到或超过水位，仍允许对已有
`(namespaceId, agentName, protocol)` Batch 进行等量替换或缩容，但以
`RESOURCE_EXHAUSTED` 原子拒绝新 Batch 或扩容替换，不创建局部 Naming Publication。
删除 Endpoint 条目或 Owner 断开会降低后续准入观察到的计数。

## 9. Binding Profile

Binding 声明其支持的 Profile 和可选能力：

| Profile 或能力 | 必须支持的操作 |
|---|---|
| Consumer Profile | `Search`、`Discover` |
| Publisher Profile | `Register`、`Deregister` |
| Watch 能力 | `Watch` |

符合 RAD 的 Binding 至少实现一个 Profile。Watch 在 RAD 核心层是可选能力。Nacos 将
Server-aware Watch 与基础 RAD 能力分开声明。gRPC Binding 维护单资源 Watch Intent，
通过连接发送 Fingerprint 变化提示；HTTP Binding 在一个请求范围的 Batch Long Poll
中携带调用方当前完整 Watch Set，只返回变化的调用方 Item ID。两种 Binding 都要求
Client 在更新应用状态前执行 Discover。本地周期 Discover 保留为兼容回退，但不表示
Server Watch 能力。

## 10. 错误语义

Binding 将以下抽象类别映射到具体响应模型：

| 类别 | 典型场景 |
|---|---|
| `INVALID_ARGUMENT` | 字段非法、互斥字段冲突、自然键重复、范围非法或 Runtime Version 不在范围内 |
| `NOT_FOUND` | Discover 目标不存在、不可见、禁用或未上线；已订阅目标之后消失 |
| `PERMISSION_DENIED` | 调用方无权操作目标命名空间 |
| `RESOURCE_EXHAUSTED` | Endpoint 或 Publication 容量已满，或完整响应超过 Binding 限制 |
| `CONFLICT` | 收敛后的 Runtime Contribution 对同一 Endpoint 自然键包含不兼容 Payload |
| `UNSUPPORTED_CAPABILITY` | Binding 不支持请求的操作 |
| `UNAVAILABLE` | Registry 当前无法读取 Naming 状态或应用写入 |

不可见资源与不存在资源都表现为 `NOT_FOUND`，避免可见性侧信道。Filter 无匹配不是
错误，必须使用第 5 节规定的空结果形态。

## 11. 安全规则

Registry 在每个操作前执行命名空间和权限校验。Search、Discover 和 Watch 还要应用
资源可见性。Agent 定义尚不存在时，Register 也不能跳过权限校验。发布者身份不是
调用凭据。

gRPC Binding 对每次 Subscribe 鉴权，并在重建 Connection-owned State 时重新校验。
首版 HTTP Batch Long Poll 每个请求只接受一个生效 Namespace，执行请求级 AI Read
鉴权，不提供逐 Item 的多资源精细化鉴权，因此只返回不透明的变化 Item ID。两种
Binding 中，后续 Discover 都是强制的资源可见性和内容鉴权边界；Hint 不授权读取内容。

Descriptor、URI 和 Metadata 都是不可信输入，不得保存明文凭据。发现结果不得暴露
连接归属、发布者身份、心跳或内部路由信息。Endpoint Metadata 不得使用 Nacos 内部
保留 Key。


HTTP Watch 在初次比较及异步协调时，还使用捕获的非敏感 owner 身份重新检查各投影的读取可见性。
即使共享内容指纹未改变，owner 被拒绝或结果不确定时也仅返回对应的 opaque changed item id，
由后续 Discover 决定错误或业务内容。可见性判断不写入共享投影或指纹，仍可读的用户在指纹相同
时继续等待。这不改变 HTTP 请求级鉴权边界，同时避免权限变化后客户端一直静默保留旧内容。

## 12. Schema 与演进

RAD、Watch binding、Agent 管理和 Agent Artifact 使用同一个公开契约发布版本 `0.5.0`，
配套 Schema 及相互引用必须同步选择该版本。公开 Schema 使用不带版本目录的固定路径，
历史修订保留在 Git 中。需要可复现校验时，必须从同一个固定 Git tag 或 commit 读取整组
Schema。Artifact payload 的 `schemaVersion` 和内部存储版本继续保留各自含义。

规范性领域配套文件是
[RAD 0.5.0 JSON Schema](../../schemas/ai/rad/rad-protocol.schema.json)。
实验性的 Nacos 传输信封由独立的
[RAD Watch Binding 0.5.0 JSON Schema](../../schemas/ai/rad/watch/rad-watch-binding.schema.json)
定义，不扩展不可变的 RAD 根消息集合。两者都使用 JSON Schema Draft 2020-12。普通
对象使用严格属性集合，只有 Metadata Map 和 `nativeDescriptor` 是开放内容。Schema
Default 只是注解，生效值由实现物化。

新增字段、改变 `required`、扩大联合类型或改变枚举都需要新的 RAD 协议版本。领域
校验还要检查 SemVer、Version/Label 互斥、保留 Label、Endpoint 自然键、
Source/Health 条件、范围边界、顺序、Runtime Version 包含关系、Batch 原子性和容量。
JSON Schema 只校验 Version Range 字符串的粗略语法，不能替代领域校验。

## 13. 示例

### 13.1 Discover 请求

```json
{
  "namespaceId": "public",
  "reference": {"agentName": "Order Agent", "label": "latest"},
  "filter": {
    "protocols": ["a2a"],
    "transports": ["JSONRPC"],
    "endpointSources": ["RUNTIME", "DECLARED"],
    "metadataSelector": {"zone": "cn-hangzhou-h"}
  }
}
```

### 13.2 Discover 结果

```json
{
  "namespaceId": "public",
  "agentName": "Order Agent",
  "version": "1.0.6",
  "contentDigest": "sha256:1111111111111111111111111111111111111111111111111111111111111111",
  "callInterfaces": [{
    "protocol": "a2a",
    "protocolVersion": "1.0",
    "descriptorMediaType": "application/json",
    "nativeDescriptor": {"name": "Order Agent", "version": "1.0.6"},
    "endpointSets": [{
      "source": "RUNTIME",
      "sourceRevision": "murmur3-x64-128-v1:0123456789abcdef0123456789abcdef",
      "endpoints": [{
        "uri": "https://10.0.0.8:8443/a2a",
        "transport": "JSONRPC",
        "priority": 0,
        "weight": 1,
        "metadata": {"zone": "cn-hangzhou-h"},
        "healthy": true,
        "bindings": [{
          "runtimeVersion": "1.0.6",
          "versionRange": "[1.0.0,2.0.0)"
        }]
      }]
    }, {
      "source": "DECLARED",
      "sourceRevision": "sha256:1111111111111111111111111111111111111111111111111111111111111111",
      "endpoints": []
    }]
  }]
}
```

### 13.3 Register 请求

```json
{
  "namespaceId": "public",
  "agentName": "Order Agent",
  "runtimeVersion": "1.0.6",
  "versionRange": "[1.0.0,2.0.0)",
  "protocol": "a2a",
  "endpoints": [{
    "uri": "https://10.0.0.8:8443/a2a",
    "transport": "JSONRPC",
    "metadata": {"zone": "cn-hangzhou-h"}
  }]
}
```

### 13.4 Deregister 请求

```json
{
  "namespaceId": "public",
  "agentName": "Order Agent",
  "protocol": "a2a",
  "endpoints": [{
    "uri": "https://10.0.0.8:8443/a2a",
    "transport": "JSONRPC"
  }]
}
```

这是面向应用的 SDK 命令。SDK 从缓存 Batch 中删除该自然键，并发送完整的剩余
Register 请求；剩余 Batch 为空时，Nacos Binding 按 `namespaceId`、`agentName` 和
`protocol` 发送整份 Publication 注销。

### 13.5 AG-UI HTTP/SSE 声明 Endpoint

Console 的 AG-UI 预设使用 `protocol=ag-ui` 和 `transport=HTTP+SSE`。消费者可在
Discover 过滤条件中使用 `{ "protocols": ["ag-ui"], "transports": ["HTTP+SSE"] }`
选择该接口和传输。其 `AgentCallInterface` 定义包含：

```json
{
  "protocol": "ag-ui",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "url": "https://agents.example.com/support/run"
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"],
  "endpointSets": [{
    "source": "DECLARED",
    "endpoints": [{
      "uri": "https://agents.example.com/support/run",
      "transport": "HTTP+SSE"
    }]
  }]
}
```

描述符和 Endpoint 都保留完整的 `/support/run` 路径。完成 Discover 后，AG-UI
客户端可直接使用返回的 URI。`HttpAgent` 准备 `RunAgentInput`，以 HTTP POST JSON
请求体和 `Accept: text/event-stream` 发起调用，并将响应暴露为 AG-UI 事件：

```ts
import { HttpAgent } from "@ag-ui/client";

const endpoint = result.callInterfaces[0]?.endpointSets
  ?.find((set) => set.endpoints.length > 0)
  ?.endpoints[0];
if (!endpoint) {
  throw new Error("No available AG-UI endpoint discovered");
}
const agent = new HttpAgent({ url: endpoint.uri });
agent.subscribe({
  onEvent: ({ event }) => console.log(event.type),
});
await agent.runAgent({ tools: [] });
```

此示例仅覆盖 HTTP/SSE。其他 AG-UI 传输需要各自独立的 protocol 和 transport 映射。

### 13.6 OpenAI-compatible Chat Completions

在 `public` 命名空间中为 Agent `support` 发布 `1.0.0` 版本，使用以下
[控制台绑定](./agent-management-spec.md#54-openai-compatible-chat-completions-console-绑定)。
实测时将示例 URL 替换为自己控制的可信部署地址。

```json
{
  "protocol": "openai-chat-completions",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "url": "https://gateway.example.com/team-a/v1/chat/completions",
    "model": "support-bot",
    "streaming": true
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"],
  "endpointSets": [{
    "source": "DECLARED",
    "endpoints": [{
      "uri": "https://gateway.example.com/team-a/v1/chat/completions",
      "transport": "HTTP"
    }]
  }]
}
```

使用 `filter.protocols=["openai-chat-completions"]` 执行 Discover。
HTTP 绑定使用单数查询参数 `protocol`。可选的 `transport=HTTP` 过滤条件同时匹配
普通和流式响应。调用方通过 `nativeDescriptor.streaming` 判断部署是否支持流式响应。

```http
GET /nacos/v3/client/ai/agents?namespaceId=public&agentName=support&version=1.0.0&protocol=openai-chat-completions
```

以下 Node.js 示例中的 `result` 为响应的 `data`。描述符保留原始 URL。
两次 POST 都按发现顺序选择首个可用的健康端点，使用包含规范化端口和完整路径的 URI。
如果描述符未指定 `model`，调用方可按部署要求设置 `CHAT_MODEL` 环境变量。
示例先发送普通请求，仅当部署明确声明支持流式响应时再发送流式请求。
调用方仅向可信端点发送自管凭据。

```js
const chatInterface = result.callInterfaces.find(item => item.protocol === "openai-chat-completions");
const endpoint = chatInterface?.endpointSets.flatMap(set => set.endpoints)
  .find(item => item.transport === "HTTP" && item.enabled && item.healthy);
if (!endpoint) throw new Error("No available Chat Completions endpoint");

const { model = process.env.CHAT_MODEL, streaming } = chatInterface.nativeDescriptor;
const messages = [{ role: "user", content: "Hello" }];
async function chat(body) {
  const response = await fetch(endpoint.uri, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response;
}

const reply = await chat({ model, messages });
console.log(await reply.json());
if (streaming === true) {
  const response = await chat({ model, messages, stream: true });
  for await (const chunk of response.body.pipeThrough(new TextDecoderStream())) {
    process.stdout.write(chunk);
  }
}
```

### 13.7 ACP Registry 描述符与声明 Endpoint

Console 的 ACP 预设使用 `protocol=agent-client-protocol`。消费者可以在
Discover 过滤条件中使用 `{ "protocols": ["agent-client-protocol"] }` 选择该接口。
纯 stdio 导入的 Registry 条目没有可调用声明 Endpoint：分发元数据保留在
`nativeDescriptor.registry` 内，Discover 返回空的 `DECLARED` set，不会将归档地址或
包地址转换 Endpoint。

```json
{
  "protocol": "agent-client-protocol",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "registry": {
      "id": "acme.research",
      "name": "Acme Research",
      "version": "1.2.3",
      "distribution": {
        "npx": {
          "package": "@acme/research@1.2.3",
          "args": ["acp"]
        }
      }
    }
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"]
}
```

当发布者显式配置远程 ACP 传输时，描述符添加 `remote`，Adapter 从该组合派生恰好一个
声明 Endpoint。`protocolVersion` 是可选的 ACP 线协议版本，与 Registry 条目的 `version`
（Agent 发布版本）相互独立。

```json
{
  "protocol": "agent-client-protocol",
  "protocolVersion": "0.1.0",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "registry": {
      "id": "acme.research",
      "name": "Acme Research",
      "version": "1.2.3",
      "distribution": {
        "npx": {
          "package": "@acme/research@1.2.3",
          "args": ["acp"]
        }
      }
    },
    "remote": {
      "uri": "https://agents.example.com/acp/v1",
      "transport": "HTTP+JSON"
    }
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"],
  "endpointSets": [{
    "source": "DECLARED",
    "endpoints": [{
      "uri": "https://agents.example.com/acp/v1",
      "transport": "HTTP+JSON"
    }]
  }]
}
```

远程配置必须显式填写：`uri` 和 `transport` 需同时提供，不设默认 transport，只有提供的
远程 URI 才成为声明 Endpoint。`distribution` 中的归档 URL 和包名永不成为可调用 Endpoint。
消费者按 protocol 过滤后，可以使用发现到的声明 Endpoint，或基于
`nativeDescriptor.registry` 在本地启动分发：

```ts
const callInterface = result.callInterfaces.find(
  (item) => item.protocol === "agent-client-protocol",
);
if (!callInterface) {
  throw new Error("No ACP Agent Call Interface discovered");
}
const declaredEndpoint = callInterface.endpointSets
  ?.find((set) => set.source === "DECLARED")
  ?.endpoints[0];
if (declaredEndpoint) {
  // 通过显式配置的远程传输连接。
  console.log(declaredEndpoint.uri, declaredEndpoint.transport);
} else {
  // 纯 stdio：基于 Registry 分发信息在本地启动 Agent。
  console.log(callInterface.nativeDescriptor.registry.distribution);
}
```

凭据值和请求头属于客户端配置，不得保存到 Registry 条目、`remote` 或 Endpoint metadata。
参见 [ACP Registry 格式](https://github.com/agentclientprotocol/registry/blob/main/FORMAT.md)和
[ACP 传输](https://agentclientprotocol.com/protocol/transports)。

Java 绑定的统一 Agent/RAD 包、抽象字段基类和具体模型边界遵循
[Agent API 规范 — Java 模型绑定](./agent-api-spec.md#java-模型绑定)。
该组织方式不重命名协议/schema 概念，不改变存储或发现语义。

## 地址模型统一的验收

Runtime 注册/完整替换接受 healthy/enabled；bindings 按 Batch 默认值展开为每 Endpoint 一条；EndpointSet revision 和观测时间由 Nacos 维护。采用上述 Endpoint 生效默认值；RUNTIME 输出 healthy/bindings 必填、三层结构与 Watch 比较语义保持。实施时同步输入 Schema 和 SDK/HTTP/gRPC 校验。

统一模型和 Schema 遵循已确认的地址契约。完整字段政策、样例、16 组验收及已知缺口见 [地址模型测试方案](../../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_TEST_PLAN.md)。测试计划和实际执行证据分别登记。


### Java 请求上下文映射

完整逻辑 Search/Register 请求及 Schema 仍包含 namespaceId。Java 业务模型仅表示其业务字段；
HTTP 参数或 gRPC 信封与业务模型组合后才是完整逻辑请求。Schema 验证须组合这两部分，
保证存在且只有一个生效 namespace，不得因 Java 类删字段而放宽协议约束。

### Agent JSON 模型不依赖序列化注解

Agent 模型不再携带 Jackson inclusion/ignore 注解。可选引用字段由序列化器决定省略或输出 null，两者均表示未提供；发现/Search 仍禁止携带非空的管理专用内容。Endpoint 四个标量始终有生效值：priority=0、weight=1、healthy=true、enabled=true，priority 越小越优先。AgentVersionInfo 的 onlineCnt()（缺省 0）和 latestVersion()（缺省 null）仅为 Java 辅助方法，不新增 JSON 字段。Endpoint 不包含 state；Console 按 enabled=false、healthy=false、其余依次显示 DISABLED、UNHEALTHY、AVAILABLE，不新增指纹分量。

nativeDescriptor 仍是解析后的 JSON 值，不是原始字符串。本次保持现有序列化器政策，包括定义存储时过滤对象 null 成员，不承诺任意协议 JSON 的逐字节保留。发现指纹使用存储读回的 descriptor 和规范化语义字段，不依赖传输 JSON 的字段顺序。

注册保留 disabled contribution，供管理查询读取。发现先排除各 disabled contribution，再聚合健康和 bindings，其他 Publisher 仍可使同一自然键可发现。完整替换可以重新启用贡献；heartbeat 不覆盖 enabled，Naming 运维覆盖保持原优先级。移除 Endpoint.state 和 RuntimeEndpointState。

定义 endpointSourceOrder 必须恰好包含 DECLARED/RUNTIME 各一次，仅表示推荐顺序。Discover/Watch 未传来源 Filter 时按定义顺序返回两个 Set，保留空 Set；Filter 可以单选任一来源，同时选两种时仍使用定义顺序。显式选择 RUNTIME 且无匹配地址时保留空 Set，不补入 DECLARED。

公开 Endpoint metadata 使用 `__nacos.agent.endpoint.protocolVersion__`（非空可打印 ASCII，最多 64 字符）与 `__nacos.agent.endpoint.tenant__`（最多 256 字符，允许显式空串）支持 A2A 兼容。有效值参与 Runtime source revision 与发现指纹。直接复用历史 Nacos 保留键；Endpoint metadata 仅允许这两个兼容保留键，其他控制键仍禁止写入，非法输入直接拒绝。

## Java SDK 初始化交付

原生 Java subscribeAgent 返回 void，当前状态和后续变化统一通过 Listener 交付，详见
[Agent API](../ai/agent-api-spec.md)。复用 Subscribe 指纹比较及 HTTP 首轮长轮询比较覆盖
Discover 到 Watch 的窗口，不改变报文字段或服务端行为。本地通知序号必须防止新状态交付后
再补发过期初始化结果。

### Java SDK Watch 生命周期

Wire 终止（包含迁移拒绝 50105）仅结束远程绑定，不结束已接受的 Java SDK 订阅。
SDK 保留订阅及确认数据，在正常鉴权和配额下持续重试。只有合法 Discover 确认目标不存在
产生 SDK UNAVAILABLE，其他错误内部处理。旧 A2A 保留完整 Card 回调与默认推空保护，
不增加生命周期回调。
