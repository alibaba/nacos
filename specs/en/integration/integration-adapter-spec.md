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

- Copilot beans load for every deployment type except `server`;
  `nacos.copilot.enabled` defaults to `true` and is evaluated at runtime, so
  setting it to `false` rejects new assistant requests while configuration reads
  and the connection table remain available; configuration writes have a separate
  gate;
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
and `0` are real values, and type and required-field checks still apply. A
deployment `enabled` declaration must be a valid Boolean; an invalid or blank
value fails a runtime refresh and keeps the previous snapshot instead of
inheriting a lower source. At startup the same value is logged and Copilot
starts with its empty, disabled snapshot instead of aborting the server. A deployment connection whose declaration fails to bind is still
published as a deployment connection with `configValid=false` and its binding diagnostic,
so it replaces a same-named lower-source connection instead of dropping the
declaration and letting the old value return. The stored document is read as
raw JSON, so a field it does not contain is not confused with a field it clears,
and a clear is never expressed by dropping the declaration, which would let the
old value return. A stored JSON `null` clear is retained through unrelated
saves. Settings, the connection table, and their sources are published together
in one snapshot.

Upgrade impact: blank deployment placeholders now clear values rather than
inherit stored values. The legacy credential priority is now deployment, stored,
then environment, instead of environment first. The console configuration API
replaces `available`/`unavailableReason` with `configValid`/`invalidReason`, and
save-time selection checks no longer require a connection to be enabled or
usable. Review existing placeholders, credentials, console clients, and custom
integrations before upgrading.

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
- A connection ID comes from the single `<name>` segment; no extra ID configuration,
  generated identifier, or historical alias layer is needed for this unreleased feature.
  Accepted ID input consists of ASCII letters, digits, dashes and underscores, with at
  least one letter or digit; surrounding whitespace is ignored. `CopilotConnectionIdUtil`
  trims, lower-cases with `Locale.ROOT`, and removes dashes and underscores. The canonical
  ID contains only lowercase ASCII letters and digits: `Prod-Qwen`, `PROD-QWEN`,
  `prod-qwen`, `prod_qwen` and `prodqwen` all identify `prodqwen`, not separate connections.
  IDs are used consistently for discovery, deduplication, lookup, validation, routing and
  Console input. Unsupported input is not corrected by joining path segments or stripping
  other characters. Blank selection still means an explicit clear. Invalid non-blank
  deployment or stored selections remain unchanged for diagnostics and retain their
  overriding source; they warn and fall back rather than becoming a clear or routable ID.
- Connection `name`, valid selections and selections accepted by the Console API use
  canonical IDs; the existing `displayName` is for presentation. A higher
  priority source changing only the spelling cannot change the public ID. The UI submits
  the backend-returned ID and does not reimplement normalization. Models, credentials,
  provider names, URLs, options and display names are not subject to ID normalization.
- Within DEPLOYMENT, declarations with the same canonical ID belong to one Spring-bound
  block. Different fields combine; the same field follows Spring property-source
  precedence (JVM system properties over environment variables over files). Avoid defining
  the same field under multiple spellings in one source: spelling is not an independent
  priority rule. `a-bc` and `ab-c` both identify `abc`; use distinct canonical IDs for
  connections that must coexist. Changing a model or credential does not require a new ID;
  renaming to a different canonical ID requires updating the selection.
- For predictable file and environment-only configuration, use canonical IDs such as
  `prodqwen` in keys and selections, and `displayName` for readable labels. Standard Spring
  Boot environment-variable names replace dots with underscores, remove dashes and use
  uppercase: `NACOS_COPILOT_CONNECTIONS_PRODQWEN_MODEL` and
  `NACOS_COPILOT_CONNECTIONS_PRODQWEN_APIKEY`. An explicit empty higher-priority value blocks
  lower values, and `false` remains a real value. `PROD_QWEN` is not a general encoding of
  the single ID `prod-qwen`: environment enumeration treats the underscore as a path
  separator (`prod.qwen`), so it cannot discover that connection without a matching file
  declaration. Known-prefix override behavior does not make this an environment-only
  declaration syntax. No automatic detection, path joining or spelling correction is
  promised.
- Connections are merged by source: a deployment connection replaces the deprecated
  connection with the same name; for any reader that still returns duplicate connections
  the aggregator keeps the first one and reports it.
