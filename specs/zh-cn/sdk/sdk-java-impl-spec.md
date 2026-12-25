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

# Nacos Java SDK 实现规范

本文档定义 Java SDK 如何实现共享的 [SDK 规范](./sdk-spec.md)，覆盖 Java
Client SDK 和 Java Maintainer SDK。

Java SDK 的 JSON 序列化兼容模型由
[Java SDK JSON 适配规范](./sdk-java-json-adapter-spec.md)定义。

## 1. 范围

Java SDK 当前包含两类公开能力：

- Java Client SDK，主要由 `nacos-client` artifact 和 `api` 模块中的公开
  interface 提供。
- Java Maintainer SDK，由 `nacos-maintainer-client` artifact 和
  `maintainer-client` 模块中的公开 interface 提供。

Java Client SDK 是现有运行时应用行为的基准。它的连接、server list、能力协商、
本地缓存和 redo 行为由[客户端运行时规范](../client/README.md)定义。Java Maintainer SDK
是管理、UI、网关和运维场景的推荐 Java 接入方式。

当公开 SDK interface、factory、模型、监听行为、生命周期行为或异常映射发生
变化时，必须按照[Java SDK 集成测试规范](../testing/java-sdk-integration-test-spec.md)
使用场景化 IT 验证 Java SDK 行为。

## 2. Java Client SDK Factory 和生命周期

| Interface | Factory | 生命周期关闭方法 |
| --- | --- | --- |
| `ConfigService` | `NacosFactory.createConfigService(...)` | `shutDown()` |
| `NamingService` | `NacosFactory.createNamingService(...)` | `shutDown()` |
| `AiService` | `AiFactory.createAiService(Properties)` | `shutdown()` |
| `LockService` | `NacosLockFactory.createLockService(Properties)` 或 `NacosFactory.createLockService(Properties)` | `shutdown()` |
| `NamingMaintainService` | `NacosFactory.createMaintainService(...)` | `shutDown()` |

`NamingMaintainService` 在 3.3.0 后已废弃。新的管理类接入应使用
`nacos-maintainer-client`。

一个 Java Client SDK 实例绑定一个命名空间。需要访问多个命名空间的应用应创建多个
Client SDK 实例，并在不再使用时关闭实例。公开运行时接口不暴露 namespace 参数，
实现使用构造时绑定的 namespace。该规则不适用于 Maintainer SDK：其 Agent 管理接口
不绑定 namespace，可显式传入 namespace，并提供使用 `public` 的默认 namespace 重载。
Agent 管理 Request 和 Command 对象不包含 namespace；显式方法参数是自定义 namespace
的唯一来源。

## 3. Java Client SDK 配置模型

Java Client SDK 配置由 `NacosClientProperties` 表达。

默认配置查找顺序为：

```text
Properties -> JVM system properties -> environment variables -> defaults
```

第一个查找来源可通过 `nacos.env.first` 或 `NACOS_ENV_FIRST` 调整。

常见配置项包括：

| 配置项 | 范围 | 含义 |
| --- | --- | --- |
| `serverAddr` | 通用 | Nacos Server 地址列表。 |
| `contextPath` | 通用 | 服务端 context path，默认 `nacos`。 |
| `endpoint` 及 endpoint 相关配置 | 通用 | 动态服务端地址接入点。 |
| `namespace` | 通用 | 当前 SDK 实例绑定的命名空间 id。 |
| `username`, `password` | 通用 | 开启鉴权时的登录凭据。 |
| `accessKey`, `secretKey`, `ramRoleName`, `signatureRegionId` | 通用 | RAM 风格鉴权参数。 |
| `configRequestTimeout` | config | Config RPC 请求超时覆盖值。 |
| `namingRequestTimeout` | naming | Naming RPC 请求超时覆盖值。 |
| `nacos.server.grpc.port.offset` | 连接 | Java 客户端使用的 gRPC 端口偏移。 |

已废弃的历史配置项应继续兼容，但新增代码不应依赖这些配置引入新行为。

## 4. Java Client SDK 扩展点

Java Client SDK 扩展点运行在应用进程内。它们从客户端 classpath 加载，或通过 SDK API
注册，并随所属 SDK 实例关闭。它们不受服务端插件 Admin API 控制。

| 扩展点 | SPI 或 API | 契约 |
| --- | --- | --- |
| 寻址 | `ServerListProvider` | 选择和刷新 HTTP 与 gRPC client 使用的 server list。内置实现支持固定 `serverAddr` 和动态 `endpoint` 模式。 |
| 鉴权 | `AbstractClientAuthService` / `ClientAuthService` | 为 `RequestResource` 生成 access token、RAM 签名或 OIDC bearer token 等请求身份材料。 |
| 配置 filter | `IConfigFilter` 和 `ConfigService#addConfigFilter` | 按稳定顺序拦截配置发布请求和查询响应。 |
| 配置加密 | `ConfigEncryptionFilter` 加 `EncryptionPluginService` | 当算法插件存在时，在发布前加密 `cipher-{algorithm}-` 配置，并在查询后解密匹配配置。 |

