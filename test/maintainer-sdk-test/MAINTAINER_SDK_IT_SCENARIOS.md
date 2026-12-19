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

# Maintainer SDK IT Scenarios

The existing Config lifecycle row also covers no-tag blur search with three
ordinary configs: default search, explicit second/out-of-range pages, raw
returned sequence, identity, namespace/group, md5 consistency, content filtering
including literal SQL metacharacters, and detail content. Run against MySQL
to exercise its datasource mapper (#16037); performance fixtures are excluded.

Status legend: `Covered` means the important public contract is verified,
`Partial` means representative behavior is verified but important scenarios
remain, and `Pending` means no IT verifies that surface yet.

## Authentication Baseline

These cross-cutting rows do not change the 11 maintained-surface count below.
The destructive restart case is orchestrated by
[`../DEFAULT_AUTH_RELIABILITY_IT.md`](../DEFAULT_AUTH_RELIABILITY_IT.md).

| Scenario | Required behavior | Current status | Current/missing coverage |
| --- | --- | --- | --- |
| Explicit identity selection | Auth-enabled suites default to an administrator while tests can explicitly select read-write, read-only, no-permission, anonymous, or invalid credentials. | Covered | `MaintainerSdkBaseITCase` maps shared `nacos.test.auth.*` usernames and password environment variables into public factory properties; passwords are not placed in Maven arguments or checked-in files. |
| Core administrator boundary | Core management accepts the administrator and rejects missing, invalid, ordinary-client, and authenticated no-permission identities with a controlled SDK exception. | Covered | `AuthEnabledMaintainerSdkITCase.shouldRequireAdministratorForCoreManagement` validates the returned default namespace for Admin and exact `NacosException.NO_RIGHT` mapping for all four rejected states. |
| Config/Naming permission and side-effect matrix | Existing resource RBAC permits explicitly scoped read-write/read-only management while no-permission and read-only writes are rejected without mutation. | Covered | The focused matrix publishes and reads a Config through separate read-write/read-only clients, rejects two denied writes and proves the Config is absent, then repeats create/list semantics for Naming and proves the denied service is absent. Core remains global-admin-only; this does not change the existing RBAC model. |
| Invalid credential on anonymous-enabled API | Explicit invalid credentials must fail closed and must not be treated as an anonymous request. | Partial | `shouldFailClosedForInvalidCredentialsOnAnonymousAiRead` is retained but disabled as `DAUTH-F04`; the rolled-back client currently allows the anonymous Skill-list path after login failure. |
| Token rejection, relogin, and non-idempotent safety | A rejected stale token triggers bounded refresh; a denied write is not applied or replayed into a duplicate mutation. | Covered | The test replaces the active token with a deterministic stale value, observes 403 on namespace creation, waits at most 15 seconds for scheduled relogin, proves the namespace is absent, explicitly creates it once, and asserts exactly one matching namespace. |
| Real server restart and non-idempotent recovery | The same Maintainer instance reconnects after process replacement, durable state remains readable, and recovery does not duplicate a create operation. | Covered | The scheduled/manual reliability suite coordinates a real standalone stop/start with the opt-in `AuthEnabledMaintainerSdkITCase` case. It verifies the original Core client, a pre-restart namespace, one post-restart create, exact list cardinality, and controlled duplicate rejection. The scenario passed on 2026-09-04. |
| Full auth-enabled function, multipart, errors, and adapters | All existing Core, Config, Naming, AI, Agent, and MCP behavior remains intact under auth; multipart payloads and controlled business errors preserve their contracts with both JSON adapters. | Covered | On 2026-09-04, default and Jackson 3 each discovered 46 tests: 44 passed, none failed, and 2 skipped. The directed restart skip passes in the reliability suite; the other skip is the separately recorded `DAUTH-F04` scenario. |
| Authentication resource shutdown | Closing a public closeable Maintainer service stops its scheduled auth-refresh executor and HTTP resources. | Partial | Config/Core and Naming services expose shutdown and use the shared cleanup stack; the focused test directly asserts the refresh executor is stopped. `AiMaintainerService` has no public shutdown contract, which is documented as a separate spec/API gap rather than hidden behind a generic auth deferral. |

| Public maintainer SDK surface | Required scenarios | Current status | Current/missing coverage |
| --- | --- | --- | --- |
| `CoreMaintainerService` server state and health probes | Factory creation, standalone server liveness, readiness, server state shape, unavailable-server error mapping, and admin-surface authentication assumptions. | Covered | Covers factory creation through `NacosMaintainerFactory`, real HTTP liveness/readiness, server-state result mapping against standalone server, unavailable-server controlled exception mapping, full auth-on execution, and the focused administrator/negative-identity boundary. |
| `CoreMaintainerService` namespace operations | Create, query, update, duplicate, delete, absent namespace, default/blank namespace boundaries, and cleanup idempotency. | Covered | Covers default namespace lookup, explicit namespace create/get/list/update/check/delete lifecycle, duplicate namespace controlled exception, invalid namespace ID/name controlled exceptions, absent-after-delete check behavior, and cleanup idempotency. |
| `CoreMaintainerService` cluster/plugin/loader operations | Read-only cluster/plugin/loader queries, controlled operation boundaries, and dangerous mutation exclusions for shared standalone CI. | Partial | Covers ID generator list, cluster node list, current client map, cluster loader metrics, plugin list, plugin type filtering, and plugin detail lookup. Mutating operations such as lookup-mode changes, log-level updates, connection reloads, and plugin status/config updates are intentionally excluded from shared standalone IT because they can alter runtime state. `getPluginAvailability` is a server-route follow-up because the maintainer SDK points to `/v3/admin/core/plugin/availability`, while current standalone Nacos only exposes the availability query through the console plugin path. |
| `ConfigMaintainerService` config lifecycle | Publish, query, list, metadata update, clone, history query, delete, absent config, required parameter validation, conflict policy behavior, namespace-scoped batch delete, and cleanup idempotency. | Covered | Covers publish/get/list/search/update-metadata/update/delete lifecycle, namespace config list against the current namespace model, delete by storage ID scoped to namespace including default-method isolation and explicit namespace delete, clone by storage ID within one namespace and across explicit source/target namespaces, source-scoped clone ID resolution, clone SKIP/OVERWRITE conflict policies, clone empty-selection failure data and the full business result, missing config controlled exception, invalid publish parameters, history list/detail/previous queries across updates, and cleanup. Import/export are HTTP admin operations not currently exposed by the maintainer SDK, and removed empty-tenant storage migration is outside the 3.3 SDK contract. |
| `BetaConfigMaintainerService` | Publish/query/delete current beta gray config and required beta IP validation. | Covered | Covers required beta IP validation, beta publish/query/stop lifecycle backed by the current gray model, beta content assertion, and missing-after-stop controlled exception. Removed `config_info_beta` old-table migration is not an expected SDK scenario. |
| `ConfigHistoryMaintainerService` | Config history list/detail/previous lookup across publish/update/delete lifecycle. | Covered | Covers history list/detail/previous lookup after publish and update. Delete-history is not currently exposed by the maintainer SDK. |
| `ConfigOpsMaintainerService` | Config listener/client/search diagnostics with stable setup and empty-result behavior. | Covered | Covers config listener diagnostics by dataId/group/namespace, IP listener diagnostics, local-cache dump command, and config log-level command. |
| `NamingMaintainerService` and sub-services | Service/instance/cluster/client/health/ops admin workflows, defaulting, validation, idempotency, and cleanup. | Covered | Covers persistent service create/get/update/list/detail-list/remove lifecycle, missing service controlled exception, invalid service parameter validation, persistent instance register/list/detail/update/partial-update/batch-metadata-update/batch-metadata-delete/deregister lifecycle, invalid instance parameter validation, selector type and health-checker queries, cluster health-checker metadata update, manual persistent instance health status update, naming client list/detail/publisher/subscriber diagnostics, subscriber diagnostics, naming metrics/log operations, full auth-on execution, focused read-write/read-only/no-permission boundaries, denied-write side effects, and cleanup. |
| `AiMaintainerService` and existing delegate services | MCP compatibility API, A2A, Prompt, Skill, AgentSpec, Pipeline, and Agent delegate exposure; existing AI admin workflows, version behavior, validation, upload boundaries, controlled pipeline query failures, and cleanup. | Covered | Covers AI maintainer factory delegate creation, including both the new `agent()` delegate and retained `a2a()` compatibility delegate; empty-result list queries; Pipeline Result-wrapper list query and missing-detail controlled 404 when the deprecated fallback API is gone; MCP compatibility create/get/list/search/update/delete behavior and invalid local/remote spec validation; A2A agent register/get/list/search/new-version update/delete lifecycle plus immutable same-Version conflict, standard security POJO round-trip, synchronized legacy security, and explicit-empty requirement precedence; Prompt draft/update/force-publish/label/description/biz-tag/online-status/list/delete lifecycle with owner identity checks in governance detail and list, including a non-owner read of a PUBLIC Prompt; Skill draft/update/force-publish/label/biz-tag/scope/online-status/list/delete lifecycle; authenticated Skill ZIP upload with target version and commit message; authenticated Skill batch ZIP upload; authenticated AgentSpec ZIP upload and version-meta query; AgentSpec lifecycle; Skill/AgentSpec submit direct-publish behavior when no review Pipeline plugin is enabled; invalid-credential fail-closed behavior on anonymous-enabled Skill list; null factory property validation; full auth-on execution with both adapters; and cleanup of business resources. MCP detail and direct-online create/update are deprecated since 3.3.0 for removal in 4.0.0, but remain intentionally exercised during the compatibility window. MCP list/search/delete remain non-deprecated until equivalent typed lifecycle replacements exist. Real review-Pipeline plugin approval is intentionally excluded from standalone maintainer SDK IT, Skill/AgentSpec/Prompt download endpoints plus AI import/adaptor paths are not currently exposed by the Maintainer SDK, and the AI facade has no public shutdown method. |
| `McpMaintainerService` typed lifecycle API | Name-only draft and Version management in default and explicit namespaces; bounded reads; lifecycle actions; Resource enablement and scope; labels; optional content and endpoint compatibility; validation/error mapping; deprecation boundary; and cleanup. | Covered | Covers default-public and explicit-namespace draft creation, exact and status-filtered bounded Version reads, complete draft replacement, no-Pipeline submit, force-publish, offline/online, Resource enable/disable and public/private scope, custom labels while preserving `latest`, draft deletion, full cleanup, controlled not-found and invalid publish-state errors, STDIO Tools/Resources, and a Direct Streamable endpoint projected through the deprecated compatibility detail API after lifecycle publication. Typed lifecycle detail is asserted writable and not to expose internal `mcpId`; unit tests enforce that only legacy methods with semantics-equivalent lifecycle migration paths carry `@Deprecated`. Successful reviewed-state `publish` and `redraft` require an MCP review Pipeline plugin and remain intentionally excluded; REF endpoint semantics remain covered by component and compatibility tests because this surface adds transport rather than a new endpoint model. |
| `AgentMaintainerService` | Unified first/subsequent draft creation, default-public and explicit-namespace Agent management, bounded overview/list/version reads, writable metadata replacement, draft update/delete, lifecycle actions, labels, Runtime Endpoint snapshot, validation, error mapping, compatibility delegate retention, and cleanup. | Partial | Covers first-draft creation of missing Agent metadata and its server-derived enable/owner/default-scope values; Request/Command models without namespace; convenience overloads fixed to `public`; explicit method namespace as the sole custom-namespace source; get/update/delete with update preserving owner/scope; fuzzy name, one business-tag, scope, and owner list filters; Version list/detail; direct and copied later drafts; draft replacement/deletion; force-publish; no-Pipeline submit; offline/online; custom labels while preserving server-managed `latest`; empty Runtime Endpoint snapshots; not-found, invalid identity/protocol, and invalid publish/redraft state mapping; and continued availability of the legacy `a2a()` delegate. Successful reviewed-state `publish` and `redraft` remain intentionally excluded because standalone Maintainer SDK IT does not enable an Agent review Pipeline plugin; a populated Runtime Endpoint snapshot awaits the Client/RAD publication binding. Scope coverage includes PUBLIC creation, both updateScope overloads, lowercase input, private first-draft retry, and invalid-scope exception mapping. |

## Coverage Summary

The typed MCP lifecycle response also carries optional `publishPipelineInfo` and a
server-derived `writable` flag. Standalone Maintainer SDK IT covers Resource enablement,
public/private scope, and the no-Pipeline response; focused component
tests cover approved and rejected mappings because no MCP review Pipeline
plugin is installed in this profile.

Current in-scope maintained surfaces: 11.

- Strict coverage: 9 / 11 = 81.8%
- Effective coverage: (9 + 2 * 0.5) / 11 = 90.9%

## Config publish metadata

The configuration publish suite checks ordinary and CAS updates with omitted,
explicitly empty, and non-empty tags and descriptions, including clearing either
field while preserving the other and combining an empty field with a non-empty
update. A stale CAS request with explicitly empty metadata must preserve the
stored content, tags, description, and history.

## Config detail schema (#15853)

`ConfigMaintainerServiceMaintainerSdkITCase.shouldQueryConfigHistory` verifies
that current, historical, and previous-version detail models expose null schema
when publishing through the Maintainer SDK, whose publish interface has no
schema parameter. Non-null response deserialization is covered for all three
SDK query methods by `NacosConfigMaintainerServiceImplTest`; HTTP IT covers
publishing non-null schema and preserving historical values. No new SDK publish
interface is introduced.

## Agent model consolidation

Agent Admin requests now carry the AdminRequest suffix. The default-namespace lifecycle verifies inherited metadata and version-summary fields, using concrete summary instances without namespace, agentName or callInterfaces. Existing custom-namespace, copied-draft, update and lifecycle/error coverage is retained.

### Agent 元数据模型合并（2026-09-14）

AgentSummary 合并详情/列表类型；验证详情保留 extensions、列表省略 extensions；versionInfo 保存完整标签及 onlineVersions，单版本条目复用 AgentVersionSummary，metadata/lifecycle 行为保持。

### Agent 地址模型统一：实施与验收（2026-09-15）

CallInterface → EndpointSet → Endpoint 统一已落地，验收要求见 [测试矩阵](../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_TEST_PLAN.md)，本轮实际执行见 [验证记录](../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_VALIDATION.md)。healthy 注册可写，服务端维护字段忽略；管理 Runtime 读取改为 `callInterface.endpointSets[].endpoints[]`，状态和绑定位于 Endpoint，观察时间位于 Set。旧 A2A wire 不变。以下原有覆盖状态不以编译通过或历史测试数量自动提升。

### 2026-09-15 JSON 门面替换 review

Admin Form 转类型化 Request 改用 JsonUtils/NacosTypeReference；HTTP Form 字段、namespace 传递、公开 SDK Request 和响应结构均未变化。沿用原场景矩阵：非空嵌套定义、空/非法 JSON、默认 namespace、发布后读回及受控错误。执行状态见模型统一验证记录 §7，不能以替换前的 IT 结果替代新实现的验证。


### 2026-09-15 请求整合回归

Agent 五个管理请求改用 model.agent.admin 下的 AgentDraftCreateRequest、AgentDraftUpdateRequest、AgentUpdateRequest、AgentLabelsUpdateRequest、AgentVersionRequest。既有生命周期、namespace、嵌套定义/运行地址和错误映射场景保持，默认/Jackson 3 均需重跑。

本轮实际执行状态见 [请求整合验证记录](../../Codex/design/nacos-3.3-client-ai-api/MODEL_REQUEST_VALIDATION.md)。
既有 Covered/Partial/Pending 表示场景覆盖归属，不表示本轮已重新执行；不能引用前轮结果代替本轮验收。

## Remote API errors（2026-09-16）

AgentMaintainerServiceMaintainerSdkITCase strengthens existing missing-resource, invalid-publish,
invalid-redraft, and deleted-version scenarios: NacosApiException retains HTTP status separately
from the exact business code and summary. The complete Maintainer SDK suite is exercised with
both default and Jackson 3 adapters because ClientHttpProxy is shared by all domains, including
multipart uploads, authentication refresh, and legacy fallback. Existing scenario row counts
and known exclusions remain unchanged. Nonstandard remote responses keep the generic exception
fallback and are covered by proxy unit tests.

See [validation evidence](../../Codex/design/nacos-3.3-client-ai-api/CONSOLE_ERROR_VALIDATION.md).

Verified on 2026-09-16: both adapters discovered 46 cases, with 44 passed, zero failures/errors,
and two existing skips each (DAUTH-F04 and the opt-in real restart scenario). No recovery test was
performed. This validates the strengthened business-error assertions without upgrading unrelated coverage gaps.

Skill frontmatter (#15345): `AiMaintainerServiceMaintainerSdkITCase` verifies
that metadata detail and list deserialization retain parsed frontmatter after
content update, publication and version offline/online, including the generated
description and `frontMatterTruncated=false` for a complete projection. Historical
responses may omit frontmatter and the truncation flag or return null; API model
round-trip unit tests cover that boundary.


## Native CAS Config publish bridge

The full-metadata `publishConfig` overload has eleven arguments, ending in
`type`, `changeMessage`, and `casMd5`. Existing overloads retain ordinary
create-or-update publish without CAS, and Beta retains its existing surface.

| Scenario | Required behavior | Test/status |
| --- | --- | --- |
| CAS success and stale md5 | A current md5 updates content; a stale md5 exposes `RESOURCE_CONFLICT` and leaves content/md5/history message unchanged. | `shouldPublishAndOverwriteBeforeCasWithMetadataAndMessage`; Pass with default and Jackson 3 adapters, 2026-12-03. |
| Metadata, history message, and ordinary publish | Ordinary creation/overwrite and CAS publish carry full metadata/message; successful publishes record their messages; old overloads retain create-or-update behavior. | Same test; Pass with both adapters, 2026-12-03. |
| Beta and transport compatibility | Beta retains its existing overload and request shape; request capture preserves CAS headers, metadata/message, old overload/no-CAS behavior, and existing typed exception mapping. | `shouldManageBetaConfig` and `NacosConfigMaintainerServiceImplTest`; Pass, 2026-12-03. |
| Oversized CAS message | Local `INVALID_PARAM` occurs before HTTP write and the config remains absent. | `shouldRejectOversizedCasMessageBeforeWrite`; Pass with both adapters, 2026-12-03. |

On 2026-12-03, the complete Config SDK class passed 15/15 with the default
adapter and 15/15 with Jackson 3, no skips, against a freshly rebuilt isolated
auth-disabled standalone server. This includes the narrowed bridge and existing
Beta lifecycle. The focused 480-case unit run, compilation, and
RAT/Checkstyle/SpotBugs/Spotless gates passed. These results do not upgrade
aggregate coverage classifications or surface counts. Auth-on, independent-console
integration, and existing-document CAS concurrency remain separate validation
boundaries. First publish uses ordinary create-or-update; no concurrent-first-publish
non-overwrite guarantee is asserted.

## Config operation messages (#10978)

The application ConfigService public methods are unchanged. Old application SDK publishes remain valid. ConfigHistoryDetailInfo exposes optional changeMessage; history-list models do not. Maintainer formal publish overloads carry the optional text, including when the API creates a config. Beta publish has no message overload. RPC transport accepts the optional addition parameter without changing ConfigService signatures.

`ConfigMaintainerServiceMaintainerSdkITCase#shouldQueryConfigHistory` checks
formal detail/previous message deserialization and history-list compatibility.
`shouldManageBetaConfig` checks that Beta history has no operation message.
Independent-console and mixed-version deployment
validation remain separate from this external-client suite.

## A2A Skill security requirements (#15975, item 2)

| Public SDK surface | Required scenarios | Current status | Current/missing coverage |
| --- | --- | --- | --- |
| A2A Maintainer / `AiMaintainerServiceMaintainerSdkITCase.shouldManageA2aAgentLifecycle` | Register/get and new-Version update/get | Covered | Standard Skill requirements survive independently of Card requirements; clearing Card requirements retains Skill declarations. Existing lifecycle cleanup/conflict assertions remain. No legacy Skill conversion or storage rewrite. |

Status follows the existing Covered/Partial/Pending legend; existing surface counts do not change.

## Multipart Skill drafts (#16161)

`AiMaintainerServiceMaintainerSdkITCase#shouldRoundTripMultipartSkillDraft`

Call the existing `createDraft` and `updateDraft` methods with a Skill card
containing 300,000 Chinese characters. The card fits in 2 MiB but its
URL-encoded form exceeds that limit. Read the same version after each
write and compare Unicode, punctuation and line breaks.