- Selection order is the connection named by
  `nacos.copilot.selectedConnection`, then the first runnable deployment
  connection, then the first runnable `legacy` connection. Runnability is
  decided at call time from the current snapshot, not at refresh or save.
  Connections are ordered by priority and then by name, so ties within a source
  resolve deterministically. A fallback is never written back to the stored
  selection, and a failed request is not retried on another connection.
- Every connection declaration is checked at load and refresh time without DNS
  lookups or provider probing: `providerId` and `model` are required, and a
  declared `baseUrl` must be a syntactically valid URI with a scheme and host.
  The `legacy` credential order is deployment, stored, then `COPILOT_API_KEY`.
  An explicit clear at the highest declaring source blocks every lower source;
  a stored clear cannot erase a deployment credential. A declaration that fails
  these checks is marked `configValid=false` with its `invalidReason`; other
  connections keep serving.
- Disabled connections, connections without a credential, and connections whose
  provider or client cannot be constructed remain `configValid=true`: those are
  call-time conditions, not declaration violations. A cleared credential blocks
  the provider's own environment fallback, and a call that still lacks its
  required credential fails explicitly instead of restoring an environment
  value.
- At call time the router takes the selected connection when it can run,
  otherwise the first runnable enabled deployment connection, then the first
  runnable `legacy` connection. Provider resolution, client construction, and
  credential presence are checked there, so saving never waits on a provider.
- Outbound address restriction is enforced in the call path: the final request
  target, including a provider default or environment endpoint, redirects, and
  DNS changes, must use https and resolve to a public address unless its host
  matches `nacos.copilot.base-url.allowlist`. Automatic redirects are disabled.
  The first target is checked before its connection is opened, and every
  redirect target is checked before the next connection is opened, so a
  disallowed hop never receives a TCP connection. Redirects between allowed
  hosts are still followed (at most five hops); 301/302/303 rewrite non-GET,
  non-HEAD methods to GET, 307/308 preserve method and body, and `Authorization`/
  `Proxy-Authorization` are dropped when the scheme, host, or port changes.
  Numeric and legacy
  IPv4 literal forms count as addresses, not names. Outbound requests do not use
  an HTTP proxy, so the guarded resolution is authoritative. The provider
  boundary is described in the implementation change.
- Call failures log the connection name, stage, and a sanitized reason. Nacos
  logs, traces, diagnostics, and stream payloads never contain credentials or
  raw upstream responses; the console reports only "unavailable" or "request
  failed". The sanitization covers Nacos output only: the AgentScope transport
  in the pinned SDK versions logs the raw upstream body at ERROR level before it
  propagates the failure, until that SDK log is fixed. This iteration adds only
  basic protection so external calls cannot block the service; finer
  concurrency and stability work is out of scope.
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
- Once Console singleton initialization finishes, runtime stored-config reads use
  the same `ConfigProxy` as the Console API, including its target, context path,
  authentication and normalized `nacos.copilot.config.namespace` (default `public`).
  Registering this reader also refreshes the manager, including a manager reused
  from the parent context in merged deployments. Before that wiring, storage can
  still use its initial maintainer client; it is not the Console runtime read path.

Recommended file example:

```properties
nacos.copilot.connections.prodqwen.providerId=dashscope
nacos.copilot.connections.prodqwen.model=qwen-max
nacos.copilot.connections.prodqwen.apiKey=${QWEN_API_KEY}
nacos.copilot.connections.prodqwen.displayName=Production Qwen
nacos.copilot.selectedConnection=prodqwen
```

Environment-only example (no file declaration required):

```text
NACOS_COPILOT_CONNECTIONS_PRODQWEN_PROVIDERID=dashscope
NACOS_COPILOT_CONNECTIONS_PRODQWEN_MODEL=qwen-turbo
NACOS_COPILOT_CONNECTIONS_PRODQWEN_APIKEY=<key>
NACOS_COPILOT_SELECTEDCONNECTION=prodqwen
```

Configuration refresh rules:

- A merged deployment publishes `ServerConfigChangeEvent` when the
  configuration file changes; Copilot subscribes and re-binds
  `nacos.copilot.*`, so the connection table, `selectedConnection`, `enabled`,
  and the other runtime deployment fields all apply. The Console write gate
  `nacos.copilot.console-config-write-enabled` is startup-only and is not
  updated by this refresh.
