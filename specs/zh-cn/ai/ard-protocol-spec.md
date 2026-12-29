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

# ARD 协议规范

## 1. 范围

Nacos 支持本地 Agent、Skill、Prompt 和 MCP 的 [ARD 1.0][ard] 发现。
每个资源只收录当前可见、在线且可导出的 `latest` 版本。
客户端升级步骤及多版本支持边界见 [ARD 1.0 迁移说明](ard-v1-adaptation-spec.md)。

[AI Registry 适配器](ai-registry-adaptor-spec.md)负责 HTTP 发布和协议映射；
资源身份、生命周期、权限、索引与检索由 [AI Registry](ai-registry-spec.md)和
[AI 资源检索](ai-resource-search-spec.md)负责。资源写入使用 Nacos API 和 SDK。

## 2. 发现入口与响应

`nacos.ai.ard.enabled=true` 时，ARD 在适配器端口提供服务，并要求基础资源检索开启。
所有入口遵循 Open API 鉴权，well-known 路径也校验显式凭据；匿名访问由部署策略决定。
错误使用 `{"errorCode":"...","message":"..."}`，不包裹 Nacos `Result<T>`。
凭据被拒绝时返回 401 / `UNAUTHENTICATED`。

| 方法与路径 | 响应 |
| --- | --- |
| `GET /.well-known/ai-catalog.json` 与 `GET /.well-known/ard.json` | 等价的 AI Catalog，`specVersion="0.9"`，仅含一条 Registry 记录。 |
| `GET /v3/ai/ard/ai-catalog.json` | 保留 `specVersion="1.0"` 和 host 元数据，跨页枚举 namespace 中全部符合条件的条目。 |
| `POST /v3/ai/ard/search` | `results` 返回最新 online 资源，`score` 为 0..100 整数，`source` 为 Registry 绝对 URI。 |
| `POST /v3/ai/ard/explore` | 对完整、可见且当前有效的匹配集聚合 facets。 |
| `GET /v3/ai/ard/agents` | `items` 返回当前页，`total` 统计应用游标前所有可见的匹配资源。 |
| `GET /v3/ai/ard/artifacts` | 返回条目引用的精确资源版本及表示。 |

将公开域名根路径下的两个 well-known 入口代理到适配器。两个入口优先返回
`application/ai-catalog+json`，兼容 `application/json`，均返回 `Vary: Accept`。
`nacos.ai.ard.catalog.base-url` 表示适配器公开 origin 和可选代理前缀，不附加主服务 context path。
Registry Entry 的 URL 是 base URL，消费者追加一次 `/search`。

条目必须包含绝对 URI `identifier`、媒体类型 `type` 以及 `url` 或 `data` 中的一项。
Nacos 使用 URL 发布，有显示名时保留 `displayName`。Registry 条目带官方基础 `@context`。
Search 结果带 `score` 和 `source`。同一资源跨版本和表示保持相同标识。

Manifest Entry 保留原始 `representativeQueries` 及顺序，数量不在建议的 2–5 条时仅告警，
不影响可见性或检索资格。Registry 提供两个发现示例。旧 catalog、Search 和 List 最多返回
前五条，不足两条时省略该字段；标准索引与制品保留完整示例。

## 3. 查询与上下文

Search 要求非空白 query text；Explore 允许缺省 query 或空 text。
标准 `query.filter` 值为字符串或字符串数组；同一原始 key 内 OR，不同 key 间 AND，
两个 key 指向同一字段时仍为独立条件。旧 `query.filters` 转换受支持的字面路径，保留值转换
和 `values` 优先级。仅原始 key 和目标均相同时合并为 OR，无法转换的条件返回 400。

