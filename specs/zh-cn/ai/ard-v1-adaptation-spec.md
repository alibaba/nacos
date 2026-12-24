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

# ARD 1.0 适配提案

**待评审，尚未实现。** [#16226][issue] 计划在 Nacos 3.3.2 适配 [ARD 1.0][release]。
当前行为仍以 [ARD v0.91 规范](ard-protocol-spec.md)为准。
本文与[测试设计][tests]一起评审，维护者在 Issue 中确认方案后再实施。
[English](../../en/ai/ard-v1-adaptation-spec.md)

3.3.2 的范围限于 `ai-registry-adaptor` 的本地 Agent、Skill、Prompt 和 MCP 协议适配。
每个资源只收录 Nacos 当前的 `latest`。暂缓 [#16226][issue] 中同时发现多个在线版本的验收项。
保留现有开关、适配器端口、Open API 鉴权和资源写入方式。外部采集、跨 Registry 联邦、签名验证及
[#16034](https://github.com/alibaba/nacos/issues/16034) 的消费流程重构不在本次范围。

## 1. 直接升级与客户端迁移

本提案将 ARD 0.x 视为实验阶段。升级后，两个 well-known 入口都发布 1.0 目录，
Search、Explore 和 List 只执行 1.0 规则。无需版本请求头、版本开关或独立的旧查询实现。
`Accept` 仅选择发现文档的媒体类型，响应在 `Vary` 中加入 `Accept`。`@context` 仅用于解析术语。

| 现有用法 | 升级时的处理 |
| --- | --- |
| 按文本、`type` 或 `tags` 搜索 | 保留路径和常用字段。过滤仅作用于当前收录的版本，详见第 4 节。 |
| 读取 well-known 目录 | 两个路径均读取 `entries`。不依赖旧 `host` 或用 `specVersion` 判断 ARD 版本。将单数 `trustManifest` 的读取迁移到 `trustManifests[]`。 |
| 按标识去重或缓存 | 逻辑标识保持稳定。以 `(identifier, version)` 缓存制品，`latest` 切换后使用新条目的 URL 和摘要。 |
| 使用点路径或 `query.filters` | 按第 5 节迁移到 `query.filter` 和 JSONPath。兼容输入统一转换后参与 1.0 查询。 |
| `GET /v3/ai/ard/ai-catalog.json` | 保留现有 namespace 目录格式和最新资源清单。此独立入口不提供旧版 Search、Explore 或 List。 |
| `GET /v3/ai/ard/artifacts` | 保留原有 URL 参数，按精确版本、表示和适用的摘要读取，重新检查权限。 |

发布说明须列出上述行为变化。滚动升级时，先在升级节点从两个发现入口分别验证查询和下载，
再将发现与后续查询一并切换。升级或回滚后刷新发现缓存，丢弃原 token 和已收集的页，
重新发起查询。不要在新旧节点间续页。

## 2. 发现与条目

按 [ARD §4、§5.1 和附录 D][ard] 及[配套 Schema][schemas]，`GET /.well-known/ai-catalog.json` 和
`GET /.well-known/ard.json` 在相同配置及公开地址下发布相同的目录。首选
`application/ai-catalog+json`，仅接受 `application/json` 时返回相同 JSON。
整个文档须为合法的 RFC 8785 输入，包括嵌套值，无需按规范化字节顺序发送。

| 字段 | 1.0 约定 |
| --- | --- |
| `specVersion` | 两个 well-known 文档均采用 ARD 固定引用的 [AI Catalog v0.9][catalog] 文档版本 `"0.9"`。仅原 namespace 目录保留 `"1.0"`。两者均不标识 ARD 版本。 |
| `entries` | 只发布本 Registry，类型 `application/ai-registry+json`。保留基础 `@context` 和两个代表性查询，不泄露 namespace 清单。可选 `host` 若出现须含 `displayName`。 |
| Registry `url` | 公开绝对基址，包含代理前缀及 `/v3/ai/ard`。例如 `https://example.org/proxy/v3/ai/ard`，客户端追加一次 `/search`、`/explore` 或 `/agents`。 |
| Entry、Search `results[]`、List `items[]` | 每项均含绝对 URI `identifier`、媒体类型 `type` 和 `url`/`data` 二选一。Nacos 发布 `url`，资源 URL 指向制品。有已解析版本时返回 `version`。 |
| 推荐字段 | 继续提供可用的 `displayName`。发布时建议 2–5 条 `representativeQueries`，缺少或数量超出建议仅告警。Search/List 可省略示例。 |
| Search 专有字段 | `score` 为 0–100 整数，`source` 为 Registry 绝对 URI。有 `updatedAt` 时必须返回。相关性得分不代表信任程度。 |

## 3. 标识与信任

按 [附录 C][ard]，`urn:air:<publisher>:<name>[:<kind>]` 中 publisher 是 FQDN。
保留来源已授权的完整标识。用精确、区分大小写的字符串比较，包括可选 kind 和转义形式。
版本、制品表示、请求 Host 和下载地址均不参与逻辑标识。

- 配置 `nacos.ai.ard.registry.publisher` 时，Registry 继续使用
  `urn:air:<publisher>:registry:nacos`。缺少显式发布方时，建议用
  `urn:nacos:ard:<E(host-id)>:registry`。`host-id` 取现有 `nacos.ai.ard.catalog.host.identifier`。
  升级时该 Registry 标识会变化，客户端须更新发现缓存，不能把部署前缀当作发布方。
- 资源有自身权威发布域时，建议使用 `urn:air:<publisher>:<E(namespace)>/<E(name)>:<E(type)>`。
  `E` 沿用 `n1_` 前缀加 UTF-8 字节的无填充 Base64URL 编码。登记和检索使用同一映射。
  现有本地资源没有该发布域，保留其原绝对 URI。旧多段标识可产生一致性告警，
  不从中提取 publisher。不得从 Registry、owner、provider 或主机名推断资源发布域。
- 已有合法 Registry identity 可映射为 `trustManifests` 数组中一项的 `contributor` 绝对 URI。
  沿用显式发布方及已识别 authority 的一致性校验，缺省时省略数组。不得直接复制
  `identityType` 等旧字段或为资源继承 Registry 身份。每项独立归属，不能据此宣称已验签。
  若有 subject，其版本的有无及值须与条目一致。无效 Registry 配置仅使包含 Registry 的文档返回
  500 / `INTERNAL_ERROR`，普通资源查询和制品读取仍可用。

## 4. 收录范围与版本过滤

[ARD §4.6 和 §5.3][ard] 定义版本选择。`version` 是制品版本字符串，必须与制品声明一致。
`1.0` 和 `1.0.0` 为不同版本。每份文档内 `(identifier, version)` 唯一，无版本条目独占其
identifier。查询不临时下载制品来解析版本。

**Nacos 的收录策略。** 3.3.2 沿用[共享检索](ai-resource-search-spec.md)的当前版本投影。
在请求的 namespace 中，每个标识至多收录一条记录，即 `latest` 指向的精确版本。
资源须已启用、对调用者可见，且版本在线、可导出并通过当前版本校验。未满足条件时排除该资源。
其他在线版本不参与发现。适配器不按 SemVer 或时间重新选择版本，也不把 `latest` 当作版本值返回。

1. Search 和 Explore 在已收录条目上应用结构化过滤。按 `version`、其术语别名或
   `$.version` 筛选时精确匹配版本字符串。多个值按 OR 匹配，不能扩大收录范围。
   对每个 Agent 按现有主表示顺序选一个满足过滤的可用表示，避免 A2A 和 Nacos 表示重复计数。
2. 对匹配项应用文本相关性。Search 要求非空白 `query.text`，Explore 允许省略查询。
   相同查询使用相同的相关性阈值和增强策略。Explore 的 `resultType.facets` 在完整匹配集上
   聚合，每项对同一桶最多贡献一次。
3. List 的 `GET /agents` 沿用独立的引号、`AND`、时间比较和 `orderBy` 语法，
   支持精确 `version` 等值过滤。`total` 统计过滤后、分页前全部可见的 `(identifier, version)`
   对。每个标识最多计一次。空结果返回 `items: []` 和 `total: 0`。

例如同一 Agent 的 `1.0.0` 可导出 A2A，`2.0.0` 只能导出 Nacos 定义。两者均在线，
`latest` 指向 `2.0.0`。过滤 A2A 或仅指定 `1.0.0` 时均无匹配。指定两个版本时只返回
`2.0.0`，Explore 计一项，未过滤的 List 也计一项。只有资源生命周期将 `latest` 切换到
`1.0.0` 且索引收敛后，才能通过发现接口查到 `1.0.0`。已有精确制品 URL 的读取规则保持不变。

**模块边界。** 适配器负责协议字段、路径和响应映射，复用 `ai` 的检索、聚合及可见性校验。
List 计数与取页使用相同的过滤条件，计数不带游标。不在页内二次过滤、展开版本目录、
逐项下载或扫描原始资源表。本次不修改共享索引、回填流程、存储结构或资源生命周期。

## 5. 过滤与聚合

`POST /search` 和 `POST /explore` 的 `query.filter` 及 facet 的 `field` 采用
[§5.3.1 的 ARD Filter Path Profile][ard]。沿用离线基础 context、请求级白名单、超时与大小限制。
过滤值为字符串或字符串数组，同一键内 OR，不同原始键间 AND，别名也独立判断。

| 键 | 处理方式 |
| --- | --- |
| `tags`、`org.example.topic` | 普通术语按 JSON-LD context 展开，点号属于名称。数组术语任一元素可匹配。 |
| `publisher` | 仅取符合附录 C 的 URN 发布域。无绑定则不匹配、不分桶。`$.publisher.identifier` 访问实际 JSON 成员。 |
| `$.tags[*]`、`$['ex:term'][*]` | 首段名称按 context 解析，后续按原始 JSON 逐段选择，保留大小写。每段允许单个名称或通配符。路径结果任一节点与任一约束值相等即可。`$.tags` 选中数组本身，不能直接匹配字符串。 |

仅对已索引的可公开字段求值。缺少成员时无匹配或空桶，禁止读取内部索引字段。
不同路径穿过同一数组时可命中不同元素。仅有 `$`、非法路径、首段不能确定术语、
递归下降、下标、切片、多选择器、表达式等不支持的路径均返回 400。
List 继续使用独立的 GET 语法。

### 旧输入的转换边界

标准 `query.filter` 和 facet 的 `field` 严格遵循 1.0。原 `metadata.resourceType`
若表示嵌套字段，改写成 `$.metadata.resourceType`。即使带点的术语未命中，
也不能猜测它是旧路径并重试，否则可能改变 JSON-LD 绑定。

仅在适配器入口接受 Nacos 已有的 `query.filters` 数组作为迁移输入。对可映射的
`fieldPath` 沿用字面字段、`values` 优先于 `value` 及原有值转换规则。例如
`metadata.resourceType` 映射为 `$.metadata.resourceType`，`tags` 映射为标签术语。
保留原始键和解析目标，二者都相同的条件合并为 OR，其余条件按 AND 处理。
无法无歧义转换的旧条件返回 400，禁止丢弃条件后扩大结果集。转换后与标准输入
共用过滤、排序、聚合和分页。新客户端只使用标准语法。

保留现有 namespace 绑定规则。查询参数 `namespaceId` 缺省时使用 `public`，请求体不能
单独切换 namespace，冲突返回 400。Search 的 `federation` 支持 `auto`（默认）、
`referrals` 和 `none`，均在本地检索，无外部转介。其他取值返回 400。
Explore 至少请求一个有非空 `field` 的 facet，`limit` 默认 20、上限 100，`minCount` 最小为 1。

## 6. 分页、错误与评审事项

Search 和 List 分别默认 10 和 20 项，非正数沿用默认值，超过 100 截至 100。
稳定排序以完整标识和版本打破并列。
不透明 token 绑定协议、操作、namespace、查询条件和版本锚点，允许修改页大小。
每页重新鉴权和校验。token 失效或跨版本使用时，校验失败返回 400，禁止静默从首页开始。
调用方按[当前恢复规则](ard-protocol-spec.md#token-contract)处理，不能假设跨页快照。

保持 `errorCode` 和 `message` 错误体。显式无效凭据优先返回 401 / `UNAUTHENTICATED`。
参数、context 和路径错误返回 400 / `INVALID_ARGUMENT`。不可用的 Agent 精确制品返回
404 / `NOT_FOUND`。不扩展对历史 MCP 下载生命周期的保证。

实施前请在 [#16226][issue] 确认仅收录 `latest`、客户端迁移和未绑定发布方的标识映射。
评审时单独核对嵌套路径到现有检索条件的映射，以及当前仅 Search 支持的可选 Jev 增强
如何满足第 4 节的聚合一致性。若现有接口无法满足，先记录限制并评审，避免扩大共享检索改动范围。
验收按[测试设计][tests]执行，分别记录离线契约、单测与真实 HTTP 结果。

[issue]: https://github.com/alibaba/nacos/issues/16226
[release]: https://agenticresourcediscovery.org/updates/2026/12/17/ard-10-released/
[ard]: https://github.com/ards-project/ard-spec/blob/26273d71ca20f8147d769b11477f3b135199ea25/spec/ard.md
[catalog]: https://github.com/Agent-Card/ai-catalog/blob/579333fa30f843e7573deab9e2b2aa6b1b28f2a2/specification/ai-catalog.md
[schemas]: https://github.com/ards-project/ard-spec/tree/26273d71ca20f8147d769b11477f3b135199ea25/spec/schemas
[tests]: ../../../test/openapi-test/ARD_V1_TEST_DESIGN.md