- A `selectedConnection` that does not resolve to a runnable connection falls
  back at call time and is reported with a warning. Refresh itself only re-binds
  declarations and does not look up DNS or construct provider clients.
- A pure console deployment does not watch the configuration file and requires
  a restart.
- Keys removed while the process runs are not visible to a refresh and require a
  restart; environment variables do not trigger a refresh.

Console configuration API rules:

- Starting in Nacos 3.4.0, `POST /v3/console/copilot/config` is deprecated and
  disabled by default. It is retained only for temporary compatibility and will
  be removed in a future version that has not yet been announced. Operators
  should migrate to deployment configuration (`nacos.copilot.connections.*`,
  `nacos.copilot.selectedConnection`, and the Studio settings as applicable).
- The boolean deployment property `nacos.copilot.console-config-write-enabled`
  defaults to `false`. To temporarily restore writes, set
  `nacos.copilot.console-config-write-enabled=true` and restart each Console or
  merged instance that serves this API. When migration is complete, remove the
  property or set it to `false` and restart those instances again. Disabling
  writes does not delete, clear, or rewrite the stored document or change how
  stored values are read and resolved. A previously stored legacy credential
  can still serve requests under the existing precedence and explicit-clear
  rules without enabling writes or resubmitting the key.
- While writes are disabled, a valid POST that passes the existing authorization
  checks returns HTTP 403 / `API_FUNCTION_DISABLED` (Nacos code `40001`) with
  guidance to use deployment configuration. This includes selection-only
  updates. Refused requests do not write storage or change runtime configuration.
  When writes are enabled, the existing authorization, patch merge, and
  credential masking rules still apply.
- `GET /v3/console/copilot/config` adds a boolean `writeEnabled` reporting the
  serving instance's startup write gate, independent of Copilot runtime
  enablement and caller permissions. It still returns the stored fields (`model`,
  `studioUrl`, `studioProject`, `selectedConnection`), the effective
  `effectiveSelectedConnection` with its `selectedConnectionSource`, the
  sanitized connection list, and the routed `activeConnection`, which is `null`
  when Copilot is disabled or no usable connection exists. Server state
  `copilot_enabled` reflects the enabled flag in the current runtime snapshot,
  not a cached deployment value or connection usability; an uninitialized
  snapshot reports disabled. Each connection
  exposes `name`, `providerId`, `displayName`, `model`, `source`, `enabled`,
  `configValid`, `invalidReason`, `apiKeyConfigured`, and `actualSource`. The
  `configValid` flag reports only whether the declaration satisfies the
  contract; it does not mean the remote side was verified reachable. A disabled
  connection, a missing or cleared credential, or an unreachable provider does
  not make the declaration invalid, and `invalidReason` is present only when
  `configValid` is false. The stored api key is returned masked. Missing editable
  fields use built-in form defaults, not deployment values; merely loading these
  defaults does not persist
  them. Explicit stored nulls remain cleared. Neither the credential nor the value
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
  source stays `NONE` because no connection is selected. If a stored selection
  remains while the effective selection is empty with source `NONE`, the console
  shows that the stored selection is inactive and the effective preference is
  `Automatic`, without changing the stored selection or attributing every `NONE`
  result to deployment configuration.
- When writes are enabled, `POST /v3/console/copilot/config` accepts only
  `apiKey`, `model`, `studioUrl`, `studioProject`, and `selectedConnection`;
  other fields are ignored. A field absent from the request keeps its stored
  value, and only the submitted fields are patched into the stored document;
  absent fields are not backfilled from deployment values or defaults. The console
  form submits only the legacy fields the
  user edited, so an untouched form never persists loaded defaults or masked
  placeholders as new declarations. The connection selector preserves the stored
  selection, including one that is missing or unusable, and shows a diagnostic
  instead of silently switching to `Automatic`; it is submitted only when the
  operator changes it, so saving other fields never clears it. A routed
  fallback is never written back to the stored selection.
- The api key is three-state: absent or masked keeps the stored key, a non-blank
  value replaces it, and a blank value clears a stored key and marks the
  `legacy` connection so it no longer falls back to `COPILOT_API_KEY`. A blank
  value without a stored key is a no-op, so an untouched legacy console form
  does not start blocking the environment. An explicit deployment
  `nacos.copilot.apiKey` still applies through the regular precedence. The console
  rejects edits that retain the `******` mask marker but differ from the loaded
  mask, with a prompt to enter a complete replacement or clear the field; it must
  not report such an edit as a successful credential change.