JSON-LD 1.1 先应用内置基础 context，再应用请求 `@context`（URI、对象或数组）。
普通术语按完整名称展开，包括带点名称。以 `$` 开头的路径只展开首个命名子节点，
后续成员按字面区分大小写。嵌套字段使用 `$.metadata.resourceType`。
`tags` 和 `$.tags[*]` 可匹配元素，`$.tags` 指向数组本身。数字和布尔值不匹配字符串。
仅支持按名称或通配符选择子节点。
数组 reset 清除请求别名、恢复基础 context，再处理后续定义；定义为 null 的 term 保持移除。
非法 context 或路径返回 400 / `INVALID_ARGUMENT`。

以下配置属于 Nacos 部署策略：

| `nacos.ai.ard.context.` 下的配置 | 默认与行为 |
| --- | --- |
| `allowed-uris` | 默认空的精确 HTTP(S) URI 允许清单，每个外部引用均需获准。官方基础 URI 始终离线解析。不支持通配符、userinfo、fragment、重定向、HTTP Link 跳转或转发 Nacos 凭据。 |
| `max-bytes` | 每次解析累计 1048576 UTF-8 字节，计入 inline context 和不同远程文档，内置 base 与重复缓存文档除外；必须为正数。 |
| `timeout-ms` | 每次解析远程获取累计 3000 ms；必须为正数。 |

外部文档仅在单次解析内缓存。拒绝访问、不可达、非法或超限 context 返回 400，
不回退成无 context 查询。

过滤与分桶仅使用公开投影，缺失字段无匹配或返回空桶。内部表示和版本目录不公开。
`publisher` 仅从符合附录 C 的 URN 派生，本地资源未绑定发布域。
`$.publisher.identifier` 读取 JSON 成员。版本按完整字符串精确匹配，保留构建后缀。
过滤条件不会将旧版本纳入发现结果。

Explore 共用字段解析，对完整匹配集聚合。Facet key 保留请求的原始拼写并 trim；不同别名
独立应用选项，重复原 key 以后者为准。Facet limit 默认 20、上限 100，minCount 最小 1。
`GET /agents` 使用独立且感知引号的 filter/orderBy 语法，支持单引号等值条件以 `AND` 连接
及 ISO date/instant 比较，不接收 POST 风格的 context 参数。

<a id="token-contract"></a>

## 4. 分页

Search 默认 10 条，List 默认 20 条，`pageSize` 上限均为 100。
缺省或非正数使用默认值，超限截至上限。以 `pageToken` 判断是否继续，短页或空页仍可能
携带续页 token；续页可调整 pageSize。每页使用当前数据与权限，不提供跨页快照保证。
GET List 的非空 `pageSize` 须能绑定为 32 位整数；小数、布尔值、非数字文本或整数越界
返回 400 / `INVALID_ARGUMENT`，显式无效凭据仍优先返回 401 / `UNAUTHENTICATED`。

Token 绑定 ARD 1.0、操作、namespace、查询条件和最后消费的资源精确版本，增强模式额外
绑定 Provider 配置。排序相同时按完整标识及版本确定顺序。鉴权和请求校验通过后，
旧协议 token、条件变化、锚点失效或不可见、混用分页模式均返回 400 / `INVALID_ARGUMENT`。

确认分页状态失效后，调用方丢弃 token 和已累计结果，用原有过滤、context、namespace、
选项和有效身份重新查询，之后只使用新返回的 token。其他 400 不作为自动重试信号；
自动恢复最多重新开始一次。Token 不保证跨版本有效。

## 5. Registry 身份与信任

`nacos.ai.ard.registry.publisher` 仅标识 Registry 自身的发布方，显式值必须是 ASCII FQDN
（支持 punycode），归一为小写并去掉一个末尾根点。
配置 `nacos.ai.ard.catalog.trust.identity` 时必须显式配置 publisher。将合法绝对 URI 映射为
`trustManifests[]` 中唯一的 `contributor`，未配置时省略数组。

