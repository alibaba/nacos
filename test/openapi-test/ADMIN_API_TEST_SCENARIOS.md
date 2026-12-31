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

# Admin API IT Scenario Index

Config HTTP namespace resolution is additionally verified by
`ConfigNamespaceResolutionOpenApiITCase` and the existing Config functional ITs.
The [namespace scenario matrix](CONFIG_NAMESPACE_API_TEST_SCENARIOS.md) records
the affected operations, parser/Controller fields, defaults, binding boundaries,
clone source READ / target WRITE checks, and compatibility scope. These scenarios
strengthen existing surface rows; classifications and coverage totals are unchanged.

Card-level A2A security requirements (#15975, item 1) extend the existing A2A
Admin surface without changing coverage totals:

| API surface / IT class | Covered API operations | Current status | Current/missing coverage |
| --- | --- | --- | --- |
| A2A Card security requirements / `A2aAdminApiOpenApiITCase` | POST and GET `/v3/admin/ai/a2a` | Covered | Standard and historical flat import; standard output plus synchronized 0.3 `security`; old-field-only input, new-field precedence on conflicts, empty lists, anonymous alternatives, absent fields, and malformed requirement HTTP 400. Dedicated AUTO/SYNCING migration IT verifies that historical flat reads return standard requirements without changing stored data. Standard parsing precedes the compatibility retry; malformed data remains an error. No read repair is scheduled. Skill-level requirements are outside this item. |

The cross-cutting [default-plugin account/scope matrix](AI_VISIBILITY_ACCOUNT_MATRIX.md)
adds owner/admin/non-owner/grantee checks over existing AI resource detail, list, label and
delete operations. It records failures and fixture gaps independently and does not imply
complete account coverage for every lifecycle operation or change the surface row totals.

This document records which admin API operations are covered by the
standalone-server IT classes under
`src/test/java/com/alibaba/nacos/test/adminapi`.

Source API surface: admin swagger at `https://nacos.io/swagger/admin/zh/api.json`.
The branch-level coverage target is API scenario coverage: expected capability,
boundary/validation behavior, and controlled exception/error handling.

## Visibility scope extension compatibility

VisibilityScopeAdminApiOpenApiITCase and VisibilityScopeConsoleApiOpenApiITCase reject
unregistered TEAM_EDIT on Agent/Skill/AgentSpec/Prompt list
and scope updates with HTTP 400 / PARAMETER_VALIDATE_ERROR. PUBLIC/PRIVATE lifecycle,
missing parameters and pagination remain covered by existing scenarios. Plugin success
is covered by registry/Form/query tests. Extended-plugin deployments are outside the
default standalone HTTP suite. Surface counts and classifications remain unchanged.

## Status Legend

| Status | Meaning |
| --- | --- |
| Covered | The current IT verifies the expected behavior and its important result shape. |
| Partial | The current IT verifies representative behavior, but important public API scenarios remain. |
| Pending | No IT currently verifies this public API scenario. |

## Authorization Metadata Coverage

The unified default-auth functional workflow executes every Admin API functional
scenario as the global administrator. `AuthScopeGuardITCase` separately proves
that anonymous and ordinary Client identities cannot use a representative
Admin operation. Focused module tests continue to verify the corrected
`@Secured` metadata for Config Capacity, Core Server Loader, and AI
Agent/AgentSpec/Prompt/Skill force-publish endpoints. AgentSpec parser tests
additionally verify plural path recognition, namespace-range list semantics,
and draft target resolution from `agentSpecCard.name`.

`PluginAdminApiOpenApiITCase.testNacosAuthPluginConfigMetadata` checks that
the temporary `token.fingerprint.required` setting is a non-sensitive runtime
boolean without a legacy alias. Both its declared default and its effective
value in the standalone test configuration are `false`.

## AI Resource Deletion Failure Coverage

The Agent, AgentSpec, Prompt, and Skill rows cover successful deletion and
post-delete absence. Storage-provider failure, multi-file partial failure,
persisted-provider routing, and deletion beyond one storage page are covered by
focused service tests because the standalone profile has no storage
fault-injection provider. The service tests verify that cleanup errors reach the
API layer and resource/version descriptors remain available for retry.

## Config

| API surface / IT class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `ConfigAdminApiOpenApiITCase` | `GET,POST,PUT,DELETE /v3/admin/cs/config` | Covered | Publishes, republishes, queries, updates metadata, and deletes config; covers blank/omitted namespace defaulting to current `public` storage, embedded dots in names, rejection of exact `.`/`..` identity segments, type normalization, required identity/content fields, absent config 404, ordinary create-or-update publish, matching `casMd5` header updates and stale CAS rejection without mutation (current narrowed revision passed, 2026-12-03; matrix below), and malformed metadata errors. Removed empty-tenant migration and dual-write behavior is outside the 3.3 API contract.  Inherited optional `srcUser`/`appName` binding and persisted detail fields are covered, including the Native remote-Console regression. |
| `ConfigListAdminApiOpenApiITCase` | `GET /v3/admin/cs/config/list` | Covered | Lists published configs through admin page model with fuzzy and accurate filters; covers type and tag filters, blank dataId group-scoped listing, public namespace defaulting, pagination validation, empty pages, and wrapped error bodies. No-tag blur regression uses three ordinary configs to check raw sequence across full/tail/out-of-range pages, md5, namespace/group, type, description, tags, detail content, wildcard content filtering, and literal SQL metacharacters in content filters. |
| `ConfigBatchDeleteAdminApiOpenApiITCase` | `DELETE /v3/admin/cs/config/batch` | Covered | Deletes multiple configs by comma-separated ids and verifies absence; covers non-existing ids being ignored, namespace-scoped deletion when ids belong to another namespace, required `ids`, and HTTP 400 v3 Result validation errors. |
| `ConfigBetaAdminApiOpenApiITCase` | `GET,DELETE /v3/admin/cs/config/beta` | Covered | Queries and deletes beta config created via the current publish API and gray model; covers public namespace defaulting, beta rule generated from `betaIps`, required fields, absent beta 404, and v3 error envelope. Removed `config_info_beta` old-table migration is not an expected scenario. |
| `ConfigGrayAdminApiOpenApiITCase`, `ConfigHistoryAdminApiOpenApiITCase` | `GET,POST,PUT,DELETE /v3/admin/cs/config/gray` | Covered | Publishes, queries, updates, and deletes gray config with current gray metadata; covers public namespace defaulting, tagv2 version acceptance, grayName/rule requirements, rejection of directory control gray names, ASCII grayName column-width (`128`) acceptance and over-length (`129`) rejection, 85-character Chinese-name acceptance, absent gray config, and parameter validation errors. Rawdisk platform cases require `-Dnacos.test.config.server.os=linux`, `windows`, or `mac` matching the external server: Linux rejects 256 UTF-8 bytes, Windows accepts 255 encoded units and rejects 256, and Windows/macOS preserve 128 Chinese characters. Linux/Windows overflow rejection cases additionally require `-Dnacos.test.config.server.backend=rawdisk` matching the external server backend, so RocksDB is not constrained by rawdisk expectations. These cases do not infer the server OS or backend from the IT client; disk round trips and simulated Windows encoding are additionally covered by config unit tests. A matching CAS records the previous gray version, and a stale CAS returns `RESOURCE_CONFLICT` without changing content or history. Removed `config_info_tag` old-table migration is not an expected scenario. |
| `ConfigImportAdminApiOpenApiITCase` | `POST /v3/admin/cs/config/import` | Covered | Imports a metadata ZIP and verifies the imported config can be queried. Covers public namespace defaulting and the `ABORT` policy. Verifies v3 Result business errors for missing uploads and missing, empty, or malformed ZIP metadata. Overwrite preserves tags when the archive omits them or supplies YAML null. Invalid tag counts or lengths cause the archive to be rejected before any new or existing config is written, and exact duplicate tags are removed in their original order on insert and overwrite. |
| `ConfigExportAdminApiOpenApiITCase` | `GET /v3/admin/cs/config/export` | Covered | Exports config by ids and namespace as downloadable ZIP containing config entries and metadata; covers public namespace defaulting, namespace-scoped id export when ids belong to another namespace, query serialization, invalid namespace, absent ids, non-JSON download/error response variants, tag filtering after a mixed-tag archive round trip, and clearing tags on overwrite from a new untagged export. |
| `ConfigCloneAdminApiOpenApiITCase` | `POST /v3/admin/cs/config/clone` | Covered | Clones existing configs to target dataId/group/namespace and verifies queried target content and preservation of existing target tags on overwrite; covers optional `sourceNamespaceId`, source-scoped ID resolution, IDs outside the source namespace returning controlled `DATA_EMPTY`, required namespace, empty clone list rejection, malformed clone payload, business failures, and v3 error bodies. |
| `ConfigHistoryAdminApiOpenApiITCase` | `GET /v3/admin/cs/history`<br>`GET /v3/admin/cs/history/list`<br>`GET /v3/admin/cs/history/previous`<br>`GET /v3/admin/cs/history/configs` | Covered | Publishes/republishes config and verifies history list, detail, previous, and configs history queries; verifies config and history storage IDs remain JSON strings; covers large page size, required paging and identity fields, absent/mismatched history, and controlled errors. |
| `ConfigListenerAdminApiOpenApiITCase` | `GET /v3/admin/cs/config/listener`<br>`GET /v3/admin/cs/listener` | Covered | Queries config-scoped and IP-scoped listener state; covers public namespace defaulting, `aggregation=false`, required dataId/group/ip, and HTTP 400 validation envelopes. |
| `ConfigCapacityAdminApiOpenApiITCase` | `GET,POST /v3/admin/cs/capacity` | Covered | Updates and queries group/namespace capacity limits and verifies the capacity storage ID remains a JSON string; covers identity requirements, at-least-one capacity field, and validation error envelopes. There is no public delete endpoint for capacity rows. |
| `ConfigMetricsAdminApiOpenApiITCase` | `GET /v3/admin/cs/metrics` | Covered | Queries config metrics and verifies JSON object shape; covers parameter-free request behavior and success response contract. |
| `ConfigOpsAdminApiOpenApiITCase` | `POST /v3/admin/cs/ops/localCache`<br>`PUT /v3/admin/cs/ops/log`<br>`GET /v3/admin/cs/ops/derby`<br>`POST /v3/admin/cs/ops/derby/import` | Partial | Triggers local-cache dump success and verifies ops validation; covers log update required params, Derby query required `sql`, Derby import disabled/non-embedded/non-Derby controlled failure, and intentionally avoids successful DB import because it mutates embedded storage. With `nacos.plugin.datasource-dialect.type=h2` the Derby ops query and import return a controlled not-Derby error, which this IT accepts; `ConfigOpsControllerV3Test#testDerbyOpsRejectsH2EmbeddedEngine` and `ConfigOpsControllerV3Test#testImportDerbyRejectsH2EmbeddedEngine` cover both paths. |

### Config Admin publish modes (#15906)

These scenarios retain the existing `ConfigAdminApiOpenApiITCase` surface row;
classifications and coverage totals remain unchanged. On 2026-12-03, all nine
cases in the narrowed class passed against a freshly rebuilt isolated standalone
server, including ordinary publish and matching/stale CAS. The fixture used
disabled auth; auth-on and independent-console concurrency were not covered.

| Scenario | Expected result | Test method / current validation |
| --- | --- | --- |
| Ordinary publish, absent document | Success with `data=true`; query returns content, md5, type and metadata. | `testPublishConfigStillCreatesOrUpdates`; Pass, 2026-12-03. |
| Ordinary publish, existing document | Create-or-update behavior is retained; query returns the updated content/md5. | `testPublishConfigStillCreatesOrUpdates`; Pass, 2026-12-03. |
| Matching `casMd5` header, existing document | Successful CAS updates content/md5. | `testPublishConfigCasHeaderPreventsStaleOverwrite`; Pass, 2026-12-03. |
| Stale `casMd5` header, existing document | Existing native HTTP 500 / `RESOURCE_CONFLICT` (20005), with `Cas publish` detail; stored content and metadata remain unchanged. | `testPublishConfigCasHeaderPreventsStaleOverwrite`; Pass, 2026-12-03. |

## Naming

| API surface / IT class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `ServiceAdminApiOpenApiITCase` | `GET,PUT,POST,DELETE /v3/admin/ns/service`<br>`GET /v3/admin/ns/service/list`<br>`GET /v3/admin/ns/service/selector/types`<br>`GET /v3/admin/ns/service/subscribers` | Covered | Creates, queries, updates, lists, and deletes persistent services; verifies selector types, subscriber empty page shape, public/default group defaults, required serviceName, pagination validation, and v3 errors. Native regression reuses these cases to assert actual service names/groups and metadata values, not only HTTP success. |
| `InstanceAdminApiOpenApiITCase` | `GET,PUT,POST,DELETE /v3/admin/ns/instance`<br>`GET /v3/admin/ns/instance/list`<br>`PUT /v3/admin/ns/instance/partial` | Covered | Registers, queries, lists, updates, partially updates, and deletes instances; covers defaults, healthy/enabled/ephemeral/weight behavior, required fields, invalid values, missing instance, and persistent-service conflicts. |
| `InstanceMetadataAdminApiOpenApiITCase` | `PUT,DELETE /v3/admin/ns/instance/metadata/batch` | Covered | Batch-updates and batch-deletes instance metadata and verifies applied/removed metadata; covers omitted instance selector meaning all instances, explicit selector isolation, required fields, malformed selector, and empty target behavior. |
| `ClusterAdminApiOpenApiITCase` | `PUT /v3/admin/ns/cluster` | Covered | Updates cluster health check config and verifies service cluster metadata; covers defaults, required fields, missing service, HTTP relative path/query acceptance, rejection of scheme/authority/fragment targets and unsafe headers, and verifies rejected metadata is not written. |
| `HealthAdminApiOpenApiITCase` | `GET /v3/admin/ns/health/checkers`<br>`PUT /v3/admin/ns/health/instance` | Covered | Lists health checker types and manually updates instance health where eligible; covers defaults, required fields, missing checker/service branches, and controlled SERVER_ERROR/v3 errors. |
| `ClientAdminApiOpenApiITCase` | `GET /v3/admin/ns/client/list`<br>`GET /v3/admin/ns/client`<br>`GET /v3/admin/ns/client/publishers`<br>`GET /v3/admin/ns/client/subscribers`<br>`GET /v3/admin/ns/client/distro` | Covered | Verifies HTTP registered instance creates a visible client; covers detail, publish/subscriber lists, distro info, namespace/group isolation, required service fields, missing client 404, and empty list shapes. |
| `OperatorAdminApiOpenApiITCase` | `GET,PUT /v3/admin/ns/ops/switches`<br>`GET /v3/admin/ns/ops/metrics`<br>`PUT /v3/admin/ns/ops/log` | Covered | Queries and updates naming switches, queries metrics, and updates naming log level; covers metrics defaulting, required switch fields, invalid values, and controlled SERVER_ERROR/v3 errors. |

## Core

| API surface / IT class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `NamespaceAdminApiOpenApiITCase` | `GET,PUT,POST,DELETE /v3/admin/core/namespace`<br>`GET /v3/admin/core/namespace/exist`<br>`GET /v3/admin/core/namespace/list` | Covered | Creates, queries, lists, checks, updates, and deletes namespace metadata; covers id trimming/length, namespace name validation, duplicate/missing fields, post-delete checks, and HTTP 400 errors. |
| `CoreClusterAdminApiOpenApiITCase` | `GET /v3/admin/core/cluster/self`<br>`GET /v3/admin/core/cluster/nodes`<br>`PUT /v3/admin/core/cluster/node`<br>`POST /v3/admin/core/cluster/lookup` | Partial | Queries self node and node list with address/state filters; covers case-insensitive legal state, illegal state validation, empty node update body, lookup required fields, and intentionally avoids topology mutation success paths. |
| `ServerLoaderAdminApiOpenApiITCase` | `GET /v3/admin/core/loader/current`<br>`GET /v3/admin/core/loader/cluster`<br>`POST /v3/admin/core/loader/reloadCurrent`<br>`POST /v3/admin/core/loader/reloadClient`<br>`POST /v3/admin/core/loader/smartReloadCluster` | Partial | Queries current connections and cluster loader metrics; covers required count/connectionId, numeric loaderFactor validation for smart reload, and intentionally avoids successful rebalance operations. |
| `PluginAdminApiOpenApiITCase` | `GET /v3/admin/core/plugin`<br>`GET /v3/admin/core/plugin/list`<br>`GET /v3/admin/core/plugin/detail`<br>`PUT /v3/admin/core/plugin/status`<br>`GET,PUT /v3/admin/core/plugin/config` | Partial | Lists plugins, filters by pluginType, and queries detail, including `typeCritical`, `executionMode`, `exclusive`, and the `configValueMetas` map shape; verifies the built-in `auth:nacos`, `auth:ldap`, and `auth:oidc` definitions, legacy aliases, effect modes, effective values, source metadata, and secret metadata/masking; verifies that critical disable, exclusive runtime-switch, and OIDC restart-only updates are rejected; covers unknown type empty list, missing plugin 404, required params, and rejection of config updates for non-configurable plugins. Successful runtime mutation is not exercised to avoid carrying persisted plugin state into later SDK suites. Anonymous AI access is therefore not exercised by standalone OpenAPI IT; explicit credential presence, blank credential rejection, and HTTP 403 `ACCESS_DENIED` error mapping are covered by auth/core unit tests. Full-map replacement/removal, key normalization, runtime/restart checks, same-source sensitive value preservation, persistence failure isolation, and retained-source apply failure/retry are covered by core and plugin unit tests. The `auth:ldap` and `auth:oidc` scenarios and the exclusive runtime-switch scenario need an auth plugin besides `auth:nacos`, so they are disabled when `nacos.test.plugin.ldap-auth.enabled` or `nacos.test.plugin.oidc-auth.enabled` is `false` (the Native Image workflow); critical disable rejection runs on every server. |
| `CoreOpsAdminApiOpenApiITCase` | `GET /v3/admin/core/ops/ids`<br>`POST /v3/admin/core/ops/raft`<br>`PUT /v3/admin/core/ops/log` | Covered | Queries id-generator diagnostics and updates runtime log level; covers raft command/value requirements, log body requirements, and JSON body validation errors. |
| `CoreStateAdminApiOpenApiITCase` | `GET /v3/admin/core/state`<br>`GET /v3/admin/core/state/liveness`<br>`GET /v3/admin/core/state/readiness` | Covered | Queries server state, liveness, and readiness; covers parameter-free behavior, unexpected query tolerance, and documents that readiness failure is not forced because it mutates shared server state. |

## AI Registry

MCP Version summaries and exact details expose optional `publishPipelineInfo`
for management clients to distinguish approved and rejected reviews. The
standalone profile has no MCP review Pipeline plugin, so the existing MCP row
covers the no-Pipeline response while focused component tests cover both
terminal Pipeline payloads.

Agent Version summaries and exact details now expose the same optional
`publishPipelineInfo`. `AgentVersionAdminApiOpenApiITCase` verifies that this
field is omitted before a review Pipeline exists. Terminal Agent Pipeline
payloads remain covered by focused persistence and model tests because the
standalone profile has no deterministic Agent review Pipeline.

| API surface / IT class | Covered API operations | Current status | Current / missing coverage |
| --- | --- | --- | --- |
| `AgentAdminApiOpenApiITCase`<br>`AiResourceVisibilityOpenApiITCase` | `POST /v3/admin/ai/agents/draft` (definition setup)<br>`GET,PUT,DELETE /v3/admin/ai/agents`<br>`GET /v3/admin/ai/agents/list`<br>`GET /v3/admin/ai/agents/versions`<br>`GET /v3/admin/ai/agents/version`<br>`PUT /v3/admin/ai/agents/scope` | Covered | Creates missing Agent metadata through the unified draft Form, reads bounded Overview and exact Version data, replaces writable metadata while preserving server-managed owner/scope, filters by fuzzy name and one business tag plus scope/owner, pages Agent/Version summaries, and deletes all definition content. Covers omitted/blank namespace defaulting to `public`, explicit namespace isolation, server-derived initial enable/owner/default-scope fields (including the `nacos` owner fallback without request identity), identity/Version/protocol/pagination validation, malformed nested Form JSON, absent resources, and post-delete controlled errors. The removed root `POST /agents` create operation is not part of the contract. Agent scope: default PUBLIC, independent PUT /agents/scope, private draft retry and lifecycle preservation, validation/not-found errors, cross-user READ/WRITE and explicit grant/revoke boundaries. Also verifies unregistered scope rejection for list and scope updates through `VisibilityScopeAdminApiOpenApiITCase`; registered plugin values are exercised by unit tests. |
| `AgentVersionAdminApiOpenApiITCase` | `POST,PUT,DELETE /v3/admin/ai/agents/draft`<br>`POST /v3/admin/ai/agents/submit`<br>`POST /v3/admin/ai/agents/publish`<br>`POST /v3/admin/ai/agents/force-publish`<br>`POST /v3/admin/ai/agents/redraft`<br>`POST /v3/admin/ai/agents/online`<br>`POST /v3/admin/ai/agents/offline`<br>`PUT /v3/admin/ai/agents/labels` | Partial | Verifies that the first direct-content draft creates missing Agent metadata with optional catalog fields and server-owned governance defaults (including PUBLIC scope from the built-in visibility policy), while an absent Agent rejects `basedOnVersion` and existing Agent drafts reject first-create catalog metadata. Equivalent POST retries preserve the digest, conflicting same-Version POST content is rejected without replacement, and only PUT replaces the current draft and changes its digest. Also verifies later direct/copy-based draft creation, editing-slot conflict, draft deletion, no-Pipeline submit, force-publish, online/offline latest maintenance, custom labels, reserved `latest` rejection, exact-Version validation, and controlled illegal-state errors. Successful `reviewed -> online` publish and `reviewed -> draft` redraft require a deterministic Agent review Pipeline that is not installed in the standalone suite. |
| `AgentRuntimeEndpointAdminApiOpenApiITCase`<br>`AgentEndpointClientOpenApiITCase` | `GET /v3/admin/ai/agents/runtime-endpoints` | Covered | Verifies that a missing Agent definition and absent Naming service return a successful complete `items=[]` snapshot, including default/blank `public`, explicit namespace, optional Version, response identity, required protocol, and controlled validation errors. The cross-surface Endpoint workflow additionally creates and publishes the Agent through Admin, registers a real HTTP Publisher through Client, verifies the populated Version-filtered snapshot with endpoint payload, binding, enablement, health, and state, then verifies `items=[]` again after Client deregistration. Multi-publisher merge conflicts and capacity limits remain covered by Runtime Registry unit tests. |
| `A2aAdminApiOpenApiITCase` | `GET,PUT,POST,DELETE /v3/admin/ai/a2a`<br>`GET /v3/admin/ai/a2a/list`<br>`GET /v3/admin/ai/a2a/version/list` | Covered | Registers legacy and v1 agent cards, normalizes interfaces, queries by version/latest, updates latest, lists, enumerates versions, and deletes; covers defaults, invalid search/type/card JSON, missing identity, absent agent, and tolerant delete. Cross-contract scenarios prove that legacy create/update/promote/exact-delete are immediately visible through `/v3/admin/ai/agents` Overview and Version reads, that conflicting replacement of an online Version remains controlled, and that a canonical draft plus force-publish containing a complete A2A AgentCard is readable through the legacy API. Both surfaces therefore share the canonical Agent definition rather than maintaining parallel Config data. |
| `McpAdminApiOpenApiITCase`<br>`AiResourceVisibilityOpenApiITCase` | `GET,PUT,POST,DELETE /v3/admin/ai/mcp`<br>`GET /v3/admin/ai/mcp/list`<br>`GET /v3/admin/ai/mcp/versions`<br>`GET /v3/admin/ai/mcp/version`<br>`POST,PUT,DELETE /v3/admin/ai/mcp/draft`<br>`POST /v3/admin/ai/mcp/submit`<br>`POST /v3/admin/ai/mcp/publish`<br>`POST /v3/admin/ai/mcp/force-publish`<br>`POST /v3/admin/ai/mcp/redraft`<br>`POST /v3/admin/ai/mcp/online`<br>`POST /v3/admin/ai/mcp/offline`<br>`PUT /v3/admin/ai/mcp/labels`<br>`PUT /v3/admin/ai/mcp/status`<br>`PUT /v3/admin/ai/mcp/scope` | Partial | Runs only against the stable `LIFECYCLE_MANAGED` state. Creates an MCP server with stdio spec/tools/resources, queries by id/name/version, verifies that an omitted version resolves the latest published version instead of a newer draft, updates versions, lists accurate/blur, and deletes; covers identity alternatives, invalid search/custom id/JSON, duplicate conflict, not-found, and empty pages. The lifecycle surface verifies name-only identity, required exact version, rejection of nested `serverSpecification.id`, absent-target behavior, resource enable/disable and public/private scope, plus draft create/delete/recreate with resource status, owner, scope, writable, labels, working pointers, online count, and retained zero-Version management detail. `McpMigrationAdminApiOpenApiITCase` owns the separate `SYNCING` gate and historical-reconciliation assertions. Full reviewed lifecycle transitions remain covered by focused component tests because standalone IT has no review Pipeline plugin. MCP default-public Client release and private/public scope round-trip are checked with a non-owner READ identity and explicit grant/revoke. |
| `PipelineAdminApiOpenApiITCase` | `GET /v3/admin/ai/pipelines`<br>`GET /v3/admin/ai/pipelines/list`<br>`GET /v3/admin/ai/pipelines/detail`<br>`GET /v3/admin/ai/pipelines/{pipelineId}` | Partial | Lists the current pipeline page contract and queries current pipeline detail; covers required resourceType, pagination validation, unknown pipeline 404, and unavailable external resource behavior. The deprecated base-path list and path-variable detail endpoints return HTTP 410 and `API_DEPRECATED` by default and may be temporarily reopened with `nacos.core.api.compatibility.enabled=true`. |
| `AiResourceImportAdminApiOpenApiITCase` | `GET /v3/admin/ai/import/sources`<br>`POST /v3/admin/ai/import/search`<br>`POST /v3/admin/ai/import/validate`<br>`POST /v3/admin/ai/import/execute` | Covered | Lists enabled managed importer plugins as sanitized sources and runs search/validate/execute flows with fake source data; covers required fields, JSON option parsing, overwrite/skipInvalid flags, unsupported resource/source types, token mismatch, and import result errors. The scenarios that need the default importer plugins (source list, unsupported source/resourceType combinations) are disabled when `nacos.test.plugin.ai-importer.enabled` is `false` (the Native Image workflow); form validation and unknown-source errors run on every server. |
| `PromptAdminApiOpenApiITCase` | `DELETE /v3/admin/ai/prompt`<br>`GET /v3/admin/ai/prompt/list`<br>`GET /v3/admin/ai/prompt/versions`<br>`GET /v3/admin/ai/prompt/governance`<br>`GET /v3/admin/ai/prompt/version`<br>`GET /v3/admin/ai/prompt/version/download`<br>`POST,PUT,DELETE /v3/admin/ai/prompt/draft`<br>`POST /v3/admin/ai/prompt/submit`<br>`POST /v3/admin/ai/prompt/publish`<br>`POST /v3/admin/ai/prompt/force-publish`<br>`POST /v3/admin/ai/prompt/redraft`<br>`POST /v3/admin/ai/prompt/online`<br>`POST /v3/admin/ai/prompt/offline`<br>`PUT /v3/admin/ai/prompt/labels`<br>`PUT /v3/admin/ai/prompt/description`<br>`PUT /v3/admin/ai/prompt/biz-tags`<br>`PUT /v3/admin/ai/prompt/scope` | Partial | Exercises the full functional workflow as the global administrator: prompt draft create/update/delete, submit, reviewing-state repeat-submit idempotency, force-publish, governance, versions, list, metadata, labels, server-managed latest label preservation, publish-parameter compatibility, bizTags, online/offline latest maintenance and draft online/offline rejection, download, legacy compatibility, and delete; covers defaults, search filters, version format, missing params, absent resources, and controlled workflow errors. Scope coverage verifies PUBLIC/PRIVATE round trips in governance/list/runtime reads, same-name prompt isolation across namespaces, missing resources, and missing/invalid scope parameters. Owner coverage verifies governance detail and list return the creator username, including when a permitted non-owner reads a PUBLIC Prompt. Owner/scope/grant list filtering and unreadable-as-not-found across ordinary identities are covered by `AiResourceVisibilityOpenApiITCase` and the account matrix. |
| `SkillAdminApiOpenApiITCase` | `GET,DELETE /v3/admin/ai/skills`<br>`GET /v3/admin/ai/skills/list`<br>`GET /v3/admin/ai/skills/version`<br>`GET /v3/admin/ai/skills/version/download`<br>`POST,PUT,DELETE /v3/admin/ai/skills/draft`<br>`POST /v3/admin/ai/skills/submit`<br>`POST /v3/admin/ai/skills/publish`<br>`POST /v3/admin/ai/skills/force-publish`<br>`POST /v3/admin/ai/skills/redraft`<br>`POST /v3/admin/ai/skills/online`<br>`POST /v3/admin/ai/skills/offline`<br>`PUT /v3/admin/ai/skills/labels`<br>`PUT /v3/admin/ai/skills/biz-tags`<br>`PUT /v3/admin/ai/skills/scope` | Covered | Exercises skill draft/create/update/delete/fork, submit, reviewing-state repeat-submit idempotency, force-publish, metadata, labels, server-managed latest label preservation, publish-parameter compatibility, bizTags, scope, online/offline latest maintenance and draft online/offline rejection, download, list, and delete; covers defaults, search/scope/bizTag filters, version and `SKILL.md` mismatch validation, absent resources, and controlled workflow errors. Also verifies unregistered scope rejection for list and scope updates through `VisibilityScopeAdminApiOpenApiITCase`; registered plugin values are exercised by unit tests. |
| `SkillUploadAdminApiOpenApiITCase` | `POST /v3/admin/ai/skills/upload`<br>`POST /v3/admin/ai/skills/upload/precheck`<br>`POST /v3/admin/ai/skills/upload/batch` | Covered | Uploads single and batch Skill ZIPs as the global administrator; verifies ZIP-and-namespace-only server-side precheck, owner, maximum published version (online or offline), predicted target version, single-code reporting, archive entry paths, distinct `NOT_A_SKILL`/`INVALID_SKILL` results including a lone quote in a description, legacy batch `succeeded`/`failed` fields, and per-item `success`, `errorCode`, and `errorMessage` in `results`; validates overwrite behavior, next version generation, version normalization/fallback, upload-time first-available version-source selection when a higher-priority candidate is occupied, partial batch handling, empty/malformed ZIP, and upload error envelopes. Permission-denied owner and error-code reporting remains covered by the focused service test until a direct multi-identity multipart scenario is added. |
| `AgentSpecAdminApiOpenApiITCase` | `GET,DELETE /v3/admin/ai/agentspecs`<br>`GET /v3/admin/ai/agentspecs/list`<br>`GET /v3/admin/ai/agentspecs/version`<br>`GET /v3/admin/ai/agentspecs/version/meta`<br>`POST,PUT,DELETE /v3/admin/ai/agentspecs/draft`<br>`POST /v3/admin/ai/agentspecs/submit`<br>`POST /v3/admin/ai/agentspecs/publish`<br>`POST /v3/admin/ai/agentspecs/force-publish`<br>`POST /v3/admin/ai/agentspecs/redraft`<br>`POST /v3/admin/ai/agentspecs/online`<br>`POST /v3/admin/ai/agentspecs/offline`<br>`PUT /v3/admin/ai/agentspecs/labels`<br>`PUT /v3/admin/ai/agentspecs/biz-tags`<br>`PUT /v3/admin/ai/agentspecs/scope` | Covered | Exercises AgentSpec draft/create/update/delete/fork, submit, reviewing-state repeat-submit idempotency, force-publish, metadata, version/meta, labels, server-managed latest label preservation, publish-parameter compatibility, bizTags, scope, online/offline latest maintenance and draft online/offline rejection, list, and delete; covers defaults, search/scope filters, version validation, absent resources, and controlled workflow errors. Also verifies unregistered scope rejection for list and scope updates through `VisibilityScopeAdminApiOpenApiITCase`; registered plugin values are exercised by unit tests. |
| `AgentSpecUploadAdminApiOpenApiITCase` | `POST /v3/admin/ai/agentspecs/upload` | Covered | Uploads single and batch AgentSpec ZIPs, validates manifest/resources, overwrite behavior, next version generation, and partial batch handling; covers empty files, `PARSING_DATA_FAILED` for unreadable ZIPs, and distinct `PARAMETER_VALIDATE_ERROR` messages for missing and blank manifests. |

## Config detail schema regression (#15853)

`ConfigHistoryAdminApiOpenApiITCase.testSchemaInCurrentAndHistoricalDetails`
verifies the following workflow against a standalone server:

| Scenario | Expected result |
| --- | --- |
| Publish without schema, then query current detail | `schema` is omitted or JSON null. |
| Publish two different schema/content versions | Current detail returns the latest stored schema. |
| Query history detail and previous version | `schema` belongs to the selected historical content, not the current config. |
| Query an older history record without schema | `schema` is omitted or JSON null. |
| Read historical `extInfo` | Original extension remains available and contains the historical `c_schema`. |
| Publish an explicit empty schema | Current detail preserves the empty string. |

Malformed extension JSON and non-text `c_schema` are covered by `ResponseUtilTest`;
public publish APIs cannot create these legacy/corrupt history records. Existing
required-parameter, missing-history, and identity-mismatch cases remain applicable.

The inherited `ConfigGrayInfo` response also omits `schema` or returns null for beta
configurations; the existing beta and gray query ITs assert this boundary.

## Agent model consolidation

AgentAdminApiOpenApiITCase.testDefaultNamespaceCrudOverviewListAndVersionReads additionally checks raw HTTP JSON after model consolidation: inherited provider/icon metadata remain present, Agent summaries omit extensions and callInterfaces, and Version summaries omit namespaceId/agentName/callInterfaces while preserving author/digest. Existing HTTP field names and scenario status stay unchanged.

### Agent 元数据模型合并（2026-09-14）

Agent Admin 响应移除并列 versionCatalog 和存储式 onlineCnt，在线目录合入 versionInfo；详情/列表 extensions 边界、版本生命周期和标签回归不变。

### Agent 地址模型统一：实施与验收（2026-09-15）

CallInterface → EndpointSet → Endpoint 统一已落地，验收要求见 [测试矩阵](../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_TEST_PLAN.md)，本轮实际执行见 [验证记录](../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_VALIDATION.md)。healthy 注册可写，服务端维护字段忽略；管理 Runtime 读取改为 `callInterface.endpointSets[].endpoints[]`，状态和绑定位于 Endpoint，观察时间位于 Set。旧 A2A wire 不变。以下原有覆盖状态不以编译通过或历史测试数量自动提升。

### 2026-09-15 JSON 门面替换 review

Admin Form 转类型化 Request 改用 JsonUtils/NacosTypeReference；HTTP Form 字段、namespace 传递、公开 SDK Request 和响应结构均未变化。沿用原场景矩阵：非空嵌套定义、空/非法 JSON、默认 namespace、发布后读回及受控错误。执行状态见模型统一验证记录 §7，不能以替换前的 IT 结果替代新实现的验证。


### 2026-09-15 请求整合回归

Agent 管理 Request 迁到 model.agent.admin，HTTP Form 及路径/参数不变；草稿、元数据、标签、版本操作、运行地址、索引和 Artifact 既有场景继续执行。

本轮实际执行状态见 [请求整合验证记录](../../Codex/design/nacos-3.3-client-ai-api/MODEL_REQUEST_VALIDATION.md)。
既有 Covered/Partial/Pending 表示场景覆盖归属，不表示本轮已重新执行；不能引用前轮结果代替本轮验收。

## Agent JSON 注解移除（2026-09-16）

JSON-03/06：声明版本状态不进入存储摘要，运行时返回真实 enabled/healthy/state，管理可选引用字段允许 null，Artifact 对齐新 Schema。

[本轮测试矩阵](../../Codex/design/nacos-3.3-client-ai-api/MODEL_JSON_TEST_MATRIX.md)区分待执行项与实际结果。

### Skill frontmatter response scenarios (#15345)

`SkillUploadAdminApiOpenApiITCase.testCreateAndUploadPreserveEmptyFilesAndMultilineDescription`
covers both draft creation and ZIP upload with a literal multiline description
containing a colon and a zero-byte resource. It checks list/detail description and
frontmatter consistency, version content, and preservation of the empty ZIP entry.

| Scenario | Expected result | Coverage |
| --- | --- | --- |
| Create/update draft | List and detail generate name, description and version from summary state, return cached custom fields, and report `frontMatterTruncated=false` for a complete projection. | `testSkillFrontMatterLifecycle` |
| Bounded custom projection | Resource snapshot excludes reserved fields, prioritizes standard fields, and enforces entry/key/value/serialized-size limits with an explicit truncation flag; complete version metadata remains unchanged. | Service unit tests; standalone IT does not inspect internal metadata rows. |
| Malformed historical metadata | List and detail remain available and return null frontmatter when `ai_resource.ext` is malformed. | Service unit test; standalone IT cannot seed malformed internal metadata through the public API. |
| Online v1 plus editing v2 | List/detail descriptions and frontmatter remain on v1 while saving v2; deleting v2 preserves v1. Last-online offline selects v2 while it is unpublished. | `testSkillFrontMatterLifecycle` |
| Publish v2; offline/online v2 | List switches to v2, falls back to v1, then returns v2 again. | `testSkillFrontMatterLifecycle` |
| No display version (#15949) | Taking the last online v1 offline preserves its correct description, even with a higher offline v2. List/detail have no latest and onlineCnt=0; frontmatter is null. Repeating offline for historical v2 does not replace the retained description; bringing v1 online restores its snapshot. | `testSkillFrontMatterLifecycle` |
| Legacy or mismatched snapshot | Null without per-item reads; no historical repair. | Service unit tests; standalone IT does not inject internal historical database rows. |
| CAS conflict / retry exhaustion | Recompute against the current version; lifecycle operations remain successful and an unmatched snapshot reads as null when best-effort refresh is exhausted. | Service unit tests; deterministic concurrency is not injected through standalone HTTP. |
C11 migration regression uses an isolated released 3.2.4 SDK for historical-wire
mutations and the current SDK for RAD admission/terminal assertions. ARD reads in
`A2aMigrationAdminApiOpenApiITCase` use the explicit Client identity. Normal Admin,
QUIESCING, terminal-marker and restart reports remain separate; see
the SDK scenario and coverage records for final execution.


## Config publish operation messages (#10978)

`ConfigHistoryAdminApiOpenApiITCase#testPublishOperationMessages` and
`ConfigHistoryConsoleApiOpenApiITCase#testPublishOperationMessages` cover a
message on initial API insert and later updates, selected history detail and
previous detail, message omission from history-list responses, a 512-code-point
emoji round-trip, and 513-character rejection with unchanged content/history.

The `unicodeDetail` history-detail read parses the raw response bytes to avoid the
known lossy Apache test-response carrier's secondary encoding when the response
has no charset. The complete Unicode equality assertion remains unchanged. Shared
public HTTP response handling is outside #10978 and is not fixed by this
scenario-local read path.

Unit tests cover whitespace normalization, invalid legacy extensions, snapshot
metadata preservation, RPC/service propagation, and embedded gray history
without messages. Maintainer SDK IT covers formal message-to-history;
Maintainer SDK unit tests cover controlled oversized-input exceptions.
Database-specific transaction fault injection, rolling-version deployments,
independent-console deployment, and interactive UI behavior remain deployment
validation scenarios; test definitions do not imply those environments were run.

`ConfigHistoryAdminApiOpenApiITCase#testGrayPublishDoesNotRecordOperationMessage`
checks that out-of-scope gray publishes omit the message. The Admin case also
verifies successful CAS messages and unchanged history after a stale-md5
conflict. Execution results are reported separately from these scenario
definitions.

## A2A Skill security requirements (#15975, item 2)

Status: Covered = deployed contract verified; Partial = representative scenarios; Pending = no IT.

| API surface / IT class | Covered API operations | Current status | Current/missing coverage |
| --- | --- | --- | --- |
| A2A Admin / `A2aAdminApiOpenApiITCase` | Register and query AgentCard with Skill requirements | Covered | Standard `schemes/list`, OR alternatives, multiple schemes/scopes, independent Card requirements, absent/null/empty values; malformed or flat Skill requirements return HTTP 400. No 0.3 Skill conversion or historical rewrite. |

These scenarios extend the existing A2A Admin surface; surface counts and overall classifications remain unchanged.

## MCP shared configuration

| Scenario | Public assertions | Test |
| --- | --- | --- |
| Draft create, read, replace and clear | YAML comments survive a round trip. An omitted field preserves the current value. A JSON replacement leaves tools unchanged. Blank content removes the field. | `McpAdminApiOpenApiITCase.testSharedConfigOnDraft` |
| Invalid draft | A malformed mapping returns a controlled parameter error and leaves the target name available for creation. | Same case |
