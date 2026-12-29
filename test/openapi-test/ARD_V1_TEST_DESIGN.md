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

# ARD 1.0 适配测试设计

本文对应 [#16226][issue] 和 [3.3.2 适配与迁移][proposal]。第 5 节记录本次验证范围。
[v0.91 测试设计](ARD_V091_TEST_DESIGN.md)和[兼容审计](ARD_V091_COMPATIBILITY_REVIEW.md)用于对照升级前行为。
每个逻辑资源仅收录当前 `latest`，同时发现多个在线版本的验收项仍暂缓。

## 1. 契约与数据准备

按 [ARD 1.0][ard] 的[固定文件][schemas]验收。在 `ard-spec/<commit>/` 保留原始字节、
来源、许可证和哈希，运行时仅使用 1.0 离线 context。v0.91 样本只用于离线对照，旧目录样本用于 namespace 目录。
[离线校验器][validator] 按如下哈希核对样本，拒绝缺失、修改及未固定的引用。

| `spec/schemas/` 中的文件 | SHA-256 |
| --- | --- |
| `ard-entry.schema.json` | `19319113894554e408e77da5d8f02441c8a42d7d0e3704796ef9145eac37f83b` |
| `ard.openapi.yaml` | `64e983d75f7430ae4e872de798657c097635bc8674f1ca08937ee0cb2155af65` |
| `ard.context.jsonld` | `7d773ddeb0ad823e223baa7bdd0eed07b16546a58e81e7c62266f674f60b9827` |

[ArdContractSchemas][validator] 由适配器 UT 和 OpenAPI IT 共享。两版 Entry Schema 的
`$id` 都指向同一个 `main` URL，需按 revision 隔离解析缓存和 `$ref`。
交错加载 v0.91 → 1.0 → v0.91，验证缺 `displayName` 的完整条目依次失败、通过、失败。
缺文件、哈希改变和未固定引用必须离线失败。校验 Schema 之外还需单独断言 URI、
版本唯一性、精确版本过滤、信任归属和 RFC 8785 输入限制。

HTTP 用例复用 [ArdAdaptorOpenApiITCase][it] 和[独立服务配置][workflow]。
通过主服务 Admin API 发布，在独立适配器端口（默认 9080）查询。保留鉴权开关，
外部请求不转发主服务管理员凭据。使用唯一后缀和隔离 namespace，创建后立即登记清理。
正常路径限时轮询索引至能检索**精确版本对**，超时保留实际响应并失败。撤权和下线断言
先证明资源可见，再验证旧结果不再暴露。测试结束清理资源、授权和临时 namespace。

## 2. 当前版本与收录边界

复用 `publishFixture` 中的 `latestCustomAgent`。同名 Agent A 有两个 online 版本，
`1.0.0` 为合法纯 A2A，`2.0.0` 仅有自定义协议。两版均能导出 Nacos 定义。
先用管理 API 确认两个版本均在线、`latest` 指向 `2.0.0`，再等新版本出现在 Search 中。
以 A 的全名作文本，默认关闭外部增强。除 V06 外，在仅有 A 的独立数据集执行。
每次校验完整 `(identifier, version, type)` 和制品 URL，禁止只用名称集合断言。

| ID | 请求或状态 | 1.0 预期 |
| --- | --- | --- |
| V01 | 默认 Search，Explore 按 `type` 分桶 | 仅返回 `2.0.0`，Nacos 桶为 1，无 A2A 桶。精确 URL 下载到 `2.0.0` |
| V02 | 按 A2A 媒体类型过滤，再单独按 `version` 过滤 `1.0.0` | 两次 Search 均为空，对应 Explore 无桶。旧版仍在线也不补入结果 |
| V03 | `version` 同时指定两个版本，Search 每页 1 项。再分别用术语别名和 `$.version` | 每次只返回 `2.0.0`，无续页。Explore 的 Nacos 桶为 1，无 A2A 桶 |
| V04 | List 每页 1 项，不指定版本 | 仅一项 `2.0.0`，`total=1`，无续页 |
| V05 | List 分别指定 `version = '1.0.0'` 和 `version = '2.0.0'` | 前者 `items=[]` 且 `total=0`，后者只有当前版本且 `total=1` |
| V06 | 单独使用 `multiAgent` 的当前版本，分别请求 Nacos、A2A 和两种表示 | 两次单类型查询标识及版本相同，URL 和媒体类型不同。两种类型一起过滤只返回一项，按类型分桶只计一次 |
| V07 | 下线 `2.0.0`，确认管理 API 的 `latest` 改为 `1.0.0` 并等索引收敛，再撤销 A 的读取权限 | 切换后标识不变，重试 V02 均命中 `1.0.0`，List 仍为一项，原 `2.0.0` 制品 404。撤权后 Search、List、桶均无 A，`total=0` |

V02 的 1.0 请求示例，发送到发现基址追加的 `/search`。将 `agent-A` 换成本轮唯一名称。

```json
{
  "query": {
    "text": "agent-A",
    "filter": { "type": ["application/a2a-agent-card+json"] }
  }
}
```

再用未执行 V07 的完整 `publishFixture` 交叉验证。保留 `testLiveAdaptorUsesSharedIndexAndExactArtifacts`
的 6 个默认结果。按 A2A 过滤仅命中 `pureA2aAgent` 和 `multiAgent`，不出现 `latestCustomAgent@1.0.0`。
无类型过滤时 Explore 的 A2A 桶为 1，Nacos Agent 桶为 2。按 A2A 过滤后 A2A 桶为 2。
在仅含这组样本的 namespace 内，List 每页一项时遍历 6 个不同标识，每页 `total=6`，最后一页无续页 token。

## 3. 离线契约和组件用例

| ID | 输入与边界 | 必须观察的结果 |
| --- | --- | --- |
| U01 | 完整 Entry 和 Search/List 项逐个删除 `identifier`、`type`，组合 `url` 与 `data` | 缺必填、两者皆有或皆无失败。仅有合法内联 `data` 通过。缺显示名或示例不致失败。原 v0.91 局部投影样本不能通过 1.0 结果校验。 |
| U02 | 搜索结果缺 `source`、相对 URI、分数 -1、0、50、100、101 和小数。目录原文含重复键、非法 Unicode 或不可序列化数值 | 仅 0、50 和 100 通过分数校验，来源必须是绝对 URI。非法目录在发布前被拒绝，避免 JSON 解析覆盖重复键。 |
| U03 | 标识含大小写、冒号、斜杠、非 ASCII、不同 namespace/type/kind。同一标识重复版本、无版本混用、制品版本不一致 | 编码无碰撞，跨版本及表示保持同一 ID。精确比较 `1.0` 与 `1.0.0`。后三类发布输入失败，不按查询时下载结果补版本。 |
| U04 | 有效发布域及 identity、无配置、相对 contributor、缺 contributor、未知 manifest 成员、subject 版本不一致 | 仅有效声明产生对应数组项。缺配置无数组。拒绝非法项和版本冲突。Registry 信任不传给资源，单数旧字段不作为已验证证明。 |
| U05 | 构造 `latest` 为 `1.0.0` 且摘要含 `2.0.0` 的记录。再用含构建元数据的版本测试精确相等 | 始终输出当前精确版本。版本值不做 SemVer 排序或归一化，`1.0.0+a` 不匹配 `1.0.0+b`。只在摘要出现的版本不进入结果或分桶 |
| U06 | 当前 Agent 只有 Nacos 表示，旧版摘要含 A2A。分别用类型、版本和文本组合查询 | 结构化条件在分页前生效。当前版本不匹配时无结果，断言适配器未取历史详情、展开版本目录或逐项下载制品 |
| U07 | `tags`、`$.tags`、`$.tags[*]`、context 别名、带点的术语及 `$['ex:term'][*]`，后续成员含点或大小写 | 术语与通配路径可命中字符串，数组节点本身不命中。首段按 IRI，后续按原始成员名。保留 facet 请求键，别名独立。同键 OR、跨键 AND。 |
| U08 | 两条路径各自命中同一数组的不同元素，重复标签，派生 `publisher` 与 `$.publisher.identifier` | 两条路径可同时满足，桶内同项只计一次。仅合法 URN 域参与派生过滤，未绑定 URI 不产生发布域桶。用合成条目覆盖本地尚无发布域的情况。 |
| U09 | 受控相关性 Provider 在阈值下、相等、以上，调用中撤权及调用失败 | Search 与 Explore 对同一集合使用相同判定，相等保留。失败时核对两者降级策略，撤权项不可返回或计数。不能用单个 Search 页计算分桶。 |
| U10 | List 请求包含过滤条件和续页游标，模拟两个可见标识及被排除的不可见、失效条目 | 复用共享检索，计数与取页的 namespace 和过滤条件相同，计数不带游标。每页一项时两页 `total=2`，空匹配 `total=0`，不使用当前页大小代替总数 |

U01–U04 使用 `ArdOpenApiContractTest`、`ArdEntryRendererTest`、`ArdIdentifierCodecTest`、`ArdRfc8785ValidatorTest` 和 `ArdTrustIdentityValidatorTest`。
U05–U08 由 `ArdSearchServiceImplTest`、`ArdQueryMapperTest`、`ArdContextResolverTest` 与 `AiResourceSearchPathTest` 覆盖。
U09–U10 由 `AiResourceSearchRelevanceTest`、`AiResourceSearchServiceTest` 与适配器服务测试覆盖。
U09 另用 6 条候选、每个评分窗口 3 条，按 1、2、2、1 的页大小连续请求。验证续页重新评估
锚点之后首个未消费项所在的完整窗口，两个窗口的候选分组分别与 Explore 一致，结果无重漏。

## 4. 独立服务 HTTP 矩阵

V01–V07 同样必须经实际 HTTP 验收。以下用例补足跨端点和异常路径。
协议错误逐项校验 HTTP 状态、`errorCode`、非空 `message` 和无 Nacos `Result` 包装。
400 对应 `INVALID_ARGUMENT`，401 对应 `UNAUTHENTICATED`，404 对应 `NOT_FOUND`。

| ID | 请求或环境 | 成功、边界与失败断言 |
| --- | --- | --- |
| H01 | 交错访问 `/.well-known/ai-catalog.json` 和 `/.well-known/ard.json`，分别使用通配、目录和普通 JSON Accept | 无需版本协商。两者发布相同 Registry 和公开基址，`specVersion="0.9"`。通配首选 `application/ai-catalog+json`，仅 JSON 时正文相同。检查 `Vary` 含 `Accept`。每个入口单独追加一次 `/search` 并下载命中制品。 |
| H02 | 完整样本中，分别用 `query.filters` 的 `fieldPath=metadata.resourceType` 和 `query.filter` 的 `$.metadata.resourceType` 限定 Agent，并与 A2A 类型条件组合 | 两种写法均只命中 `pureA2aAgent`、`multiAgent`，比较版本对、分桶和分页结果。校验 `values` 优先级、混用时同原键同目标 OR 和跨组 AND。不可转换的旧条件返回 400，错误凭据优先 401。 |
| H03 | 查询默认、指定及同名不同 namespace，query 与 body 的 namespace 冲突。分别运行允许和禁止匿名的配置 | 默认 public，冲突 400。无权限资源在分页和计数前排除，不能跨 namespace。显式无效凭据在发现、查询、下载均为 401。 |
| H04 | Search 缺 query、空白 text，Explore 无 query、缺 facets、空 field，非法 federation、非字符串过滤值 | Search 无有效文本、非法枚举、非法值和不完整 facet 请求均 400。Explore 可在仅给合法 facets 时统计全量可见资源。空集合返回空数组或空桶，List 为 `total=0`。 |
| H05 | 对 Search、Explore 过滤和 facet 分别发送 `$`、`$.`、`$..tags`、`$.tags[0]`、切片、多选择器、表达式和首段通配 | 全部受控 400。有效但缺成员的路径无匹配或空桶。在标准 `query.filter` 和 facet 中将 `metadata.resourceType` 绑定为独立术语，验证不会自动改写成嵌套路径。 |
| H06 | `$.metadata.resourceType`、`$.tags[*]`、别名及 context reset，拒绝的远端 URI，超出字节和时间限制 | 核对命中集合和 facet 桶，拒绝场景 400，禁止忽略 context 继续查询。超时由受控 loader 测试，无外部网络依赖。 |
| H07 | 至少 105 个标识，每个至少一个版本，页大小缺省、0、-1、100、101，续页改大小、同排序值、非法 GET 整数、升级前捕获的 token、跨查询或失效 token | 前三种取 Search 10、List 20，后两种取 100。固定数据遍历无重漏，List 每页总数相同。非法参数、旧 token 和无效锚点校验为 400，客户端清空累计结果后按原条件重查。 |
| H08 | 通过 V06 的两个 URL 下载当前 Agent 版本，篡改摘要、下线。另取 Skill、Prompt、MCP 的精确版本 | 与各自管理 API 对照版本、可用摘要及内容。Agent 错摘要、已下线或不可用表示返回 404。Skill 包含完整文件，MCP 使用规范名。历史 MCP 失效 URL 的消费一致性归 #16034。 |
| H09 | 有无 Registry 发布域及信任配置、authority 冲突、带代理前缀的公开地址 | 合法 contributor 仅见于 Registry。错误配置使含 Registry 的文档返回 500 / `INTERNAL_ERROR`，普通查询和下载仍可用。代理前缀保留一次，不追加主服务 context。 |
| H10 | 同一批 Skill、Prompt、MCP 各发布一个当前版本，Agent 当前版本有两种表示 | 按类型逐一验证精确版本命中、未收录版本无匹配、List 总数和下载内容。同一 Agent 只计一次。对照旧 namespace 目录跨页枚举，确认其保留 `specVersion="1.0"`、最新版本清单和原资源 ID。 |

## 5. 2026-12-28 验证记录

基于 Nacos `5e1724d7d` 的实现提交 `84a9aac4e9c9`，JDK 17，macOS，standalone，独立 Derby 数据目录。
服务包 SHA-256 为 `88c81f52c78abf832667bf82c162a2e95a34b5e65c072fa11a42bf713aca7ecc`。

| 范围 | 环境与实际结果 |
| --- | --- |
| 离线契约 | ARD `26273d71ca20f8147d769b11477f3b135199ea25`，第 1 节的三份样本和运行时 context 哈希一致。隔离 revision、缺文件、错误哈希和未固定引用测试通过。 |
| U01–U10 | `ai`、`ai-registry-adaptor` 与依赖模块共运行 11,692 项，失败与错误均为 0。macOS 跳过一个平台限定用例，两个 seed ZIP 样本缺失触发跳过。打包时另跑 336 项适配器测试和 49 项检索测试，通过 385 项。Jev 使用受控替身，覆盖 6 条候选分两个窗口、整次降级和撤权复查。 |
| V01–V07 | [独立服务 IT][it] 通过管理 API 核对两版在线和 latest 指向。下线 2.0.0 后等待 1.0.0 的 A2A 表示可检索，验证标识稳定及旧 URL 返回 404。私有化后给独立只读账号授权，再撤权，验证查询、分桶、总数、目录和制品。 |
| H01–H10 | 开启主服务与适配器鉴权，关闭在线增强。主端口 28848，适配器端口 29080。允许匿名访问时完整 21 项通过，包含 105 项资源的跨页遍历、JSONPath、旧输入转换和精确制品下载。关闭匿名访问后 6 项通过，含跨 namespace 同名资源。另用独立实例分别验证 `did:key:` 声明与 authority 冲突，后者仅在包含 Registry 的文档返回 500。两条 well-known 路径均保留一次 `/proxy`。 |

远端 context 的超时和字节预算由受控加载器测试覆盖。代理检查校验公开 URL，未部署真实反向代理。

### 增强分页复测

使用独立的本机 Nacos 和 3 个仅有 1.0.0 版本的 A2A Agent，固定查询与过滤条件。
受控 HTTP 评分服务在第三个候选与首个候选同批时为其返回 0.9，否则返回 0.1，阈值为 0.5。
修复前接入受控服务时，全量 Search 和 Explore 为 3 项，按 1→2、2→1、1→1→1、1→50 翻页均只得到 2 项。
修复后，受控服务和真实 Jev 各跑一轮，四种分页均按顺序返回全部 3 项，每页均为 `applied`。
真实 Jev 在旧包上也有未复现漏项的轮次。回归测试固定候选分组，不假设真实服务跨请求的评分恒定。

未执行双节点滚动升级或回滚。多版本同时发现及历史 MCP 消费不在本次验证范围。

[proposal]: ../../specs/zh-cn/ai/ard-v1-adaptation-spec.md
[validator]: ../../ai-registry-adaptor/src/test/java/com/alibaba/nacos/airegistry/contract/ArdContractSchemas.java
[it]: src/test/java/com/alibaba/nacos/test/openapi/ard/ArdAdaptorOpenApiITCase.java
[workflow]: ../../.github/workflows/it-new.yml
[issue]: https://github.com/alibaba/nacos/issues/16226
[ard]: https://github.com/ards-project/ard-spec/blob/26273d71ca20f8147d769b11477f3b135199ea25/spec/ard.md
[schemas]: https://github.com/ards-project/ard-spec/tree/26273d71ca20f8147d769b11477f3b135199ea25/spec/schemas
