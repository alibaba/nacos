<!--
  Copyright 1999-2026 Alibaba Group Holding Ltd.

  Licensed under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License.
  You may obtain a copy of the License at

       https://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.
-->

# AI Registry Adaptor API Test Scenario Index

This document records the external Agentic Resource Discovery (ARD) protocol
coverage in `ai-registry-adaptor`. ARD runs in a web context separate from the
main Nacos server. Fast contract tests live with the adaptor, while
`ArdAdaptorOpenApiITCase` connects to that second web context on an independently
started standalone server and verifies cross-context behavior through public APIs.

The contract source is the ARD revision pinned by the Nacos AI Registry
Adaptor specification. Coverage targets response compatibility, protocol error
handling, and routing across the adaptor and main-server web contexts.

The [ARD v0.91 test design](ARD_V091_TEST_DESIGN.md) catalogs the current
per-feature UT/IT, fixtures, assertions and regression groups, including
[token recovery](ARD_V091_TEST_DESIGN.md#recovery-case). The [compatibility review](ARD_V091_COMPATIBILITY_REVIEW.md)
owns BC01..20 code evidence and before/after migration analysis.
The test design distinguishes implemented coverage from pending acceptance.
The [ARD table](#ard) describes current coverage. Design-only cases do not increase it.

Live requests to the independent adaptor port use a dedicated external-request
helper. The helper rejects Nacos `Authorization` headers before sending a
request, and `AuthScopeGuardITCase` verifies both that boundary and anonymous
well-known catalog access in the auth-enabled migration profile. The live ARD
fixture grants its anonymous identity exact read visibility to each private AI
resource, so the external protocol is tested without forwarding an
administrator or Client credential.

## Proposed ARD 1.0 scenarios

The [adaptation proposal](../../specs/en/ai/ard-v1-adaptation-spec.md) and
[test design](ARD_V1_TEST_DESIGN.md) describe planned checks in
`ArdAdaptorOpenApiITCase` for [#16226](https://github.com/alibaba/nacos/issues/16226).
For 3.3.2, the registry publishes only the version referenced by `latest`.
These pending checks apply to existing rows and do not add API surfaces.

| Existing operations | Planned cases | Expected evidence |
| --- | --- | --- |
| Both well-known URLs and legacy namespace catalog | H01, H03, H09, H10 | Verify equivalent 1.0 discovery documents, media types, proxy base URL, trust, authentication and the unchanged namespace catalog. |
| Search, Explore and List | V01–V07, H02–H07, H10 | Check standard and converted 1.0 queries, JSONPath, exact filters on the current version, totals, facets, visibility and cursor recovery. A filter matching only an older version yields no match. |
| Exact downloads from discovered URLs | V01, V06, V07, H01, H08, H10 | Follow both discovery routes. Check exact versions, representations and applicable digests, including a change of the current version. |

## Status Legend

| Status | Meaning |
| --- | --- |
| Covered | The current test verifies the expected behavior and its important result shape. |
| Partial | Representative behavior is verified, but important external scenarios remain. |
| Pending | No test currently verifies this public API scenario. |

## ARD

| API surface / test class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `ArdSearchServiceImplTest`, `ArdSearchControllerTest`, `ArdOpenApiContractTest`, `ArdAdaptorOpenApiITCase` | `GET /v3/ai/ard`, `GET /v3/ai/ard/agents`, `POST /v3/ai/ard/search`, `POST /v3/ai/ard/explore` | Partial | Public-resource HTTP cases verify query results, legacy binding and pagination; context and facet scenarios are detailed below. The restored cross-type case and private MCP account matrix cover authorized recall, revocation, anonymous exclusion and filtering before pagination/facets. External enhanced-search deployments remain separate. |
| `ArdExceptionHandlerTest`, `AuthFilterTest`, `ArdWebAuthenticationTest`, `ArdOpenApiContractTest` | Errors from ARD controller and authentication operations | Covered | Verifies in the independent adaptor web context that rejected credentials return HTTP 401 with the exact `{errorCode, message}` body, while a valid identity reaches canonical visibility checks without the Nacos `Result<T>` envelope. |
| `ArdSearchServiceImplTest`, `ArdAdaptorOpenApiITCase` | `GET /v3/ai/ard/ai-catalog.json`, `GET /.well-known/ai-catalog.json` | Partial | Live public catalogs cover 105 resources, namespace isolation, legacy schema and unchanged projection after reading the new manifest. The restored cross-type case covers explicitly granted private resources; exhaustive Catalog account combinations remain separate. |
| `ArdWellKnownControllerTest`, `ArdWebAuthenticationTest`, `ArdAdaptorOpenApiITCase`, `ConditionalAnonymousAuthorizationITCase` | `GET /.well-known/ard.json` | Covered | New manifest schema, registry-only publication, context, absolute base URL followed to nonempty public Agent Search and exact Version/digest Artifact, explicit invalid/blank credentials, valid identity and anonymous policy; the method-level authorization inventory includes the new operation. Legacy routes retain their contracts. No namespace-level new route is introduced. |
| `ArdArtifactServiceTest`, `ArdSearchControllerTest`, `ArdWebContextIsolationTest`, `ArdAdaptorOpenApiITCase` | `GET /v3/ai/ard/artifacts` | Partial | Public-resource HTTP and component tests cover exact Version/digest artifacts, representation selection, web-context isolation and offline errors. The restored cross-type case verifies granted Agent/Skill artifacts. MCP cases follow Search URLs with ordinary/UUID-shaped names, optional-name validation, exact-version payload and caller visibility; MCP offline/disabled consumption remains pending. |

### Agent 地址模型统一：实施与验收（2026-09-15）

CallInterface → EndpointSet → Endpoint 统一的公开契约见[Agent 资源规范](../../specs/zh-cn/ai/agent-management-spec.md)。
ARD artifact 的非空 HTTP 覆盖见下文；编译通过和历史测试数量不自动提升覆盖等级。

### 统一地址模型新增场景（2026-09-15）

`ArdAdaptorOpenApiITCase.testPublicAgentIndexAndUnifiedArtifacts`：旧 A2A 创建 PUBLIC Agent，再通过 Agent API 发布多协议新版本；ARD Search 返回非空 Nacos Agent 与原生 A2A 表示，实际 HTTP 下载验证 exact version/contentDigest、DECLARED Set/Endpoint 新结构，排除 runtime/健康/管理字段，下线后旧 Artifact URL 返回受控 404。原私有资源 DAUTH-F03 用例已恢复；MCP Artifact 不在其下载断言内。

## Agent JSON / Artifact Schema 更新（2026-09-16）

`testPublicAgentIndexAndUnifiedArtifacts` 验证 Artifact 声明地址的 0/1/true/true 生效值，允许未使用的维护字段为 null，仍禁止非空 Runtime bindings/state/观测值及旧嵌套 endpoint；contentDigest 与管理版本详情一致。采用 Artifact 0.3.0（管理 Schema 0.2.0）。

## ARD query-example publication

Query-example publication is covered by `ArdEntryRendererTest`, the shared
schema tests and `ArdAdaptorOpenApiITCase.testRepresentativeQueriesPreserveSearchAndArtifactContent`.
Missing/0/1/2/5/6 counts are structurally valid in the new schema and warned when
outside its recommendation. Legacy responses select at most five without altering
the source. An Agent published through the existing API is found by its last
example even when that example is omitted from Search/List; the downloaded
artifact retains all six supplied examples. Exact projected 0/1 counts remain
component cases because public resource projectors derive additional examples.

## ARD online relevance filtering

| Scenario | Coverage |
| --- | --- |
| Default-off Search header, unchanged JSON, invalid cursor | `ArdAdaptorOpenApiITCase.testSearchEnhancementStatusAndCursorBoundary` against standalone ARD |
| Enabled empty result bypass | Same IT with server enhancement enabled and `-Dnacos.test.ard.relevance.empty-status=bypassed` |
| Jev protocol, invalid scores/IDs, 429, no retry | `JevRelevanceProviderTest`, deterministic local HTTP stub |
| Concurrent batches, timeout/cancel, node saturation, all-or-nothing fallback | `AiResourceRelevanceFilterTest` |
| Threshold, stable order/score, empty continuation, fallback boundary, currentness, cursor binding | `AiResourceSearchRelevanceTest` |
| Header propagation and no JSON field leakage | `ArdSearchControllerTest` |

The paid-provider success path is not a prerequisite for standalone IT. Deterministic provider
and Search Core tests exercise nonempty success and failure paths without external credentials.
Live empty-result IT covers the HTTP boundary in both configurations; it does not claim live
nonempty Jev filtering coverage. No public Java SDK contract changes.

## ARD query contexts and pagination

Search 正式 HTTP 场景由`testQueryContextAndIndependentFilterGroups`（非空IRI/别名、重绑/reset、OR/AND、legacy与双Schema）、
`testQueryValidationKeepsLegacyHttpBinding`（原始JSON、context/标准值错误与绑定兼容）、
`testQueryCursorContinuationAndExplicitRecovery`（有效续页、等价context、页大小变化、token错误及原条件重查）承担。
增强token的配置/查询指纹由真实Core+确定性provider UT验证，并在本地独立增强部署复跑HTTP续页；
受控远程context的成功与加载错误由本地HTTP矩阵验证。不新增 API；私有索引场景见下文。

`testExploreResolvesContextAndKeepsFacetOptionsIndependent` verifies query/facet aliases,
independent limit/minCount options, nonempty full-set counts and agreement with Search.

Query namespace isolation and query/body matching are covered by `ArdAdaptorOpenApiITCase.testQueryNamespaceBindingAndContextIsolation`, including same-name public resources in two namespaces and invalid credentials before body parsing.

Pagination coverage extends `ArdAdaptorOpenApiITCase.testLegacyCatalogEnumeratesMoreThanOneHundredPublicResources`
with 105-resource Search/List page-size boundaries, complete non-overlapping traversal with changed
page sizes, stable List ordering/date filters, raw input coercion, and invalid List token recovery.
Search cap increases from 50 to 100; List and existing artifact/identifier contracts are unchanged.
`ArdAdaptorOpenApiITCase.testListRejectsInvalidPageSize` verifies that fractional, boolean,
nonnumeric and out-of-range GET page sizes return 400 / INVALID_ARGUMENT with exactly
errorCode/message fields. Invalid credentials retain 401 precedence.
`ArdExceptionHandlerTest` exercises Spring parameter binding, verifies rejected values never
reach the service, and retains successful integer binding and unexpected-service-error 500 controls.

`ArdContextResolverTest` covers the offline base, IRI expansion, reset and
controlled loader success/error cases; see the [context test design](ARD_V091_TEST_DESIGN.md#context-processing).
Loopback loader UT does not count as deployed API IT or raise the existing coverage classifications.

## ARD trust declaration consistency

`ArdAdaptorOpenApiITCase.testConfiguredTrustDeclaration` runs against an external
standalone deployment. It does not change server configuration inside the test.

| Deployment / scenario | Expected HTTP contract |
| --- | --- |
| No identity / no explicit Registry publisher | No trustManifest; preserve legacy identifiers without claiming FQDN authority conformance |
| Matching HTTPS, SPIFFE or did:web Registry authority | Registry entry has its own publisher/trust; ordinary resources have no inherited trust; nonempty Search/List/type Explore and Artifact work |
| Unknown framework and custom identityType | Registry declaration remains unverified; new manifest keeps the hint, legacy projections keep only their original enum |
| Invalid Registry FQDN, missing explicit publisher with trust, recognized mismatch or malformed identity | Only manifest and both catalogs containing the Registry return ARD 500 / INTERNAL_ERROR; resource queries and Artifact still work |
| Resource publisher/publisherId/trust paths | Search/Explore filter, Explore facet and List filter return 400 / INVALID_ARGUMENT, including aliases, full IRI, legacy filters and empty/type short-circuits |
| Invalid credentials / malformed request with bad Registry configuration | Authentication 401 and normal request validation 400 retain precedence |
| Proxy Host, base URL or Registry publisher rotation | Resource IDs stay unchanged; only an explicit Registry publisher change changes its entry ID; the legacy resource prefix is held fixed |

`testConfiguredTrustDeclaration` prepares a real resource through the native API and
checks nonempty resource queries even when Registry documents are rejected.
`testResourceIdentityDimensionsAreUnsupported` checks canonical fields, aliases/full
IRIs, legacy input and invalid credentials. The production query parser remains
open; these dimensions lack resource-level backing data.

Test settings `nacos.test.ard.trust.publisher` (expected Registry publisher, default
`nacos`), `nacos.test.ard.trust.identity` and `nacos.test.ard.trust.identity-type`
(default empty) describe the expected Registry declaration. Server configuration uses
`nacos.ai.ard.registry.publisher`; `nacos.test.ard.legacy-prefix` (default `nacos`)
asserts unchanged ordinary resource IDs. `nacos.test.ard.trust.expect-rejection=true`
expects rejection only from Registry-bearing documents. Default CI exercises absent
trust and unsupported resource dimensions; configured cases need separate deployments.
Parser tests cover FQDN syntax, malformed authorities, exact domain comparison and
identity-type-independent checks. No test claims cryptographic verification, DID
resolution, ownership or delegated authority. Multi-publisher resource registration,
resource trust persistence/indexing and legacy-ID migration remain unavailable;
these tests must not claim that capability. Coverage classifications remain unchanged; private-index scenarios are tracked separately below.

## Nonempty discovery-to-artifact coverage

`ArdAdaptorOpenApiITCase.testDiscoveredRegistryReturnsPublicAgentArtifact` follows
the advertised Registry URL, requires an exact public Agent result, and downloads
the returned Artifact URL. It compares name, version and content digest with the
main resource API and rejects explicitly invalid credentials. Requests remain
bound to the adaptor origin and fixtures use the existing cleanup helpers.

`ArdOpenApiContractTest` and the HTTP cases share the existing offline schema
validator. Java format checks and any local upstream-tool results are separate
from API coverage totals. Private MCP recall is covered separately below;
MCP Artifact identity mapping is covered below. Coverage classifications are unchanged.

## MCP Registry `/v0` and `/v0.1` response conversion

| API surface / test class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `NacosMcpRegistryServiceTest` (module UT), `McpRegistryControllerTest` | `GET /v0/servers`, `GET /v0/servers/{serverName}/versions/{version}` response assembly; `GET /v0.1/servers`, `GET /v0.1/servers/{name}/versions`, `GET /v0.1/servers/{serverName}/versions/{version}` stable-prefix aliases (success, version path-parameter forwarding, and 404 error-shape parity) | Partial | Module unit tests verify remotes URL construction for `DIRECT` endpoints (null protocol/path defaults to `http` and empty path; explicit protocol/path and default-port omission preserved) and `_meta.official.status` population from the MCP server lifecycle status. Controller contract tests verify routing and envelope shape with a mocked service, including the `/v0.1` frozen stable prefix aliases. Standalone IT: `McpRegistryAdaptorOpenApiITCase` registers a `DIRECT`-endpoint MCP server without `protocol`/`path` through the admin flow and verifies `GET /v0/servers` plus `GET /v0/servers/{name}/versions/{version}` render an `http` remotes URL with no `null` fragment and a populated `_meta.official.status`; `testV01StablePrefixServesSameReadContract` repeats the list, versions, and version-detail reads against the `/v0.1` alias paths (requires `nacos.ai.mcp.registry.enabled=true`, now enabled in the IT workflows). |

## Private MCP index and query visibility

`testLiveAdaptorUsesSharedIndexAndExactArtifacts` is active again after the canonical
background MCP projection fix. It covers cross-type Search/List/Explore/Catalog recall
and Agent/Skill Artifact retrieval; it does not follow an MCP Artifact URL.

`testPrivateMcpSearchFiltersBeforePaginationAndFacets` publishes PRIVATE MCP resources
with distinct owners. It verifies owner/admin/grantee recall, unrelated-reader and
anonymous exclusion, grant/revoke, PUBLIC visibility, and a mixed query where a hidden
resource sorts before the caller's result. The hidden resource contributes neither a
page token nor a type-facet count. Main-server Search has no anonymous opt-in and
continues to return 403; ARD uses its existing configurable anonymous policy.

MCP Artifact name mapping is covered separately below; its lifecycle checks remain
pending. These cases do not establish complete ARD Registry compatibility.

## MCP Artifact canonical-name download

| API surface / IT class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `ArdAdaptorOpenApiITCase.testDiscoveredMcpArtifactUsesCanonicalName` | Search → `GET /v3/ai/ard/artifacts` | Partial | Ordinary and UUID-shaped canonical names; use the returned URL and verify name, exact version, internal ID, Tools and Resources. PUBLIC/PRIVATE owner/admin/grantee access, grant/revoke, anonymous exclusion and invalid credentials. Omitted/blank `mcpName` is accepted, nonblank conflict is 400; absent version and another namespace are 404. Offline/disabled download semantics and migration-mode transitions remain separate. |

This expands the existing Artifact surface row; it does not add a row to the
coverage denominator. Standard MCP Artifact URLs identify a canonical name, even
when it looks like a UUID. Legacy MCP management ID selectors are unchanged.

## MCP Registry front-protocol fallback

| API surface / IT class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `NacosMcpRegistryServiceTest`, `McpRegistryAdaptorOpenApiITCase` | `GET /v0/servers`, `GET /v0/servers/{name}/versions`, `GET /v0/servers/{name}/versions/{version}` | Partial | Module tests cover missing/empty front protocol with `mcp-sse` and `mcp-streamable`, explicit front-protocol precedence, and omission of remotes for a plain HTTP or unknown backend. Standalone IT registers native MCP servers without frontProtocol through the admin API and checks transport type in all three registry reads, alongside the existing explicit HTTP-backend case. Persisted null/empty combinations that an authoring API normalizes are pinned by the module tests. |

These cases extend existing MCP registry operations; they do not add HTTP endpoints
or change the coverage denominator.