已识别身份接受离线 authority 一致性检查：HTTPS host 和 `did:web` DNS authority 须与
publisher 匹配；SPIFFE 使用小写 trust domain。HTTPS 拒绝 userinfo、非法 host/端口；
SPIFFE 另拒绝端口、query 和 fragment。`did:web` 接受 DNS 名称、可选 `%3A` 端口及路径段，
不接受 IP。HTTPS/did:web 比较忽略大小写、一个末尾根点和有效端口；SPIFFE 保留域名点号。
未知 scheme 保持未验证声明。这些检查不证明域名所有权、委托或签名有效性。

发布域无效、身份格式错误或 authority 冲突时，含 Registry 的文档返回 500 / `INTERNAL_ERROR`。
鉴权优先，资源查询与制品下载继续可用。只有 namespace 目录保留单数信任字段及受支持的类型提示。

无发布域时 Registry 使用 `urn:nacos:ard:<E(host-id)>:registry`，E 为 `n1_` 拼接无填充的 UTF-8 Base64URL。
资源保留原有标识，不继承 Registry 的发布域和信任。修改 `nacos.ai.ard.catalog.host.identifier`
会改变资源 ID 前缀。
资源 owner、author、provider、请求 Host 和制品 URL 均不能建立发布方身份。
Search score 只表示相关度。

## 6. 制品

Artifact URL 指向适配器的 `/v3/ai/ard/artifacts`，携带精确版本、content digest 和表示 key。
版本 offline、digest 不匹配或表示不可用时返回 404 / `NOT_FOUND`。主服务与适配器可使用独立端口。
Skill 返回完整 `application/agent-skills+zip` 包，Prompt 和 MCP 使用各自原生表示。
MCP 的 `resourceName` 是 namespace 内的标准名称，不是兼容 UUID；可选 `mcpName` 非空时
必须与其完全一致，否则返回 400 / `INVALID_ARGUMENT`。下载仍检查当前调用者的读取权限。

Agent 的 common latest 版本含完整合法 A2A Card 时支持 `application/a2a-agent-card+json`；
`application/vnd.nacos.ai-agent+json` 返回版本化 Nacos 定义，遵循 [Agent 制品 Schema][agent-artifact]，
不包含 Runtime Endpoint、健康观测、Publisher、心跳或管理字段。声明地址的默认值不代表实时探活。

一次请求中每个逻辑 Agent 至多返回一个 Entry。未指定 type 时，纯 A2A latest 优先 A2A Card，
多协议或自定义协议 latest 优先 Nacos 定义；指定 type 时，按确定性 primary 顺序选择实际可用
表示。选择使用 `resourceType=agent` 与 `artifactKinds`，在 total 和分页计算前完成。
表示选择改变 Artifact URL，不改变逻辑 identifier。

## 7. 支持限制

发现接口读取当前共享索引，收敛前结果可能不完整。MCP 制品的生命周期约束
尚未完整实现。外部 manifest/网页抓取、完整上游联邦、任意词汇存储、资源级 publisher/trust
管理尚不支持，因此不声明完整 Registry 一致性。Federation 的 `auto`（默认）、`referrals`、
`none` 当前均执行本地检索，referrals 为空。

Search 与带文本的 Explore 可选用相同 Jev 阈值。Explore 在统一时限内遍历全部候选窗口，
任一窗口失败时丢弃整次评分。Search 响应头 `X-Nacos-ARD-Enhancement` 返回
`disabled`、`applied`、`partial` 或 `bypassed`。原始 score 不变，
默认关闭。共享运行时契约见 [AI 资源检索规范](ai-resource-search-spec.md)。

## 8. 兼容说明

发现与查询应同步切换，升级或回滚后刷新缓存并重新分页。仅 namespace 目录保留原有格式。
详细场景和验证记录见[测试设计](../../../test/openapi-test/ARD_V1_TEST_DESIGN.md)。

[ard]: https://github.com/ards-project/ard-spec/blob/26273d71ca20f8147d769b11477f3b135199ea25/spec/ard.md
[agent-artifact]: ../../schemas/ai/agent/agent-artifact.schema.json#/$defs/NacosAgentArtifact
