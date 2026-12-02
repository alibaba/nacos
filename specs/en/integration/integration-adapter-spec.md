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

# Integration And Adapter Spec

This document defines the shared rules for optional Nacos integration and
adapter modules. It covers integration modules that expose external protocols,
consume external resource sources, or provide console-side assistant workflows.

The AI Registry adaptor has a dedicated
[AI Registry Adaptor Spec](../ai/ai-registry-adaptor-spec.md). This document
links to it but does not redefine the MCP registry, skills.sh, or other AI
Registry protocol compatibility surfaces.

## 1. Positioning

An integration adapter translates between an external system/protocol model and
a Nacos canonical domain model. It is not the owner of the Nacos domain
semantics.

Adapter responsibilities:

- expose external protocol-shaped read APIs or push streams;
- project external resources into Nacos resources when an integration is a
  source of truth;
- provide optional assistant or management workflows on top of existing Nacos
  domains;
- document enablement, authentication, response shape, and failure boundaries.

Adapters must not create new Config, Naming, AI, security, or plugin semantics
outside the owning domain specs.

## 2. General Rules

- Canonical Nacos behavior remains defined by the domain specs, not by adapter
  response payloads or route conventions.
- External-shaped APIs may intentionally avoid the v3 `Result<T>` wrapper when
  the external protocol requires another response shape.
- Adapters that introduce unauthenticated endpoints, broad data exposure, or
  additional ports should be opt-in.
- Adapter failures must be isolated from core domain mutations unless the
  owning domain explicitly documents the adapter as a source-of-truth writer.
- Bidirectional or ingest adapters must document ownership, reconciliation,
  idempotency, and deletion behavior.
- Adapter auth, visibility, and exception handling must be explicit. A
  plugin-like exception handler is acceptable for an external protocol surface,
  but it must not redefine the v3 HTTP API error model.
- Compatibility and removal decisions follow the
  [Compatibility And Deprecation Spec](../design/compatibility-deprecation-spec.md).

## 3. Current Integration Modules

| Module | Status | Direction | Canonical owner |
| --- | --- | --- | --- |
| Prometheus service discovery | Optional adapter | Nacos Naming to Prometheus SD JSON | [Naming Specs](../naming/README.md) |
| CMDB compatibility | Compatibility integration | External CMDB labels to Nacos lookup/filtering paths | [Naming Specs](../naming/README.md) |
| Istio adapter | Optional adapter | Nacos Naming to Istio MCP/xDS resources | [Naming Specs](../naming/README.md) |
| K8s Sync | Optional ingest adapter | Kubernetes Service/Endpoints to Nacos Naming | [Naming Specs](../naming/README.md) |
| Copilot console integration | Optional console assistant | Console workflows to LLM assistant services | [Console Spec](../console/console-spec.md), [AI Registry Specs](../ai/README.md) |
| AI Registry adaptor | Optional protocol adapter | Nacos AI Registry to external AI registry protocols | [AI Registry Adaptor Spec](../ai/ai-registry-adaptor-spec.md) |

## 4. Prometheus Service Discovery

The `prometheus` module exposes Prometheus service-discovery payloads derived
from Naming service and instance data.

Current enablement and surface:

- enabled by `nacos.prometheus.metrics.enabled=true`;
- exposes `/prometheus`,
  `/prometheus/namespaceId/{namespaceId}`, and
  `/prometheus/namespaceId/{namespaceId}/service/{service}`;
- returns Prometheus-compatible JSON, not Nacos v3 `Result<T>`.

Rules:

- Prometheus service discovery is a read-only projection of Naming data.
- The payload shape follows Prometheus discovery expectations and must not be
  used as the canonical Naming API.
- When Nacos auth is enabled, the Prometheus module adds dedicated Basic
  authentication and authorization filters for the Prometheus route.
- `PrometheusApiExceptionHandler` is allowed as an adapter-specific exception
  handler because this surface is not a v3 HTTP API. It must not be copied into
  ordinary Nacos domain controllers.

