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

# V3 HTTP API Surface

This document describes the current v3 HTTP API coverage. It complements
[HTTP API Spec](api-spec.md), which defines the design rules. Endpoint
authorization follows the [HTTP Authorization Spec](authorization-spec.md), and
response shape follows the [Response And Error Spec](response-error-spec.md).

## 1. Scope

This document covers HTTP endpoints whose paths start with one of the following
v3 prefixes after the Nacos web context path:

| Prefix | API type | Primary users | Current auth scope |
| --- | --- | --- | --- |
| `/v3/client` | Open API | SDKs and custom clients | `ApiType.OPEN_API` |
| `/v3/admin` | Admin API | operators and maintainer tooling | `ApiType.ADMIN_API` |
| `/v3/console` | Console API | Nacos console UI backend calls | `ApiType.CONSOLE_API` |
| `/v3/auth` | Auth plugin API | plugin-provided auth and bootstrap APIs | [default auth plugin](../auth/default-auth-plugin-spec.md) |

This document does not cover:

- v1/v2 compatibility APIs, which are externalized to
  [nacos-api-legacy-adapter](https://github.com/nacos-group/nacos-api-legacy-adapter);
- gRPC request and response contracts;
- internal cluster APIs that are not exposed as v3 HTTP controllers;
- the AI Registry adaptor API, which has a separate compatibility surface.

## 2. Current Source Of Truth

The v3 HTTP behavior is currently defined by these source locations:

| Area | Code source |
| --- | --- |
| Admin core | `core/src/main/java/com/alibaba/nacos/core/controller/v3` |
| Admin config | `config/src/main/java/com/alibaba/nacos/config/server/controller/v3` |
| Admin naming | `naming/src/main/java/com/alibaba/nacos/naming/controllers/v3` |
| Admin AI | `ai/src/main/java/com/alibaba/nacos/ai/controller` |
| Console | `console/src/main/java/com/alibaba/nacos/console/controller/v3` |
| Auth v3 | `plugin-default-impl/nacos-default-auth-plugin/src/main/java/.../controller/v3` |
| Path constants | `Commons`, config `Constants`, naming `UtilsAndCommons`, AI `Constants`, `AuthConstants` |

The corresponding website source files are:

- `admin/admin-api.md`
- `admin/console-api.md`
- `user/open-api.md`

## 3. Current API Families

This section captures current implemented families. Counts are a script-assisted
inventory of Spring mappings in `src/main/java` and should be used as a review
guide, not as a final OpenAPI export.

| Family | Approx. mappings | Methods | Notes |
| --- | ---: | --- | --- |
| `/v3/client/cs/config` | 1 | GET | Query config for custom HTTP clients. |
| `/v3/client/ns/instance` | 3 | GET, POST, DELETE | Register, heartbeat, deregister, and list service instances. |
| `/v3/client/ai/resources` | 1 | GET | Protocol-neutral cross-resource Search. |
| `/v3/client/ai/prompt` | 2 | GET | Runtime prompt query and Search. |
| `/v3/client/ai/skills` | 3 | GET | Runtime skill metadata query, zip download, and Search. |
| `/v3/client/ai/agentspecs` | 2 | GET | Runtime AgentSpec get and search. |
| `/v3/client/ai/mcp` | 6 | GET, POST, PUT, DELETE | MCP Search, serving query, compatibility release, Runtime Endpoint publication, and heartbeat. |
| `/v3/admin/core/*` | 25 | GET, POST, PUT, DELETE | Loader, cluster, ops, namespace, state, plugin. |
| `/v3/admin/cs/*` | 25 | GET, POST, PUT, DELETE | Config CRUD, history, listener, capacity, metrics, ops. |
| `/v3/admin/ns/*` | 29 | GET, POST, PUT, DELETE | Service, instance, client, cluster, health, ops. |
| `/v3/admin/ai/*` | 104 | GET, POST, PUT, DELETE | MCP, A2A, Agent, Prompt, Skill, AgentSpec, Pipeline. |
| `/v3/console/core/*` | 7 | GET, POST, PUT, DELETE | Cluster and namespace console operations. |
| `/v3/console/cs/*` | 17 | GET, POST, DELETE | Config and history console operations. |
| `/v3/console/ns/*` | 11 | GET, POST, PUT, DELETE | Naming console service and instance operations. |
| `/v3/console/ai/*` | 82 | GET, POST, PUT, DELETE | Console AI management, imports, lifecycle, pipelines. |
| `/v3/console/copilot/*` | 6 | GET, POST | Config plus SSE copilot operations. |
| `/v3/auth/user` | 7 | GET, POST, PUT, DELETE | User login and management in default auth plugin. |
| `/v3/auth/role` | 4 | GET, POST, DELETE | Role management in default auth plugin. |
| `/v3/auth/permission` | 4 | GET, POST, DELETE | Permission management in default auth plugin. |
| `/v3/auth/visibility` | 2 | POST, DELETE | Plugin-owned visibility grant management in default auth plugin. |

## 4. Open API Implemented Behavior

Implemented Open API surface:

| Endpoint | Behavior |
| --- | --- |
| `GET /v3/client/cs/config` | Query a single config. It does not provide HTTP long polling. |
| `POST /v3/client/ns/instance` | Register an instance, or send heartbeat when `heartBeat=true`. |
| `DELETE /v3/client/ns/instance` | Deregister an instance. Missing instance is still successful. |
| `GET /v3/client/ns/instance/list` | List enabled instances for a service. Disabled instances are filtered out. |
| `GET /v3/client/ai/resources/search` | Search current visible Agent, AgentSpec, Skill, Prompt, and MCP resources through one cursor-based facade. |
| `GET /v3/client/ai/prompt` | Query prompt by version, label, or latest. |
| `GET /v3/client/ai/prompt/search` | Search current visible Prompts with numbered pagination. |
| `GET /v3/client/ai/skills/info` | Query one online Skill's runtime metadata without the ZIP body. |
| `GET /v3/client/ai/skills` | Download online skill package as a zip response. |
| `GET /v3/client/ai/skills/search` | Search current visible Skills with numbered pagination. |
| `GET /v3/client/ai/agentspecs` | Query AgentSpec by version, label, or latest. May allow anonymous access. |
| `GET /v3/client/ai/agentspecs/search` | Search enabled AgentSpecs for runtime use. |
| `GET /v3/client/ai/mcp/search` | Search current visible MCP servers with protocol and capability filters. |

## 5. Admin API Implemented Behavior

Admin APIs are operator-oriented and default to `ApiType.ADMIN_API`. The standard
Nacos 3.x Admin API uses the `/v3/admin/*` path. v1/v2 Admin APIs have been
removed from the current Nacos main distribution, and new integrations should
migrate to the v3 Admin API. If v1/v2 Admin APIs are still required during
migration, use the
[nacos-api-legacy-adapter](https://github.com/nacos-group/nacos-api-legacy-adapter)
approach and follow the
[Compatibility And Deprecation Spec](../design/compatibility-deprecation-spec.md).
`nacos.core.auth.admin.enabled` only controls whether Admin API authentication is
enabled; it is not a legacy Admin API compatibility switch.

Current modules:

- `core`: connection loader, cluster node data, Raft and ID ops, namespace,
  plugin, and server state.
- `cs`: config CRUD, metadata, batch operations, history, listener, capacity,
  metrics, and ops.
- `ns`: service, instance, cluster, health, client, and naming ops.
- `ai`: MCP, A2A, Agent, Prompt, Skill, AgentSpec, and Pipeline management.

Implemented behavior to document more explicitly:

- Naming service creation creates persistent service metadata.
- Open naming instance heartbeat uses the same `POST /v3/client/ns/instance`
  endpoint and returns `INSTANCE_NOT_FOUND` when re-registration is needed.
- Config query decrypts encrypted content before returning Admin API detail.
- Config publish encrypts content when no encrypted data key is supplied and the
  configured encryption handler applies.
- AI Prompt contains deprecated compatibility endpoints and newer lifecycle
  endpoints in the same controller.
- Agent management exposes definition CRUD, bounded Agent and Version reads,
  draft and Version lifecycle operations, custom labels, and read-only Runtime
  Endpoint snapshots under `/v3/admin/ai/agents`. Omitted or blank
  `namespaceId` is normalized to `public`.
- Plugin detail returns the current effective plugin config in its existing
  `config` field and may add value metadata such as source and overridden state
  without changing existing fields.
- Plugin config update keeps full override map replacement semantics. Runtime
  updates reject restart-effective changes, including removal by omission, and
  preserve a masked sensitive input only from the same target source. If that
  source has no value, the masked item is ignored instead of creating an
  override. An accepted source update that fails during plugin apply returns an
  explicit server error and is not automatically rolled back.

## 6. Console API Implemented Behavior

Console APIs serve the Nacos web console and are not the same stability surface
as Open APIs. They default to `ApiType.CONSOLE_API` and often use console-specific
resource names, `ONLY_IDENTITY`, or UI-oriented response models.
Console deployment, UI, and handler boundaries are defined by the
[Console Spec](../console/console-spec.md).

Console API modules mirror Admin modules where the UI needs them:

- server state and health;
- core cluster, namespace, and plugin;
- config and history;
- naming service and instance;
- AI resources and copilot.

Console API docs should avoid presenting console-only endpoints as recommended
automation APIs. Automation users should prefer Admin APIs unless a feature is
intentionally console-only.

`GET /v3/console/ai/mcp/importToolsFromMcp` is a console-only helper that opens
an outbound connection from the Console process. Public targets are allowed by
default, private or local targets require the operator-owned
`nacos.console.ai.mcp.import.allowed-private-addresses` IP/CIDR allowlist, and
operators may disable the helper with `nacos.console.ai.mcp.import.enabled`.

## 7. Auth API Implemented Behavior

The v3 auth API lives in the default auth plugin, not in core:

```text
/v3/auth/user
/v3/auth/role
/v3/auth/permission
/v3/auth/visibility
```

Implemented behavior:

- user management supports create, delete, password update, login, list, and
  search.
- role management supports add, delete, list, and search.
- permission management supports add, delete, and list.
- visibility grant management supports grant and revoke for explicit
  resource visibility access.
- first-admin bootstrap is implemented by `POST /v3/auth/user/admin`.

The default auth plugin is shipped with Nacos, so its v3 auth endpoints should
follow the Nacos HTTP API rules and the
[Auth Plugin Spec](../auth/auth-plugin-spec.md).

## 8. Approved Agent/RAD Surface

The following paths are the approved Experimental surface from the
[Agent API Spec](../ai/agent-api-spec.md). The Admin management paths are part
of the implemented inventory and controller counts in Section 3. Client
transport bindings and the Console facade remain target surfaces until their
controllers, authorization, transport bindings, and tests are implemented.

Client target paths:

| Method | Path | Contract |
| --- | --- | --- |
| GET | `/v3/client/ai/agents/search` | Search the Agent catalog. |
| GET | `/v3/client/ai/agents` | Discover one Agent, with an optional discovery filter. |
| POST | `/v3/client/ai/agents/endpoints` | Replace the current publisher's complete runtime Endpoint batch. |
| DELETE | `/v3/client/ai/agents/endpoints` | Remove the current publisher's whole runtime Endpoint publication identified by a JSON body. |
| PUT | `/v3/client/ai/agents/endpoints/heartbeat` | Refresh one HTTP publisher client's liveness. |

Admin paths use the implemented `/v3/admin/ai/agents` prefix. Console target
paths use `/v3/console/ai/agents`; Console is a UI facade over the same relative
management contract.

| Relative path | Methods | Contract |
| --- | --- | --- |
| *(base path)* | GET, PUT, DELETE | Read or update Agent metadata, or delete an Agent definition. |
| `/list` | GET | List Agent summaries. |
| `/versions` | GET | List Version summaries. |
| `/version` | GET | Read one exact Version definition. |
| `/runtime-endpoints` | GET | Read one complete, non-paged runtime Endpoint snapshot. |
| `/draft` | POST, PUT, DELETE | Create a new draft (and metadata when absent), update current draft content, or delete a draft. |
| `/submit` | POST | Submit a draft. |
| `/publish` | POST | Publish a reviewed Version. |
| `/force-publish` | POST | Perform an audited Pipeline bypass. |
| `/redraft` | POST | Return a reviewed Version to draft. |
| `/online` | POST | Bring an offline Version online. |
| `/offline` | POST | Take an online Version offline. |
| `/labels` | PUT | Update custom Version labels. |
| `/scope` | PUT | Change Agent Resource visibility between `PUBLIC` and `PRIVATE`, preserving Version and Runtime state. |

The target does not add Client HTTP Watch or Endpoint-list GET APIs. Watch and
push use the negotiated gRPC binding; runtime inspection uses the Admin or
Console `/runtime-endpoints` path.

## 9. Approved MCP Lifecycle Surface

The following paths are the Experimental management surface implemented from
the [MCP Server Spec](../ai/mcp-server-spec.md). They are available only after
the one-way MCP management authority reaches `LIFECYCLE_MANAGED`; before that
cutover, a valid request fails with `RESOURCE_CONFLICT` and does not mutate
legacy MCP state.

Admin uses `/v3/admin/ai/mcp`; Console uses `/v3/console/ai/mcp` as a UI facade
over the same relative lifecycle contract:

| Relative path | Methods | Contract |
| --- | --- | --- |
| `/versions` | GET | List bounded MCP Version metadata and lifecycle status. |
| `/version` | GET | Read one exact Version content and metadata. |
| `/draft` | POST, PUT, DELETE | Create a draft, update only the current draft, or delete it. |
| `/submit` | POST | Submit a draft through the ordinary publish Pipeline. |
| `/publish` | POST | Publish a reviewed Version. |
| `/force-publish` | POST | Perform an audited administrative Pipeline bypass. |
| `/redraft` | POST | Return a reviewed Version to draft. |
| `/online` | POST | Bring an offline Version online and make it latest. |
| `/offline` | POST | Take an online Version offline and repair latest when needed. |
| `/labels` | PUT | Update custom labels while ignoring a client-provided `latest`. |
| `/status` | PUT | Enable or disable the MCP Resource without changing Version states. |
| `/scope` | PUT | Change the MCP Resource visibility between `PUBLIC` and `PRIVATE`. |

All routes use form/query parameters. The common identity fields are
`namespaceId` (optional, default `public`), required `mcpName`, and, except for
`/versions`, `/labels`, `/status`, and `/scope`, required exact `version`. `/versions` additionally
accepts optional `status` plus bounded `pageNo` and `pageSize`.

`POST` and `PUT /draft` additionally accept required JSON
`serverSpecification` and optional JSON `toolSpecification`,
`resourceSpecification`, and `endpointSpecification`. The outer `mcpName` and
`version` are canonical. Repeated name or Version fields in
`serverSpecification` must match them, and `serverSpecification.id` is
rejected. `/labels` accepts a JSON string map; blank input clears custom labels
while preserving server-managed labels. `/status` requires boolean `enabled`;
`/scope` requires a case-insensitive `PUBLIC` or `PRIVATE` value.

Version list results use `Page<McpServerVersionSummary>`. Exact reads and
draft writes return `McpServerVersionDetail`, including lifecycle metadata
and Server/Tools/Resources content without the internal MCP ID. The detail also
projects the resource status, owner, scope, writable flag, labels, editing/reviewing pointers,
and online Version count needed by lifecycle-aware management clients. Lifecycle
commands return the resulting summary, draft deletion returns an empty success
result, and label replacement returns the effective label map.

Existing MCP create/update/delete paths and parameter shapes remain
compatibility-only direct-online facades. They are not copied into the new
lifecycle forms. In particular, same-Version content overwrite remains
available only through the historical update route.

New lifecycle forms identify a Resource with `namespaceId + mcpName` and a
Version with the additional exact `version`; they do not add `mcpId`.
Historical Admin, Console, and Maintainer HTTP inputs that already accept
`mcpId` remain deprecated compatibility fields. The server resolves them
through `AiResource.ext`, verifies a simultaneously supplied name, and enters
the same name-based authorization and lifecycle service. Existing response ID
fields remain wire-compatible.

The MCP Client HTTP binding uses `/v3/client/ai/mcp`:

| Method | Path | Contract |
| --- | --- | --- |
| GET | `/v3/client/ai/mcp/search` | Existing current MCP Search facade. |
| GET | `/v3/client/ai/mcp` | Query the latest published or one exact serving Version by `namespaceId + mcpName (+ version)`. |
| POST | `/v3/client/ai/mcp` | Form release; omitted or false `createDraft` is direct-online, while true creates a lifecycle draft only. |
| POST | `/v3/client/ai/mcp/endpoints` | Register the current HTTP Client's Runtime Endpoint using a literal IP address and a port in `1..65535`. |
| DELETE | `/v3/client/ai/mcp/endpoints` | Deregister the current HTTP Client's matching Runtime Endpoint using the same validated identity. |
| PUT | `/v3/client/ai/mcp/endpoints/heartbeat` | Refresh the shared AI HTTP Client and all of its Publishers. |

All writes use form/query binding. `serverSpecification`, `toolSpecification`,
`resourceSpecification`, and `endpointSpecification` are JSON string fields,
not a JSON request body. Stateful Endpoint paths require the stable
`X-Nacos-Client-Id` and `Request-Module: AI` headers. Query may carry the Client
id to renew an existing Client only. No new top-level `mcpId` input is added.

In an embedded or standalone Console process, the Console facade delegates to
the same lifecycle application service as Admin. Console-only remote deployment
requires the typed Maintainer lifecycle transport planned by the next MCP
governance stage; until that transport is present, these new Console lifecycle
routes return `API_FUNCTION_DISABLED` in remote mode rather than falling back
to a legacy or ID-based write path.

## 10. Documentation Gap Notes

This is not a bug list. It records places where the current documentation and
code appear to describe different surfaces.

- Admin AI Prompt lifecycle: code adds `/governance`, `/version`, `/draft`,
  `/submit`, `/publish`, `/force-publish`, `/online`, `/offline`, `/labels`,
  `/description`, `/biz-tags`, and `/scope`; docs mostly cover legacy `/detail`,
  `/label`, `/metadata`, plus list and versions.
- Console AI Prompt lifecycle: console code mirrors the Admin lifecycle under
  `/v3/console/ai/prompt`; docs mostly cover legacy `/detail`, `/label`, and
  `/metadata`.
- Pipeline list/detail: code exposes `/v3/*/ai/pipelines/list`, `/detail`, and
  `/{pipelineId}`; docs show `/v3/*/ai/pipelines` and `/{pipelineId}`.
- Force publish: code has `POST /force-publish` for Prompt, Skill, and
  AgentSpec; docs do not consistently describe the privileged operation.
- AgentSpec version meta: code has `GET /v3/admin/ai/agentspecs/version/meta`;
  it is not documented in the admin API doc.
- Auth v3: code exposes `/v3/auth/user`, `/role`, `/permission`, and
  `/v3/auth/visibility`; the three website API files do not cover this API
  surface.
- Config Open API exception handling: `ConfigOpenApiController` lacks
  `@NacosApi` while most v3 controllers have it; Open API docs assume unified
  response.
- Config and Naming exception handlers: Config and Naming still have historical
  module-level `ControllerAdvice` classes that may return plain text error
  bodies. They should converge to `NacosApiExceptionHandler` for v3 APIs.

## 11. Deprecated Compatibility Notes

Some v3 AI APIs were released before this spec existed and were later replaced by
clearer lifecycle or REST-style APIs. These old endpoints should be treated as
deprecated compatibility APIs:

- AI Prompt legacy endpoints such as `/detail`, `/label`, and `/metadata`.
- Pipeline legacy REST-style endpoints that do not match the current `/list` and
  `/detail` shape.

Compatibility endpoints may remain available for a transition period, but the
user-facing documentation should describe the new APIs as the primary contract.
Deprecated endpoints should be documented only in compatibility sections with
migration guidance, following the
[Compatibility And Deprecation Spec](../design/compatibility-deprecation-spec.md).

The legacy Pipeline base-path list and path-variable detail endpoints, together
with `POST /v3/console/ai/mcp/import/{validate|execute}`, are disabled by default.
They return HTTP `410 Gone` with `API_DEPRECATED`. Operators may temporarily
reopen all explicitly gated v3 compatibility endpoints with
`nacos.core.api.compatibility.enabled=true`. The former
`nacos.ai.resource.import.legacy-mcp-api-enabled` property is no longer read.