配置 filter 按 `IConfigFilter#getOrder()` 升序执行；order 相同时保持注册顺序。
filter 名称决定链成员身份：注册同名 filter 时，链中保留首次注册的实例，新实例被忽略。
`ConfigService#addConfigFilter` 在忽略重复实例前仍会调用 `IConfigFilter#init`，因此初始化
副作用保持不变，只跳过链成员添加。

客户端扩展不得重新定义 Nacos 资源身份，也不得扩大 Client SDK 的能力面。扩展如果需要管理
访问，应使用 Maintainer SDK 或 Admin API，而不是向运行时客户端增加高权限操作。

寻址扩展必须返回 Java HTTP 和 gRPC client 可解析的地址，并在动态发现变化时发布 server
list change 事件。鉴权扩展必须使用 `RequestResource` 进行资源感知签名，而不是自行解析
传输 payload。配置 filter 必须保持请求和响应字段语义；当必需的加密插件缺失时，应显式
失败。

### 4.1 内置客户端鉴权服务

Java 客户端当前通过 SPI 注册以下 `AbstractClientAuthService` 实现：

| 实现 | 身份材料 | 契约 |
| --- | --- | --- |
| `NacosClientAuthServiceImpl` | `username`、`password` 和 `accessToken`。 | 与默认 Nacos 鉴权插件的登录 API 集成，并在 token 过期前刷新。 |
| `RamClientAuthServiceImpl` | `accessKey`、`secretKey`、`ramRoleName`、`signatureRegionId`。 | 按 [RAM 鉴权插件规范](../auth/ram-auth-plugin-spec.md)通过 `RequestResource` 生成资源感知的 RAM 风格签名。 |
| `OidcClientAuthServiceImpl` | OIDC client credentials 和 bearer token。 | 按 [OIDC 鉴权插件规范](../auth/oidc-auth-plugin-spec.md)在配置了 OIDC 属性时使用 OAuth2 client credentials flow。 |

Java 客户端会合并所有已加载客户端鉴权服务的 identity 输出。未配置的实现应返回空 identity
context，而不是修改请求 payload 或让无关 SDK 调用失败。默认 Nacos 鉴权插件只拥有 Nacos
用户名/密码和 token 流程；[RAM](../auth/ram-auth-plugin-spec.md) 和
[OIDC](../auth/oidc-auth-plugin-spec.md) 是客户端鉴权扩展，只有在当前服务端鉴权插件或部署侧
身份校验器接受对应身份材料时才会生效。

## 5. Java Client SDK Interface

### 5.1 ConfigService

| 能力 | 方法 | 契约 |
| --- | --- | --- |
| 查询配置 | `getConfig`, `getConfigWithResult` | 按 `dataId` 和 `group` 查询单个已知配置；`getConfigWithResult` 额外返回 md5，用于 CAS。 |
| 查询并监听 | `getConfigAndSignListener` | 查询当前配置，并注册同一个 listener 接收后续变更。 |
| 监听 | `addListener`, `removeListener` | 添加或移除监听器。回调应优先使用 listener 提供的 executor。 |
| 发布 | `publishConfig`, `publishConfigCas` | 用于创建或更新配置的兼容写入面。CAS 发布必须比较上一次 md5。 |
| 删除 | `removeConfig` | 用于删除配置的兼容写入面。用户文档定义删除不存在的配置也视为成功。 |
| Filter | `addConfigFilter` | 添加客户端侧配置 filter。同名 filter 以首次注册为准；后续同名注册仍会初始化，但不会加入链。 |
| 模糊订阅 | `fuzzyWatch`, `fuzzyWatchWithGroupKeys`, `cancelFuzzyWatch` | 按 group 或 dataId pattern 订阅配置 key，接收 key 变更事件。 |
| 状态/生命周期 | `getServerStatus`, `shutDown` | 查询状态并释放资源。 |

配置标识遵循用户文档中对 `dataId`、`group` 和配置内容大小的约束。新的大范围
配置管理 API 应加入 Maintainer SDK，而不是扩展 `ConfigService`。

### 5.2 NamingService