- `selectedConnection` is validated and canonicalized before it is stored; an empty
  value persists a JSON `null` clear declaration for `Automatic`, retained through
  unrelated saves. Routing uses the default order unless deployment declares a
  selection. A non-empty value must have valid ID syntax and name an existing
  connection: its canonical ID is stored. Invalid syntax or a connection that is
  not declared is rejected with HTTP 400. A disabled, unusable, or
  credential-less connection is accepted; its usage consequence is reported at
  call time. Adding a credential and selecting `legacy` in the same request is a
  valid update when `legacy` already exists in the last applied connection
  table, and takes effect on the snapshot published by that save; a connection
  first declared by that request can only be selected after the next refresh. GET
  canonicalizes the stored selection for its response without rewriting the
  document; unrelated patches preserve the original stored declaration.
- Selection validation reads the connection table of the last applied refresh; it
  does not contact any provider or resolve DNS. Saving performs no DNS lookup,
  client construction, provider probe, or Studio wait. The order is validate →
  persist → resolve declarations → atomically publish the snapshot → return
  success; resolving declarations applies only the three-state rules and the
  contract checks, without external I/O. `GET` reports the published table, so
  there is no pending-validation state. `configValid`/`invalidReason` replace
  `available`/`unavailableReason` in the same release; console UI, API clients,
  and integrations must update together.
- An unreadable or invalid stored JSON object returns HTTP 503 / `SERVER_ERROR`
  on reads and, when writes are enabled, rejects saves before writing, without
  credential details or fabricated defaults. JSON followed by trailing content is
  invalid.
- A save validates the patch, reads the stored document, persists only the patched
  fields, then resolves and atomically activates the new snapshot before returning
  success. A read failure before persistence rejects the save without writing; a
  failed persist leaves the in-memory configuration unchanged. For an existing
  document, local and remote saves use its MD5 compare-and-set guard and
  re-read/re-apply the patch on conflict. When the document is missing, the first
  publish uses ordinary create-or-update semantics; concurrent first publishes
  have no non-overwrite guarantee. A rare local read failure
  after successful persistence remains a deferred gap: it is only logged, with no
  compensation or extra state protocol. If runtime activation throws, the API
  returns HTTP 500 / `SERVER_ERROR` stating "stored but not activated" with a
  sanitized reason category (deployment binding failure, invalid configuration
  state, or other refresh failure), never the raw exception message or configured
  values; the node keeps the previous snapshot until another refresh.
- AgentScope Studio initialization is independent and asynchronous. Each attempt
  runs on its own worker and a deadline watchdog abandons an attempt that does
  not finish in time, so a hung Studio does not block saving, model calls, or
  the initialization of a newer endpoint. An expired or superseded attempt can
  never publish its endpoint, and a late completion is detached from the
  manager. The SDK gives no way to cancel the synchronous call it performs while
  subscribing, so an abandoned attempt may keep its worker until the SDK's own
  timeout; that worker is never reused for the latest configuration.
  `StudioManager.shutdown()` also does not unregister the SDK's global
  `StudioMessageHook`, so a late completion can leave that hook registered after
  the endpoint is cleared; Nacos shutdown still releases the client and
  WebSocket resources. After the configuration is replaced or cleared, a late
  initialization must not activate the superseded configuration.
- When `writeEnabled=false`, both Console UIs show the stored legacy fields in
  read-only mode and provide migration guidance instead of allowing Copilot saves.
  The Next Console also preserves the connection status and disables its selector.
  When writes are enabled, the deprecated key and model fields can be edited even
  without a runtime `LEGACY` connection, but the UIs still warn of the planned
  removal. New deployments should declare `nacos.copilot.connections.*`.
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
- Saving accepts any declaration that satisfies the type, structure, and
  required-field and declaration/reference rules. Disabled state, missing
  credentials, and actual reachability are call-time concerns; administrators
  own the chosen values and their consequences.
- Proactive probing, health caches, revisions, retries, failover, extra
  concurrency limits, and extra source types are out of scope for this step.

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