## 5. CMDB Compatibility

The `cmdb` module provides a compatibility integration around external CMDB
labels and entity lookups. It includes the `CmdbReader` and `CmdbWriter` SPIs,
local loading tasks, and an operational lookup route under `/v1/cmdb/ops/label`.

Rules:

- CMDB labels are optional external metadata. They are not the canonical Naming
  service, instance, or cluster metadata model.
- New Naming selector or filtering behavior must not depend on CMDB as the
  standard path.
- CMDB integrations should remain compatibility-oriented unless a later Naming
  spec promotes a new resource model.

## 6. Istio Adapter

The `istio` module maps Nacos Naming resources into Istio MCP and xDS resource
streams.

Current enablement and surface:

- module loading is gated by `nacos.extension.naming.istio.enabled=true`;
- the module requires Naming or microservice function mode;
- the dedicated gRPC server is gated by `nacos.istio.mcp.server.enabled`;
- `nacos.istio.mcp.server.port` defaults to `18848`;
- the module generates Istio resources such as ServiceEntry-derived MCP/xDS
  payloads from Nacos service information.

Rules:

- Nacos service and instance semantics remain defined by Naming specs.
- Istio MCP/xDS response shape follows Istio and Envoy protocol expectations.
- The initial and subsequent snapshots used for Istio MCP/xDS streams must use
  the configured Istio settings when generating resources, including on the
  first connection before any later Naming change event.
- An instance registration or deregistration must refresh
  the Istio view after the corresponding Naming publisher index is updated.
- Service change events also refresh the Istio view for client release, health,
  and instance metadata changes; service metadata changes remain subscribed.
- The adapter must tolerate Naming changes through debounce and push behavior
  without becoming the authoritative Naming store.
- Port exposure, auth, and network placement must be documented by deployment
  docs when this adapter is enabled.

## 7. K8s Sync

The `k8s-sync` module projects Kubernetes Service and Endpoints resources into
Nacos Naming resources.

Current enablement and behavior:

- enabled by `nacos.k8s.sync.enabled=true`;
- can run inside a Kubernetes cluster, or outside the cluster with
  `nacos.k8s.sync.outsideCluster=true` and `nacos.k8s.sync.kubeConfig`;
- uses Kubernetes informers for all namespaces;
- creates Nacos services in `DEFAULT_GROUP`;
- creates persistent Nacos instances with `ephemeral=false`.

Rules:

- Kubernetes is the upstream source for this adapter path. Nacos stores a
  projected Naming view.
- Updates must be idempotent because Kubernetes informers can replay add,
  update, and delete events.
- Delete handling must remove projected Nacos instances/services owned by the
  Kubernetes resource.
- Operators must not mix manual ownership of the same projected service without
  a clear reconciliation rule.

## 8. Copilot Console Integration

The `copilot` module provides console assistant workflows for prompt debugging,
prompt optimization, skill generation, and skill optimization.

Current enablement and surface:

- auto-configuration is enabled by default unless
  `nacos.copilot.enabled=false`;
- the module is not loaded when `nacos.deployment.type=server`;
- console routes are under `/v3/console/copilot/*`;
- stream operations use server-sent events rather than the ordinary JSON
  response wrapper;
- LLM access is served by the deployment model connections configured under
  `nacos.copilot.connections.<name>.*`, falling back to the `legacy` connection
  mapped from declared `nacos.copilot.apiKey`, `nacos.copilot.model`, stored
  legacy fields, or `COPILOT_API_KEY` when no deployment connection is usable;
  without a real legacy declaration, no synthetic `legacy` connection or
  deprecation warning is created;
- `nacos.copilot.selectedConnection` names the connection selected in the
  console;
- AgentScope Studio is configured through `nacos.copilot.studioUrl` and
  `nacos.copilot.studioProject`.