| 能力 | 方法 | 契约 |
| --- | --- | --- |
| 注册 | `registerInstance`, `batchRegisterInstance` | 在 service 和 group 下注册一个或多个实例。 |
| 注销 | `deregisterInstance`, `batchDeregisterInstance` | 移除一个或多个实例。 |
| 查询实例 | `getAllInstances`, `selectInstances`, `selectOneHealthyInstance` | 按 cluster、health、subscribe 等选项查询缓存或远端服务信息。 |
| 订阅 | `subscribe`, `unsubscribe` | 接收服务实例变化事件。取消订阅需要使用同一个 listener 实例。 |
| 模糊订阅 | `fuzzyWatch`, `fuzzyWatchWithServiceKeys`, `cancelFuzzyWatch` | 按 group 或 service pattern 订阅服务 key，接收服务级事件。 |
| 列举服务 | `getServicesOfServer` | 兼容性大范围查询面。新的大范围列举应使用 Maintainer SDK。 |
| 本地状态 | `getSubscribeServices`, `getServerStatus`, `shutDown` | 查询已订阅服务、状态并释放资源。 |
| gRPC 连接状态 | `isGrpcConnected` | 仅读取本地 RPC 客户端状态，处于 `RUNNING` 时返回 `true`，不受 HTTP 探活结果影响。 |

`getServicesOfServer` 的 selector overload 已废弃，仅作为兼容面保留。

同一服务和分组内，Naming 批量注销按集群、IP 和端口匹配实例。集群为空或省略时使用
`DEFAULT`。

### 5.3 AiService 资源子接口