The effective configuration is resolved field by field from three inputs, each
captured once per refresh: the deployment configuration, `copilot-config.json`,
and pure built-in defaults (not a deployment-bound properties bean). A global
field the deployment configuration declares overrides the stored value, which
overrides the default. The deployment-declared credential and selection are also
reported with their source, so the console can
tell a deployment value from a stored one. An existing `copilot-config.json` from
an older installation therefore does not hide values explicitly set in the new
deployment configuration.

String fields are three-state. A field absent from a source is inherited from
the next lower source. A field declared as `null`, an empty string, or a
whitespace-only string clears the value and blocks every lower source. `false`
and `0` are real values, and type and required-field checks still apply. The
stored document is read as raw JSON, so a field it does not contain is not
confused with a field it clears, and a clear is never expressed by dropping the
declaration, which would let the old value return. A stored JSON `null` clear is
retained through unrelated saves. Settings, the connection table, and their
sources are published together in one snapshot.

Upgrade impact: blank deployment placeholders now clear values rather than
inherit stored values. The legacy credential priority is now deployment, stored,
then environment, instead of environment first. Review existing placeholders
and credentials before upgrading.

`nacos.copilot.selectedConnection` follows the same three-state rule: a blank
deployment value now clears the selection so routing uses `Automatic`, instead
of leaving the stored selection in effect as in the previous release. The
connection table is merged independently by connection source: a deployment
connection replaces the connection with the same normalized name as a complete
definition and does not inherit any stored or legacy field.

Model connection rules:

- Deployment connections use the `nacos.copilot.connections.<name>` prefix with
  `providerId`, `model`, `apiKey`, `baseUrl`, `endpointPath`, `displayName`,
  `enabled`, `stream`, `enableThinking`, and `options`; `<name>` is the
  connection name, and `legacy` is the name of the connection built from the
  deprecated configuration, which a deployment connection with the same name
  replaces.
- Connection names follow Spring's relaxed key rules: `Prod-Qwen`, `PROD-QWEN`,
  `prod-qwen`, `prodqwen`, and `prod_qwen` identify the same connection, because Spring
  adapts all of them to one configuration key. Connection identity, lookup, and selection
  use that same equivalence: trim, lower-case with `Locale.ROOT`, and ignore dashes. The
  displayed and stored name keeps the first spelling discovered in source priority order.
  A name is one configuration-key element; declarations containing dots or non-ASCII
  characters cannot be resolved by Spring and are ignored.
- When one connection is declared under several spellings, the spellings belong to the
  same configuration block and their fields merge into one connection; no spelling is
  selected over another and no spelling's fields are dropped.
- Fields inside a connection block follow Spring's precedence: JVM system properties over
  environment variables, and environment variables over property files. The
  environment-variable spelling replaces dots and hyphens with underscores, for example
  `NACOS_COPILOT_CONNECTIONS_PROD_QWEN_MODEL` and
  `NACOS_COPILOT_CONNECTIONS_PROD_QWEN_API_KEY`; an explicit empty value at a higher
  precedence blocks lower values. This applies to keys only: model, credential, and
  selection values are used verbatim, without relaxed conversion.
- Connections are merged by source: a deployment connection replaces the deprecated
  connection with the same name; for any reader that still returns duplicate connections
  the aggregator keeps the first one and reports it.
- Selection order is the connection named by
  `nacos.copilot.selectedConnection`, then the first available deployment
  connection, then the first available `legacy` connection. Connections are
  ordered by priority and then by name, so ties within a source resolve
  deterministically.
- Every connection is validated at load time: `providerId` and `model` are
  required; the `legacy` credential order is deployment, stored, then
  `COPILOT_API_KEY`. An explicit clear at the highest declaring source blocks
  every lower source; a stored clear cannot erase a deployment credential.
  A cleared credential makes the connection unavailable instead of
  leaving the provider's own environment fallback in charge; the provider
  prefix is checked with `canResolve` before a `resolve` probe reports
  construction errors; an explicit `baseUrl` must use https and resolve to a
  public address unless its host matches `nacos.copilot.base-url.allowlist`.