根接口还提供 default `getAgentDiscoveryCapability() throws NacosException`，返回已有
`AbilityStatus`，默认 `UNKNOWN`。无需先调用 `agent()`，既有第三方实现及其旧字节码继续
兼容。官方实现复用 Agent 有效传输的协商和 HTTP 缓存，不通过有选路副作用的 `useRad()`
查询。三态、探测异常、关闭和目标边界以 [Agent API 规范](../ai/agent-api-spec.md#21-java-sdk-契约)
为准；该结果不等同于业务成功或迁移就绪。

`AiService` 提供 namespace-bound 的 `mcp()`、`agent()`、`skill()`、`agentSpec()` 和
`prompt()`。getter 返回复用的子服务，与 facade 共享连接、缓存、监听及 `shutdown()` 生命周期。

```text
AiService extends McpService, A2aService, SkillService, AgentSpecService, PromptService
AgentService extends A2aService, AgentDiscoveryService
```

已发布的扁平方法保留并标记 Deprecated，核心方法通过对应 getter 委托。便利 default 重载
继续调用本对象核心 override。新增 getter 的 default 报告不支持，第三方旧实现无需实现新 getter
即可保持原调用；官方实现覆盖所有 getter。MCP createDraft default 保留 false 分派到旧四参
方法、未实现 true 时受控拒绝的行为；官方五参方法是到 mcp() 的纯桥接。

3.3 尚未发布的新 Agent 资源操作只通过 `agent()` 使用。`AgentService.publishAgent` 返回
`AgentVersionDetail`，保留兼容 default；官方实现仍复制请求、注入 SDK namespace，并按
`autoSubmit` 创建 draft 或普通 submit，不修改输入对象。参见 [Agent API 规范](../ai/agent-api-spec.md)。
旧 A2A 方法始终保留现有 gRPC 路径，不因本次接口拆分切换为 RAD。

`AgentTransportMode` 是 API 模块中的 Java 8 兼容枚举，公开 `GRPC`、`HTTP`、`AUTO`，并可通过
`getValue()` 写入 `nacosAiTransportMode`。模式在 `AiService` 创建时冻结；非法值在 Factory
创建阶段失败。Transport 生命周期、AUTO 探测与操作 fallback 的具体规则由
[Agent API 规范](../ai/agent-api-spec.md)定义。

资源键 `nacosAiMcpTransportMode`、`nacosAiAgentTransportMode`、`nacosAiSkillTransportMode`、
`nacosAiAgentSpecTransportMode`、`nacosAiPromptTransportMode` 继承 `nacosAiTransportMode`
（默认 grpc）。创建生命周期对象前验证全部显式值，包括最终走 HTTP 的 Skill/AgentSpec 和已被
全部覆盖的全局值；构造后冻结。Skill/AgentSpec 注入原 HTTP proxy；Prompt 查询与轮询使用同一
薄路由，AUTO 按连接状态选路，不新增能力位。Agent 配置仅控制新 RAD，旧 A2A 固定原 gRPC。

MCP、Agent、Prompt 分别记录 AUTO 的使用和 HTTP 成功。任一有效 GRPC 或旧 A2A 需求阻止暂停
共享重连；仅所有已使用 AUTO 资源 HTTP 成功、初始失败达既有阈值时可暂停。未使用资源首次调用
恢复完整初始探测预算，不改变已稳定资源；曾连接后的 UNHEALTHY 恢复不变。安全读回退必须有
CLIENT_DISCONNECT、UN_REGISTER 或通用 transport 异常中的 gRPC UNAVAILABLE 证据；不能仅凭
同时断连覆盖业务、授权、容量或未找到错误。写入结果不明和既有 publication owner 不跨 transport 重放。

原能力检查的断连 runtime exception 保留公开类型、错误码和文案，仅补充 CLIENT_DISCONNECT cause 供安全读路由识别。

`AgentDiscoveryService` 提供以下 namespace-bound 方法：

| 能力 | 方法 | 契约 |
| --- | --- | --- |
| Search | `searchAgents` | 接受 `AgentSearchRequest`，返回 `Page<AgentSummary>`。 |
| Discover | `discoverAgent` 重载 | 接受 `AgentReference` 和可选 `AgentDiscoveryFilter`，返回一个完整 `AgentDiscoveryResult`。 |
| Watch | `subscribeAgent` 重载 | 接受 Reference、可选 Filter 和 Listener，返回 void；初始状态和后续完整替换结果统一由 Listener 交付。 |
| 取消 Watch | `unsubscribeAgent` 重载 | 按相同 Reference、Filter 和 Listener identity 移除 Watch。 |
| 注册 Endpoint | `registerAgentEndpoints` | 注册一个 `AgentEndpointRegistrationBatch`，并保留为 redo 意图。 |
| 注销 Endpoint | `deregisterAgentEndpoints` | 注销该 SDK Publisher 拥有的一个 `agentName, protocol, List<Endpoint>`。 |

RAD 是 3.3.0 新增接口，其 Subscribe 方法返回 void；既有 AiService 与旧 A2A 兼容性继续保留。
`NacosAgentDiscoveryEvent` 增加 Event Type 与 Unavailable Error Getter，现有 Result
构造器继续创建 `SNAPSHOT`。官方实现可以通过 Factory 或附加构造器创建 `UNAVAILABLE`，
但不能改变 Listener 方法签名。

实现分层为：

```text
AgentDiscoveryService Feature Facade
  -> AgentWatchManager（身份、准入、查询与恢复编排）
       + AgentWatchSubscription（最新状态、激活与恢复进度）
       + AgentWatchListenerDispatcher（Listener 交付与补发）
       -> AgentWatchTransport（gRPC Hint / HTTP Long Poll / Discover Polling）
            -> 变化信号回到 Manager，触发 AgentClientProxy Discover
```

Transport Code 只拥有观察生命周期和变化信号，不复制 Feature Cache 或 Listener State。
Canonicalization 与 Fingerprinting 位于 Client/Server 共用的 Java 8 兼容 Agent Utility。
Listener Callback 在 Connection/HTTP I/O 外执行；有 Listener Executor 时优先使用，否则
使用有界共享 Executor，并隔离异常。该 Agent-only 分层不改变 Prompt、Skill、MCP、
AgentSpec 或旧 A2A 的 Transport Ownership。

Agent/RAD 具体模型与抽象基类组织遵循
[Agent API Java 模型绑定](../ai/agent-api-spec.md#java-模型绑定)。
SDK 签名使用具体业务模型或参数；namespace 由实例提供。

Search 和完整注册分别使用根包 `AgentSearchRequest`、`AgentEndpointRegistrationBatch`，
只包含业务字段，不含 namespace 字段或访问器。局部注销使用
`deregisterAgentEndpoints(String agentName, String protocol, List<Endpoint> endpoints)`，
不再定义注销 Java Request/Batch。SDK 对调用方内容做防御性复制，从实例取得 namespace，
通过 HTTP 参数或 RPC 信封显式传入查询/注册服务；PublicationKey 和 redo 数据独立保留 namespace。
局部注销仍计算剩余完整 Batch，非空则重新注册，为空则整份注销，不修改调用方对象或集合。
HTTP 参数、鉴权、完整替换和错误语义保持不变；Search/Register 的 RPC namespace 位于信封，
不再嵌套于业务请求。3.3 BETA Java 类型不保留兼容包装，历史 A2A 公开契约保持不变。
[客户端本地缓存与 Redo 规范](../client/client-local-cache-redo-spec.md)和
[运行时推送与重连规范](../client/runtime-push-reconnect-spec.md)。

继承的 `A2aService` 继续作为兼容 Facade。新的 Agent 应用使用
`AgentDiscoveryService`；现有 AgentCard 调用继续通过 A2A 兼容 Adapter 工作。

旧 A2A Endpoint redo 按 namespace-bound SDK 内的 `(agentName, exactVersion)` 区分意图，
并保存 Endpoint Payload 的防御性快照。旧 AgentCard 订阅必须同时正确处理 exact Version、latest
指针变化和取消后以已有 Cache 重新订阅；`shutdown()` 必须停止其轮询任务。Endpoint 可以先于
Agent 定义发布，且不得隐式创建定义。

资源语义由 [AI Registry 规范](../ai/ai-registry-spec.md)、
[Agent API 规范](../ai/agent-api-spec.md)、[RAD 协议规范](../ai/rad-protocol-spec.md)
以及各 AI 资源类型规范定义。当前已经实现的兼容方法包括：

| 能力 | 方法 | 契约 |
| --- | --- | --- |
| MCP 查询 | `getMcpServer` | 按名称和可选版本查询 MCP Server 详情。 |
| MCP 发布 | `releaseMcpServer` | 创建 MCP Server 或发布新版本。现有 Overload 保持 Direct-online；`createDraft=true` 只创建生命周期 Draft。 |
| MCP endpoint | `registerMcpServerEndpoint`, `deregisterMcpServerEndpoint` | 注册或移除当前客户端拥有的 endpoint。 |
| MCP 订阅 | `subscribeMcpServer`, `unsubscribeMcpServer` | 订阅 MCP 详情变化。 |
| A2A AgentCard 查询 | `getAgentCard` | 按名称、可选版本和 registration type 查询 AgentCard。 |
| A2A AgentCard 发布 | `releaseAgentCard` | 创建 AgentCard 或发布新版本；`setAsLatest` 只影响新版本。 |
| A2A endpoint | `registerAgentEndpoint`, `deregisterAgentEndpoint` | 注册或移除当前客户端拥有的 endpoint。批量注册会替换当前客户端此前为该 Agent 注册的 endpoints。 |
| A2A 订阅 | `subscribeAgentCard`, `unsubscribeAgentCard` | 订阅 AgentCard 变化。 |
| Skill | `downloadSkillZip`, `downloadSkillZipByVersion`, `downloadSkillZipByLabel` | 按 latest、版本或标签下载 Skill zip 字节。`subscribeSkill` 的首次 `NacosSkillEvent` 在服务端提供这些信息时应包含 ZIP 字节、发布内容 md5 和实际解析版本。 |
| AgentSpec | `loadAgentSpec`, `subscribeAgentSpec`, `unsubscribeAgentSpec` | 加载组装后的 AgentSpec，并订阅其变化。 |
| Prompt | `getPrompt`, `getPromptByVersion`, `getPromptByLabel`, `subscribePrompt`, `unsubscribePrompt` | 按 key、版本或标签查询和订阅 Prompt。 |

当前 Java 实现在 interface 背后可以混合使用 gRPC、HTTP 和 config 组装。公开
interface 契约应独立于具体传输方式保持稳定。

MCP 与 Agent 的协议无关操作使用同一个 `grpc`、`http` 或 `auto` Transport 配置。MCP Read
只有在选中的 gRPC 出现 Connection-class Failure 时才能 Fallback。持久 Release 一旦发送就不得
跨 Transport。Runtime Endpoint Publication 选择 Sticky Owner Transport，并在替换、注销、
Heartbeat 和 Redo 中保持该 Owner。MCP 轮询 Cache 依赖协议无关 Query Router，不再直接依赖
gRPC Client。

HTTP 实现为每个 `NacosAiService` 维护一个稳定 Client Id 和一个共享 Publication Coordinator。
Agent 与 MCP Publication Manager 作为独立 Desired-state Participant。Coordinator 只发送一个
Heartbeat；收到 `HTTP_CLIENT_NOT_FOUND` 后，必须先标记所有 Participant，再逐个重放。该顺序
避免一个领域先重建共享 Client 后掩盖另一个领域已经丢失的 Publication。

### 5.4 LockService

`LockService` 是实验性运行时原语，其领域语义由[分布式锁规范](../lock/lock-spec.md)定义。

| 能力 | 方法 | 契约 |
| --- | --- | --- |
| 用户加锁 | `lock` | 通过 `LockInstance#lock` 获取锁。 |
| 用户解锁 | `unLock` | 通过 `LockInstance#unLock` 释放锁。 |
| 远程加锁 | `remoteTryLock` | 发送 gRPC lock operation 请求。 |
| 远程解锁 | `remoteReleaseLock` | 发送 gRPC unlock operation 请求。 |
| 生命周期 | `shutdown` | 释放客户端资源。 |

## 6. Java Maintainer SDK Factory 和生命周期

| Interface | Factory | 生命周期关闭方法 |
| --- | --- | --- |
| `ConfigMaintainerService` | `NacosMaintainerFactory.createConfigMaintainerService(...)` 或 `ConfigMaintainerFactory.createConfigMaintainerService(...)` | `close()` |
| `NamingMaintainerService` | `NamingMaintainerFactory.createNamingMaintainerService(...)` | `close()` |
| `AiMaintainerService` | `AiMaintainerFactory.createAiMaintainerService(...)` | 当前 interface 未暴露 |

Maintainer service 在适用场景下继承 `CoreMaintainerService`。它们属于高权限
客户端，应使用管理类凭据进行配置。

## 7. Java Maintainer SDK Interface

### 7.1 CoreMaintainerService

`CoreMaintainerService` 暴露服务端和集群维护能力：

- 服务端状态、liveness、readiness、ID 生成器状态和 loader metrics；
- 日志级别更新；
- 集群节点列表和 lookup mode 更新；
- 当前客户端连接查看和客户端 reload 操作；
- 命名空间列表、查询、创建、更新、删除和存在性检查；
- 面向管理场景的 raft operation 转发。

这些 API 本质上属于管理能力，不应复制到 Client SDK。

### 7.2 ConfigMaintainerService

`ConfigMaintainerService` 包含：

- 配置获取、发布、删除和按 namespace 限定的批量删除；
- 按 namespace、dataId、group、type、tag、app 等条件进行配置列表和搜索；
- clone、import/export 等管理模型；
- 通过 `BetaConfigMaintainerService` 提供 beta 和灰度发布能力；
- 通过 `ConfigHistoryMaintainerService` 提供历史查询和回滚相关访问；
- 通过 `ConfigOpsMaintainerService` 提供 dump、listener、log 和操作端点；
- 配置描述、标签等元数据更新。

管理类写入和大范围查询应加入这里，而不是继续扩展 `ConfigService`。
按存储 ID 批量删除必须显式传入或默认出 namespace；未传 namespace 的便捷方法只表示默认
namespace，不表示跨 namespace 全局删除。
按存储 ID 克隆必须显式传入或默认出源 namespace 和目标 namespace。旧的单 namespace 克隆方法只表示
同 namespace 克隆，不表示按 ID 跨 namespace 读取源配置。
Maintainer SDK 中暴露存储 ID 选择器的方法，例如批量删除中的 `ids`，属于兼容方法并待移除。
新的 maintainer 契约应按 `namespaceId`、`groupName`、`dataId`，或这些身份元组的显式列表选择配置。

若增加 `changeMessage` 重载，普通和 CAS 发布 API 对插入和更新采用相同处理，保留已有
重载兼容性，不扩展 Beta、灰度、回滚和删除能力。SDK 不通过先查询来猜测创建或更新。
输入校验和可选历史详情说明遵循
[Config 持久化与历史规范](../config/config-persistence-history-spec.md)。
512 码点限制的本地超长校验映射为 `NacosException.INVALID_PARAM`。
数据源不支持说明时保留原发布结果；真实发布错误保持原异常映射。
该重载用于独立控制台转发；已有发布签名及共享 HTTP 客户端的响应读取行为保持不变。
此处定义目标合同；新增公开方法前须审阅签名，并更新 SDK IT、场景及覆盖登记。

原生 CAS 正式发布桥接增加以下 `@Since("3.3.0")` 十一参数完整元数据重载；既有九参数及
十参数方法保持不带 CAS 的普通创建或更新发布：

```java
boolean publishConfig(String dataId, String groupName, String namespaceId,
    String content, String appName, String srcUser, String configTags, String desc,
    String type, String changeMessage, String casMd5)
    throws NacosException;
```

官方实现复用既有发布实现，以已有 HTTP 请求头传递非空白 `casMd5`，不先查询再写入。
无 CAS 时保留普通创建或更新语义。独立控制台仅在 CAS 非空白时选择新重载，保留完整
元数据及可选 `changeMessage`；普通发布沿用既有重载路径。Beta 方法及请求形态不变。
接口兼容默认实现将无 CAS 调用委托给既有说明重载；不支持的 CAS 调用以
`SERVER_NOT_IMPLEMENTED` 拒绝，不得静默丢弃条件。CAS 错误保留既有
`RESOURCE_CONFLICT` detail code 及异常映射。共享 HTTP 响应处理不变。

### 7.3 NamingMaintainerService

`NamingMaintainerService` 包含：

- 服务创建、更新、删除、详情查询和列表查询；
- 实例注册、注销、更新、列表和元数据维护；
- 通过 `NamingClientMaintainerService` 提供订阅者和客户端查询；
- 注册中心 metrics 和日志级别操作；
- 持久化实例健康状态更新；
- 健康检查器列表和集群元数据更新。

运行时实例注册仍可保留在 `NamingService` 中，但服务管理、大范围列表、订阅者
查看和健康检查维护属于 Maintainer SDK。

### 7.4 AiMaintainerService

`AiMaintainerService` 暴露类型化 delegate：

- `mcp()`：MCP Server 兼容操作和类型化 Version 生命周期管理；
- `a2a()`：AgentCard 注册、查询、更新、删除、版本、搜索和列表；
- `prompt()`：Prompt 管理；
- `skill()`：Skill 管理；
- `agentSpec()`：AgentSpec 管理；
- `pipeline()`：Pipeline 管理。

当 `skillCard` 非空白时，Java Maintainer SDK 使用 `multipart/form-data` 发送 Skill
的 `createDraft` 和 `updateDraft` 请求，所有草稿参数均作为 UTF-8 文本字段写入请求体。
直接调用 SDK 和通过远程 Console 调用时，编码均由 SDK 内部选择。未提供 `skillCard`
或其值为空白时（包括仅基于已有版本创建草稿），沿用 URL 编码。ZIP 上传和其他操作
保持原有编码方式。

Agent 管理委托为 `agent()`，返回 `AgentMaintainerService`，并与 Agent Admin HTTP
API 一一映射。实例不绑定 namespace；各操作提供显式 namespace 形式，以及使用默认
namespace `public` 的便利重载。Agent Request 和 Command 对象不包含 `namespaceId`；
显式重载将其作为独立方法参数。Agent 定义统一通过 `createDraft` 创建：首个 draft
在 metadata 不存在时创建 Agent，后续 draft 复用已有 metadata。`a2a()` 在兼容窗口内
继续保留。

MCP 管理委托为 `mcp()`，返回 `McpMaintainerService`。历史方法保持二进制兼容；旧 Detail 和
Direct-online Create/Update 方法自 3.3.0 起废弃，计划在 4.0.0 删除，其 Javadoc 指向精确
Version 读取和类型化 Draft-Submit-Publish 流程。历史跨 Resource List/Search，以及 Published
Version 或完整 Resource Delete 在提供语义等价的类型化替代前暂不废弃。新增类型化 Version 管理
方法与 MCP Admin Form/Query Route 一一映射：Version 列表/详情、Draft 创建/更新/删除、Submit、
Publish、Force-publish、Redraft、Online、Offline 和 Label 替换。
Draft 创建/更新通过 `createMcpServer(McpServerDraftRequest)` 和
`updateMcpServer(McpServerDraftRequest)` 重载复用既有方法名；其余方法使用面向用户的 Version
和操作名称，不暴露内部 Lifecycle 托管机制。
显式方法独立接收 `namespaceId`，便利重载使用默认 Namespace。`McpServerDraftRequest`、
`McpServerVersionCommand` 和 `McpServerLabelsUpdateRequest` 不新增顶层 Namespace、
兼容 `mcpId` 选择器，也不暴露 JSON Library 类型。复用 `McpServerBasicInfo` 内容内的历史
身份字段不参与 Lifecycle Target 解析。

运行时 AI 注册和订阅可以继续保留在 `AiService`；大范围 AI 资源管理属于
`AiMaintainerService`。

## 8. Java 兼容规则

- `api`、`client` 和 `plugin` 模块保持 Java 8 兼容，除非模块策略发生变化。
- Java SDK 的 JSON 序列化与反序列化必须通过
  [Java SDK JSON 适配规范](./sdk-java-json-adapter-spec.md)定义的中立 JSON
  adapter 模型。新的公开 SDK API 不得暴露具体 Jackson core/databind 类型。
- 服务端和 maintainer 模块遵循仓库 Java 版本策略。
- Client SDK 和 Maintainer SDK 的 service interface（`XxxService`）新增 API 方法
  时，必须添加 `@Since`，声明该方法起始支持的 Nacos 版本号。
- 已废弃的 Client SDK 方法应尽量保持二进制兼容，但新的设计应引导调用方使用
  Maintainer SDK。
- 公开模型变更应尽量保持源码和二进制兼容，尤其是 HTTP 和 gRPC API 共享的对象。

## 9. 文档参考

- Java Client SDK 用户文档：Nacos 文档项目中的
  `src/content/docs/next/zh-cn/manual/user/java-sdk`。
- Java Maintainer SDK 用户文档：Nacos 文档项目中的
  `src/content/docs/next/zh-cn/manual/admin/maintainer-sdk.md`。

## Agent 快照转换

API 模块在 `com.alibaba.nacos.api.ai.converter` 提供 `AgentConverter<T>` 和
`AgentConverters.a2a()`，AgentService 的 default a2aConverter() 为便捷入口。
内部实现使用中立 JSON facade 和既有 A2A 工具，不引入对 client 模块或第三方协议 SDK 的依赖。
两入口遵循 [Agent API 转换契约](../ai/agent-api-spec.md#公共发现快照转换器)，包含输入输出隔离、
用户显式调用和统一 IllegalArgumentException。新增 AgentService API 不增加开发稿旧字节码
兼容 fixture。

### 原生 Agent Watch 初始交付

两个 Java subscribeAgent 重载返回 void；初始交付遵循 [Agent API](../ai/agent-api-spec.md)。
Manager 对当前状态及后续变化复用同一逐 Listener 分发器和通知序号，加入已有 Watch 的新 Listener
也获得当前状态。旧 A2A 保留返回值，HTTP/gRPC 报文不变。

### 已接受 Agent Watch 的恢复

已接受订阅仅由显式取消或服务关闭结束。合法 Discover 确认目标缺失才产生 UNAVAILABLE；
空／不健康端点仍是快照，传输、鉴权、容量、迁移错误只内部处理。远程绑定重建失败时，
成功 Discover 得到的新数据仍可以交付。后台任务提交被拒绝时保留待办，由独立入口继续
提交。HTTP 增长限额恢复遵循 Agent API spec 的成功／等待
集合规则，不修改 HTTP/gRPC Wire Schema。

等待订阅的 Discover 执行期间合并重复恢复请求。Active 刷新的结果及异常只对发起时的
激活身份有效；旧绑定下的迟到查询不能覆盖重建后的数据，也不能重新引入旧恢复任务。

### Agent Watch 实现职责

`AgentWatchManager` 组合订阅状态与 Listener 交付组件：Manager 负责规范化身份、准入、
Discover、绑定恢复和取消；`AgentWatchSubscription` 保存一个 Watch 的最新状态、
激活屏障和恢复进度；`AgentWatchListenerDispatcher` 负责逐 Listener 交付、补发检查、
有界默认回调池和回调诊断。状态对象与交付组件共享 Manager 的同一把状态锁；
读取最新状态、更新交付序号、取消和检查任务代次仍在该锁下完成。用户代码及远端
Discover 不在该锁内执行。拆分不新增状态副本、线程池或公共接口。

三种观察方式共享这一状态与交付路径：gRPC Watch 接收服务端 Hint；HTTP Watch
以批量长轮询获取变化；Discover Polling 在缺少可用 Watch 通道时定时触发权威查询。
Polling 不调用 HTTP Watch，也不决定 Discover 使用 HTTP 还是 gRPC；查询路由仍遵循
SDK Transport 配置。HTTP 长轮询与定时 Discover 不是同一种协议绑定。

### Agent Listener 最新状态交付

Manager 仅保存每个规范化 Watch 的最新状态与序号，逐 Listener 记录已处理序号和单次
在途状态。使用已有后台定时资源，每秒检查一次已注册 Listener 的交付差异；检查任务提交
被拒绝时复用后台任务提交恢复机制。检查只做本地对账与异步提交，不发起 Discover，
不执行 getExecutor 或 onEvent。首次状态、缺失与恢复都走相同路径；中间状态允许合并。
SDK／用户 Executor 拒绝和 getExecutor 异常释放在途标记并保留差异；已开始的 onEvent
即使抛错也记为一次已处理尝试，避免自动重复副作用。任务身份隔离迟到的提交失败和取消。
排队 Runnable 不捕获历史快照；真正调用时才复制最新结果。取消立即移除 Listener 记录，
最后取消／关闭停止本地检查，旧任务不能再交付。

异常日志按有限类别限频，包含 Watch／Listener 标识、操作阶段、错误码、失败次数、
重试间隔与可定位堆栈；后台恢复和回调提交恢复记录摘要。检查同时观察慢回调／排队时长，
不打印完整 Card 或鉴权数据。用户回调与 Discover／连接线程隔离，内存不随变化次数增长。

### Discover 通知来源透传

Watch 通知触发的查询及同一刷新重试，通过 HTTP Header 或 gRPC Request Header
携带 `X-Nacos-Agent-Discovery-Trigger: watch-notify`。初始化、握手补查和轮询回退
不标记；合并、并发、恢复及兼容边界见 [Agent API 规范](../ai/agent-api-spec.md)。

### Agent 请求构造

API 模块提供无连接的 `AgentRequestBuilder`；通用和 A2A 链遵循
[Agent API Builder 契约](../ai/agent-api-spec.md)。转换内核由现有 SDK、服务端 A2A facade
与迁移复用，兼容投影保留原行为。Java SDK IT 覆盖真实发布、端点替换、转换、校验与输入隔离。