- A connection that fails validation is only marked unavailable with its
  diagnostic reason; other connections keep serving. Upstream provider
  diagnostics are preserved verbatim rather than replaced by a generic error.
- When the effective `enabled` flag is false, Copilot rejects new requests, so
  routing reports no active connection while the connection table stays
  available for management.
- Connection fields are read from the deployment configuration at runtime only;
  writing the same fields into `copilot-config.json` through the generic
  configuration API does not override a deployment connection.
- Refresh applies only to the current node; saving through one console does not
  implicitly refresh other consoles. Nodes need the same connection configuration
  and provider dependencies, plus aligned storage server, namespace, and read/write
  permissions. Sharing stored configuration alone does not synchronize runtime
  snapshots.

Example:

```properties
nacos.copilot.connections.prod-qwen.providerId=dashscope
nacos.copilot.connections.prod-qwen.model=qwen-max
nacos.copilot.connections.prod-qwen.apiKey=<api-key>
nacos.copilot.selectedConnection=prod-qwen
```

Configuration refresh rules:

- A merged deployment publishes `ServerConfigChangeEvent` when the
  configuration file changes; Copilot subscribes and re-binds
  `nacos.copilot.*`, so the connection table, `selectedConnection`, `enabled`,
  and the other deployment fields all apply.
- A `selectedConnection` that is missing, disabled, or unavailable falls back
  to the default selection order and is reported with a warning on the
  refresh.
- A pure console deployment does not watch the configuration file and requires
  a restart.
- Keys removed while the process runs are not visible to a refresh and require a
  restart; environment variables do not trigger a refresh.

Console configuration API rules:

- `GET /v3/console/copilot/config` returns the editable stored fields (`model`,
  `studioUrl`, `studioProject`, `selectedConnection`), the effective
  `effectiveSelectedConnection` with its `selectedConnectionSource`, the
  sanitized connection list, and the routed `activeConnection`, which is `null`
  when Copilot is disabled or no usable connection exists. Each connection
  exposes `name`, `providerId`, `displayName`, `model`, `source`, `enabled`,
  `available`, `unavailableReason`, `apiKeyConfigured`, and `actualSource`; the
  stored api key is returned masked, and neither the credential nor the value
  behind `actualSource` appears in the connection metadata. `actualSource` is
  `ENVIRONMENT` when the `legacy` connection resolved its key from
  `COPILOT_API_KEY`, `DEPLOYMENT` when the key is declared in the deployment
  configuration, `CONSOLE` when it comes from the stored console value, and
  `null` when the connection has no credential.
- `selectedConnectionSource` is `DEPLOYMENT` when the deployment configuration
  declares `nacos.copilot.selectedConnection`, `STORED` when the effective
  selection is the stored console value, and `NONE` when no selection is
  configured. Deployment configuration wins over the stored value, so a
  selection saved through the console remains stored but does not take effect
  while the deployment declares one; the same applies to `Automatic`, which
  clears the stored selection but cannot override the deployment value. The
  API reports the effective selection and its origin so the console can explain
  this state instead of presenting a saved value as if it were in use. A blank
  or whitespace-only deployment value is a clear, so the selection becomes
  `Automatic` and the stored selection is no longer effective; the effective
  source stays `NONE` because no connection is selected.
- `POST /v3/console/copilot/config` accepts only `apiKey`, `model`, `studioUrl`,
  `studioProject`, and `selectedConnection`; other fields are ignored. A field
  absent from the request keeps its stored value, and only the submitted fields
  are patched into the stored document; absent fields are not backfilled from
  deployment values or defaults. The console form submits only the legacy fields the
  user edited, so an untouched form never persists loaded defaults or masked
  placeholders as new declarations.
- The api key is three-state: absent or masked keeps the stored key, a non-blank
  value replaces it, and a blank value clears a stored key and marks the
  `legacy` connection so it no longer falls back to `COPILOT_API_KEY`. A blank
  value without a stored key is a no-op, so an untouched legacy console form
  does not start blocking the environment. An explicit deployment
  `nacos.copilot.apiKey` still applies through the regular precedence.
- `selectedConnection` is trimmed before it is stored; an empty value persists a
  JSON `null` clear declaration for `Automatic`, retained through unrelated saves.
  Routing uses the default order unless deployment declares a selection. A
  non-empty value must name an existing, enabled, and available connection: the
  declared connection name is
  stored, and a selection that does not exist, is disabled, or is unavailable is
  rejected with HTTP 400 instead of being saved.
- Selection validation reads the connection table of the last applied refresh, so
  the check itself performs no provider probe or DNS lookup. The refresh
  triggered by the published configuration still runs synchronously on the
  request thread before the response, and connection validation during that
  refresh can resolve an explicit `baseUrl`; the save request as a whole is
  therefore not free of availability-check I/O. It also waits for Studio
  initialization when applicable. A request that both adds a
  credential and selects the `legacy` connection is rejected until the
  credential is saved and a refresh marks that connection usable, so the
  console submits these as two requests. Clearing a credential together with
  the same selection remains a valid configuration update and takes effect on
  the following refresh. A save returns after the refresh triggered by the
  published configuration, so `GET` reports the resulting table; there is no
  pending-validation state. Asynchronous save/validation and a `configValid`
  migration remain deferred to Step5; `available` and `unavailableReason` remain
  the current API contract.
- An unreadable or invalid stored JSON object returns HTTP 503 / `SERVER_ERROR`
  on reads and rejects saves before writing, without credential details or
  fabricated defaults. JSON followed by trailing content is invalid.
- A save validates the patch, reads the stored document, persists only the patched
  fields with a conditional update or guarded first create, then resolves and
  atomically activates the new snapshot before returning success. A read failure
  before persistence rejects the save without writing; a failed persist leaves
  the in-memory configuration unchanged. Local and remote saves use the stored
  document's MD5 compare-and-set guard and re-read/re-apply the patch on conflict;
  competing first creates cannot overwrite each other. A rare local read failure
  after successful persistence remains a deferred gap: it is only logged, with no
  compensation or extra state protocol. If runtime activation throws, the API
  returns HTTP 500 / `SERVER_ERROR` stating "stored but not activated" with a
  sanitized reason; the node keeps the previous snapshot until another refresh.
- The stored api key and model remain editable as deprecated migration fields,
  including when no runtime `LEGACY` connection exists. New deployments should
  declare `nacos.copilot.connections.*`.
- A real `LEGACY` connection logs a deprecation warning with the
  `nacos.copilot.connections.*` migration hint on every refresh and keeps serving
  during the deprecation window. Pure defaults and a deployment connection merely
  named `legacy` do not trigger that warning.

Rules:

- Copilot is a console-side assistant integration. It does not redefine AI
  Registry resource lifecycle, Config semantics, or Naming semantics.
- Console API authorization and AI `SignType` rules still apply to Copilot
  console routes.
- Prompt/skill artifacts returned by Copilot must be validated by the owning AI
  resource APIs before they become canonical resources.
- API keys and model credentials must not be exposed through trace, metrics,
  server state, or assistant stream payloads. Credential management responses
  must remain Console API operations with explicit read/write authorization.

## 9. Boundary With AI Registry Adaptor

AI Registry protocol compatibility is owned by the
[AI Registry Adaptor Spec](../ai/ai-registry-adaptor-spec.md). That adapter may
expose external registry protocol routes, bind an additional port, or follow
external response shapes. Its behavior must still respect this document's
opt-in, security, and source-of-truth rules.

## 10. Related Specs

- [Nacos Design Spec](../design/nacos-design-spec.md)
- [Compatibility And Deprecation Spec](../design/compatibility-deprecation-spec.md)
- [Naming Specs](../naming/README.md)
- [Console Spec](../console/console-spec.md)
- [AI Registry Specs](../ai/README.md)
- [AI Registry Adaptor Spec](../ai/ai-registry-adaptor-spec.md)
- [Observability Hooks Spec](../design/foundation-observability-hooks-spec.md)
