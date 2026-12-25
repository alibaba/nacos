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

# Nacos Java SDK Implementation Spec

This document defines how the Java SDK implements the shared
[SDK Spec](./sdk-spec.md). It covers both the Java Client SDK and the Java
Maintainer SDK.

JSON serialization compatibility for the Java SDK is defined by the
[Java SDK JSON Adapter Spec](./sdk-java-json-adapter-spec.md).

## 1. Scope

The Java SDK has two public families:

- Java Client SDK, provided mainly by `nacos-client` and the public interfaces
  under the `api` module.
- Java Maintainer SDK, provided by `nacos-maintainer-client` and the public
  interfaces under the `maintainer-client` module.

The Java Client SDK is the baseline for existing runtime application behavior.
Its connection, server list, ability negotiation, local cache, and redo behavior
is defined by the [Client Runtime Specs](../client/README.md). The Java
Maintainer SDK is the preferred Java entry point for management, UI, gateway,
and operation scenarios.

Java SDK behavior must be verified with scenario-oriented integration tests
according to the
[Java SDK Integration Test Spec](../testing/java-sdk-integration-test-spec.md)
whenever public SDK interfaces, factories, models, listener behavior,
lifecycle behavior, or exception mapping change.

## 2. Java Client SDK Factories and Lifecycle

| Interface | Factory | Shutdown method |
| --- | --- | --- |
| `ConfigService` | `NacosFactory.createConfigService(...)` | `shutDown()` |
| `NamingService` | `NacosFactory.createNamingService(...)` | `shutDown()` |
| `AiService` | `AiFactory.createAiService(Properties)` | `shutdown()` |
| `LockService` | `NacosLockFactory.createLockService(Properties)` or `NacosFactory.createLockService(Properties)` | `shutdown()` |
| `NamingMaintainService` | `NacosFactory.createMaintainService(...)` | `shutDown()` |

`NamingMaintainService` is deprecated after 3.3.0. New management integrations
should use `nacos-maintainer-client`.

One Java Client SDK instance is bound to one namespace. Applications that need
multiple namespaces should create separate Client SDK instances and close them
when no longer used. Public runtime interfaces do not expose a namespace
argument; their implementations use the namespace bound at construction.
This rule does not apply to the Maintainer SDK: its Agent management interface
is not namespace-bound, accepts an explicit namespace, and provides
default-namespace overloads that use `public`. Agent management Request and
Command objects do not contain a namespace; the explicit method argument is
the sole custom-namespace source.

## 3. Java Client SDK Configuration

Java Client SDK configuration is represented by `NacosClientProperties`.

The default lookup order is:

```text
Properties -> JVM system properties -> environment variables -> defaults
```

The first lookup source can be changed by `nacos.env.first` or
`NACOS_ENV_FIRST`.

Common properties include:

| Property | Scope | Meaning |
| --- | --- | --- |
| `serverAddr` | common | Nacos server address list. |
| `contextPath` | common | Server context path, defaulting to `nacos`. |
| `endpoint` and endpoint-related properties | common | Dynamic server address endpoint. |
| `namespace` | common | Namespace id bound to the SDK instance. |
| `username`, `password` | common | Login credentials when authentication is enabled. |
| `accessKey`, `secretKey`, `ramRoleName`, `signatureRegionId` | common | RAM-style authentication properties. |
| `configRequestTimeout` | config | Config RPC request timeout override. |
| `namingRequestTimeout` | naming | Naming RPC request timeout override. |
| `nacos.server.grpc.port.offset` | connection | gRPC port offset used by the Java client. |

Deprecated historical properties should remain compatible, but new behavior
should not depend on them.

## 4. Java Client SDK Extension Points

Java Client SDK extension points run inside the application process. They are
loaded from the client classpath or registered through SDK APIs, and they are
closed with the owning SDK instance. They are not controlled by the server-side
plugin Admin API.

| Extension point | SPI or API | Contract |
| --- | --- | --- |
| Addressing | `ServerListProvider` | Select and refresh the server list used by HTTP and gRPC clients. Built-ins support fixed `serverAddr` and dynamic `endpoint` modes. |
| Authentication | `AbstractClientAuthService` / `ClientAuthService` | Produce request identity material such as access tokens, RAM signatures, or OIDC bearer tokens for a `RequestResource`. |
| Config filter | `IConfigFilter` and `ConfigService#addConfigFilter` | Intercept config publish requests and query responses in a stable order. |
| Config encryption | `ConfigEncryptionFilter` plus `EncryptionPluginService` | Encrypt `cipher-{algorithm}-` config before publish and decrypt matching config after query when the algorithm plugin is present. |

Config filters execute in ascending `IConfigFilter#getOrder()` order, and filters
with equal order keep registration order. Filter name identifies chain
membership: adding a filter whose name is already registered keeps the first
registered instance in the chain and ignores the new instance.
`ConfigService#addConfigFilter` still calls `IConfigFilter#init` on the ignored
duplicate before rejecting it, so initialization side effects are preserved and
only chain membership is skipped.

Client extensions must not redefine Nacos resource identity or broaden the
Client SDK capability surface. If an extension needs management access, it
should use the Maintainer SDK or Admin API rather than adding high-privilege
operations to the runtime client.

Addressing extensions must return addresses parseable by the Java HTTP and
gRPC clients and publish server-list change events when dynamic discovery
changes. Auth extensions must use `RequestResource` rather than parsing
transport payloads for resource-aware signing. Config filters must preserve
request and response field semantics and should fail explicitly when a required
cryptographic plugin is missing.

### 4.1 Built-in Client Auth Services

The Java client currently registers these `AbstractClientAuthService`
implementations through SPI:

| Implementation | Identity material | Contract |
| --- | --- | --- |
| `NacosClientAuthServiceImpl` | `username`, `password`, and `accessToken`. | Integrate with the default Nacos auth plugin login API and refresh the returned token before expiration. |
| `RamClientAuthServiceImpl` | `accessKey`, `secretKey`, `ramRoleName`, `signatureRegionId`. | Produce resource-aware RAM-style signatures as defined by the [RAM Auth Plugin Spec](../auth/ram-auth-plugin-spec.md). |
| `OidcClientAuthServiceImpl` | OIDC client credentials and bearer token. | Use the OAuth2 client credentials flow as defined by the [OIDC Auth Plugin Spec](../auth/oidc-auth-plugin-spec.md). |

The Java client combines identity output from all loaded client auth services.
An implementation that is not configured should return an empty identity
context instead of mutating request payloads or failing unrelated SDK calls. The
default Nacos auth plugin only owns the Nacos username/password and token flow;
[RAM](../auth/ram-auth-plugin-spec.md) and
[OIDC](../auth/oidc-auth-plugin-spec.md) are client-side auth extensions and
become effective only when the selected server-side auth plugin or
deployment-side identity verifier accepts their identity material.

## 5. Java Client SDK Interfaces

### 5.1 ConfigService

| Capability | Methods | Contract |
| --- | --- | --- |
| Query config | `getConfig`, `getConfigWithResult` | Query one known config by `dataId` and `group`; `getConfigWithResult` also returns md5 for CAS. |
| Query and listen | `getConfigAndSignListener` | Query current config and register the same listener for later changes. |
| Listen | `addListener`, `removeListener` | Add or remove a listener. Callback should prefer the executor supplied by the listener. |
| Publish | `publishConfig`, `publishConfigCas` | Compatibility write surface for creating or updating config. CAS publish must compare the previous md5. |
| Delete | `removeConfig` | Compatibility write surface for deleting config. Existing user docs define deleting a missing config as success. |
| Filter | `addConfigFilter` | Add a client-side config filter. First registration wins by filter name; a later registration with the same name is initialized but not added. |
| Fuzzy watch | `fuzzyWatch`, `fuzzyWatchWithGroupKeys`, `cancelFuzzyWatch` | Watch config keys by group or dataId pattern and receive key change events. |
| Status and lifecycle | `getServerStatus`, `shutDown` | Query status and release resources. |

Config identity follows the user-facing constraints for `dataId`, `group`, and
content size. New broad config management APIs should be added to the Maintainer
SDK instead of `ConfigService`.

### 5.2 NamingService

| Capability | Methods | Contract |
| --- | --- | --- |
| Register | `registerInstance`, `batchRegisterInstance` | Register one or more instances under a service and group. |
| Deregister | `deregisterInstance`, `batchDeregisterInstance` | Remove one or more instances. |
| Query instances | `getAllInstances`, `selectInstances`, `selectOneHealthyInstance` | Query cached or remote service information by cluster, health, and subscribe options. |
| Subscribe | `subscribe`, `unsubscribe` | Receive service instance change events. Unsubscribe requires the same listener instance. |
| Fuzzy watch | `fuzzyWatch`, `fuzzyWatchWithServiceKeys`, `cancelFuzzyWatch` | Watch service keys by group or service pattern and receive service-level events. |
| List services | `getServicesOfServer` | Compatibility broad query surface. New broad listing should use the Maintainer SDK. |
| Local status | `getSubscribeServices`, `getServerStatus`, `shutDown` | Query subscribed services, status, and release resources. |
| gRPC connection status | `isGrpcConnected` | Read only the local RPC client state. Return `true` when the state is `RUNNING`, regardless of HTTP liveness check results. |

The selector overload of `getServicesOfServer` is deprecated and remains only as
a compatibility surface.

Within a service group, Naming batch deregistration matches instances by cluster,
IP, and port. A blank or omitted cluster defaults to `DEFAULT`.

### 5.3 AiService Resource Interfaces

The root interface also provides default `getAgentDiscoveryCapability() throws NacosException`,
returning the existing `AbilityStatus` and defaulting to `UNKNOWN`. It does not require `agent()`;
existing third-party implementations and their released bytecode remain compatible. The official
implementation reuses negotiation and HTTP caching for the effective Agent transport, without
calling the route-selecting `useRad()`. Three-state results, probe errors, shutdown and target scope
follow the [Agent API Spec](../ai/agent-api-spec.md#21-java-sdk-contract). Capability evidence does
not imply business success or migration readiness.

`AiService` exposes namespace-bound `mcp()`, `agent()`, `skill()`, `agentSpec()` and `prompt()`.
Each accessor reuses a resource service sharing the facade's connections, caches, listeners and
`shutdown()` lifecycle.

```text
AiService extends McpService, A2aService, SkillService, AgentSpecService, PromptService
AgentService extends A2aService, AgentDiscoveryService
```

Released flat methods remain deprecated delegates. Core methods call the corresponding accessor;
convenience defaults still dispatch to this object's legacy core overrides. New accessors default to
unsupported, so third-party old implementations can retain their old behavior. The official client
implements all accessors. The MCP createDraft default still dispatches false to the old four-argument
method and rejects unimplemented true requests; the official five-argument override is a pure bridge.

Unreleased 3.3 Agent resource operations are available only through `agent()`. `AgentService.publishAgent`
returns `AgentVersionDetail` with a compatibility default. The official implementation copies input,
injects the SDK namespace and creates a draft or performs ordinary submit according to `autoSubmit`,
without mutating caller state. See the [Agent API Spec](../ai/agent-api-spec.md).
Legacy A2A keeps its existing gRPC path; interface extraction does not switch it to RAD.

`AgentTransportMode` is a Java 8-compatible API-module enum exposing `GRPC`,
`HTTP`, and `AUTO`; `getValue()` supplies the `nacosAiTransportMode` property
value. The mode is frozen when `AiService` is created, and invalid values fail
factory creation. The [Agent API Spec](../ai/agent-api-spec.md) defines the
transport lifecycle, AUTO probe, and operation fallback rules.

Resource overrides `nacosAiMcpTransportMode`, `nacosAiAgentTransportMode`,
`nacosAiSkillTransportMode`, `nacosAiAgentSpecTransportMode`, and `nacosAiPromptTransportMode`
inherit `nacosAiTransportMode` (default `grpc`). All explicit values, including ignored HTTP-only
resource requests and a globally overridden default, are validated before lifecycle allocation.
Modes are immutable per client. Skill/AgentSpec always use the existing HTTP proxy; Prompt direct
reads and polling share one router (AUTO uses connection state, without a new capability bit).
The Agent override governs native RAD only; legacy A2A always requires the shared gRPC client.

MCP, Agent and Prompt retain independent AUTO use/success state. Any effective GRPC resource or
legacy A2A demand pins reconnect. Initial reconnect may pause only after every used AUTO resource
has succeeded over HTTP and the existing failure budget is reached. A previously unused resource
resumes a full initial probe budget without changing other settled resources. Previously connected
UNHEALTHY recovery is unchanged. Safe read fallback requires CLIENT_DISCONNECT, UN_REGISTER,
or a generic transport exception wrapping gRPC UNAVAILABLE; a coincident disconnected state alone
cannot override a business/auth/capacity/not-found error. Writes and publication owners do not replay
across transports after an uncertain result.

The existing disconnected ability-check runtime exception retains its public type/code/message and adds a CLIENT_DISCONNECT cause as read-routing evidence.

`AgentDiscoveryService` provides these namespace-bound methods:

| Capability | Methods | Contract |
| --- | --- | --- |
| Search | `searchAgents` | Accept `AgentSearchRequest` and return `Page<AgentSummary>`. |
| Discover | `discoverAgent` overloads | Accept `AgentReference`, with an optional `AgentDiscoveryFilter`, and return one complete `AgentDiscoveryResult`. |
| Watch | `subscribeAgent` overloads | Accept a reference, optional Filter and listener; return void and deliver initial state and complete replacements through the listener. |
| Cancel Watch | `unsubscribeAgent` overloads | Remove the Watch identified by the same reference, Filter, and listener identity. |
| Register Endpoint | `registerAgentEndpoints` | Register one `AgentEndpointRegistrationBatch` and retain it as redo intent. |
| Deregister Endpoint | `deregisterAgentEndpoints` | Deregister one `agentName, protocol, List<Endpoint>` owned by this SDK publisher. |

RAD is new in 3.3.0 and its subscribe methods return void. Existing AiService and
legacy A2A compatibility remain preserved. `NacosAgentDiscoveryEvent` adds an event type and
unavailable error accessors while its existing result constructor continues to
create a `SNAPSHOT`. The official implementation may create `UNAVAILABLE`
events through a factory or additional constructor without changing listener
method signatures.

The implementation layers are:

```text
AgentDiscoveryService feature facade
  -> AgentWatchManager (identity, admission, query and recovery orchestration)
       + AgentWatchSubscription (current state, activation and recovery progress)
       + AgentWatchListenerDispatcher (Listener delivery and local retry)
       -> AgentWatchTransport (gRPC hints / HTTP long poll / Discover polling)
            -> invalidate manager state, then refresh through AgentClientProxy Discover
```

Transport code owns only observation lifecycle and signals; it does not duplicate
feature cache or listener state. Canonicalization and fingerprinting live in a
Java 8-compatible shared Agent utility used by both client and server. Listener
callbacks run outside connection/HTTP I/O, prefer the listener executor when
supplied, isolate exceptions, and use a bounded shared executor otherwise.
This Agent-only layering does not alter Prompt, Skill, MCP, AgentSpec, or legacy
A2A transport ownership.

The concrete Agent/RAD model and abstract-base organization follows the
[Agent API Java model binding](../ai/agent-api-spec.md#java-model-binding).
SDK signatures use concrete business models or parameters; namespace comes from the instance.

Search and complete registration use root-package `AgentSearchRequest` and
`AgentEndpointRegistrationBatch`, containing business fields without namespace accessors.
Partial deregistration uses
`deregisterAgentEndpoints(String agentName, String protocol, List<Endpoint> endpoints)`;
there is no deregistration Java Request/Batch. The SDK defensively copies caller content
and supplies its instance namespace through HTTP parameters or the RPC envelope to query
and registration services. Publication keys and redo data retain namespace separately.
Partial deregistration registers the complete nonempty remainder or deregisters the whole
publication when empty, without mutating caller objects or collections. HTTP fields,
authorization, replacement and error semantics remain unchanged. Search/Register RPC
namespace is on the envelope rather than nested in the business request.
No 3.3 BETA Java compatibility wrappers are retained; historical A2A contracts are unchanged.
[Client Local Cache And Redo Spec](../client/client-local-cache-redo-spec.md)
and the
[Runtime Push And Reconnect Spec](../client/runtime-push-reconnect-spec.md).

The inherited `A2aService` remains a compatibility facade. New Agent
applications use `AgentDiscoveryService`; existing AgentCard calls continue
through the A2A compatibility adapter.

Legacy A2A Endpoint redo distinguishes desired intent by
`(agentName, exactVersion)` inside a namespace-bound SDK and stores a defensive
snapshot of Endpoint payloads. Legacy AgentCard subscription must correctly
handle exact versions, latest-pointer changes, and resubscription from an
existing cache entry after cancellation. `shutdown()` stops its polling tasks.
Endpoint publication may precede Agent definition creation and never creates a
definition implicitly.

Resource semantics are defined by the [AI Registry Spec](../ai/ai-registry-spec.md),
the [Agent API Spec](../ai/agent-api-spec.md), the
[RAD Protocol Spec](../ai/rad-protocol-spec.md), and the individual AI resource
type specs. The currently implemented compatibility methods include:

| Capability | Methods | Contract |
| --- | --- | --- |
| MCP query | `getMcpServer` | Query MCP Server details by name and optional version. |
| MCP release | `releaseMcpServer` | Create an MCP Server or release a new version. Existing overloads are direct-online and reject an existing exact Version; `createDraft=true` creates a lifecycle draft only. |
| MCP endpoint | `registerMcpServerEndpoint`, `deregisterMcpServerEndpoint` | Register or remove endpoints owned by the current client. |
| MCP subscription | `subscribeMcpServer`, `unsubscribeMcpServer` | Subscribe to MCP detail changes. |
| A2A AgentCard query | `getAgentCard` | Query an AgentCard by name, optional version, and registration type. |
| A2A AgentCard release | `releaseAgentCard` | Create an AgentCard or release a new version; `setAsLatest` only affects the new version. |
| A2A endpoint | `registerAgentEndpoint`, `deregisterAgentEndpoint` | Register or remove endpoints owned by the current client. Batch registration replaces endpoints previously registered by this client for the same agent. |
| A2A subscription | `subscribeAgentCard`, `unsubscribeAgentCard` | Subscribe to AgentCard changes. |
| Skill | `downloadSkillZip`, `downloadSkillZipByVersion`, `downloadSkillZipByLabel` | Download Skill zip bytes by latest, version, or label. The initial `NacosSkillEvent` from `subscribeSkill` includes the ZIP bytes, published md5, and resolved version when provided by the server. |
| AgentSpec | `loadAgentSpec`, `subscribeAgentSpec`, `unsubscribeAgentSpec` | Load assembled AgentSpec and subscribe to changes. |
| Prompt | `getPrompt`, `getPromptByVersion`, `getPromptByLabel`, `subscribePrompt`, `unsubscribePrompt` | Query and subscribe to Prompt resources by key, version, or label. |

The Java implementation may mix gRPC, HTTP, and config assembly behind the
interface. The public interface contract should stay independent from transport
details.

MCP and Agent protocol-neutral operations use the same `grpc`, `http`, or
`auto` transport configuration. MCP reads may fall back from a selected gRPC
transport only for connection-class failure. Persistent release never crosses
transports after send. A Runtime Endpoint publication selects a sticky owner
transport and keeps it for replacement, deregistration, heartbeat, and redo.
The MCP polling cache depends on the transport-neutral query router rather than
directly on the gRPC client.

The HTTP implementation owns one stable client id per `NacosAiService` and one
shared publication coordinator. Agent and MCP publication managers are
participants with separate desired-state maps. The coordinator emits one
heartbeat and, after `HTTP_CLIENT_NOT_FOUND`, marks every participant dirty
before replaying them. This ordering prevents one domain from recreating the
shared Client and hiding another domain's lost publication.

### 5.4 LockService

`LockService` is an experimental runtime primitive. Its domain semantics are
defined by the [Distributed Lock Spec](../lock/lock-spec.md).

| Capability | Methods | Contract |
| --- | --- | --- |
| User lock | `lock` | Acquire a lock through `LockInstance#lock`. |
| User unlock | `unLock` | Release a lock through `LockInstance#unLock`. |
| Remote lock | `remoteTryLock` | Send a gRPC lock operation request. |
| Remote unlock | `remoteReleaseLock` | Send a gRPC unlock operation request. |
| Lifecycle | `shutdown` | Release client resources. |

## 6. Java Maintainer SDK Factories and Lifecycle

| Interface | Factory | Shutdown method |
| --- | --- | --- |
| `ConfigMaintainerService` | `NacosMaintainerFactory.createConfigMaintainerService(...)` or `ConfigMaintainerFactory.createConfigMaintainerService(...)` | `close()` |
| `NamingMaintainerService` | `NamingMaintainerFactory.createNamingMaintainerService(...)` | `close()` |
| `AiMaintainerService` | `AiMaintainerFactory.createAiMaintainerService(...)` | Not exposed by the current interface |

Maintainer services inherit `CoreMaintainerService` where applicable. They are
higher-privilege clients and should be configured with management credentials.

## 7. Java Maintainer SDK Interfaces

### 7.1 CoreMaintainerService

`CoreMaintainerService` exposes server and cluster maintenance capabilities:

- server state, liveness, readiness, id-generator status, and loader metrics;
- log-level updates;
- cluster node listing and lookup mode updates;
- current client connection inspection and client reload operations;
- namespace listing, query, create, update, delete, and existence check;
- raft operation forwarding for administrative scenarios.

These APIs are administrative by definition and must not be copied into the
Client SDK.

### 7.2 ConfigMaintainerService

`ConfigMaintainerService` includes:

- get, publish, delete, and namespace-scoped batch delete config;
- list and search configs with namespace, dataId, group, type, tag, and app
  filters where supported;
- clone and import/export style management models;
- beta and gray release operations through `BetaConfigMaintainerService`;
- history query and rollback-related access through
  `ConfigHistoryMaintainerService`;
- dump, listener, log, and operation endpoints through
  `ConfigOpsMaintainerService`;
- metadata update for configuration descriptions and tags.

Management writes and broad queries should be added here instead of expanding
`ConfigService`.
Batch delete by storage ID must explicitly carry or default a namespace. A
convenience method without namespace means default-namespace delete, not a
cross-namespace global delete.
Clone by storage ID must explicitly carry or default both source and target
namespaces. The legacy single-namespace clone method means same-namespace clone,
not an ID-only cross-namespace source lookup.
Maintainer SDK methods that expose storage-ID selectors, such as `ids` for
batch delete, are compatibility methods and are pending removal. New maintainer
contracts should select configs by `namespaceId`, `groupName`, and `dataId`, or
by explicit lists of that identity tuple.

If `changeMessage` overloads are added, ordinary and CAS publish APIs handle
inserts and updates identically. Preserve existing overload compatibility; do
not extend Beta, gray, rollback, or deletion capabilities. The SDK must not
guess create/update state by querying before publishing. Input validation and optional
history-detail messages follow the
[Config Persistence And History Spec](../config/config-persistence-history-spec.md).
The 512-code-point limit maps local oversized-input validation to
`NacosException.INVALID_PARAM`. Unsupported datasource message capability
preserves the original publish result; real errors retain their exception mappings.
The overload is needed for independent-console forwarding; existing publish
signatures and the shared HTTP client's response handling remain unchanged.
This is a target contract. Review new public signatures and update SDK ITs,
scenarios, and coverage registry before completing a public API addition.

The native CAS formal-publish bridge adds this `@Since("3.3.0")`
eleven-argument full-metadata overload; the existing nine- and ten-argument
methods remain ordinary create-or-update publish without CAS:

```java
boolean publishConfig(String dataId, String groupName, String namespaceId,
    String content, String appName, String srcUser, String configTags, String desc,
    String type, String changeMessage, String casMd5)
    throws NacosException;
```

The official implementation forwards a nonblank `casMd5` through the existing
HTTP header using its existing publish implementation. It does not query before
writing. Without CAS, publish retains ordinary create-or-update semantics.
Independent-console forwarding selects this overload only for nonblank CAS,
preserving full metadata and optional `changeMessage`; ordinary publish keeps
its existing overload path. Beta continues using its existing method and request
shape. The interface's compatibility default delegates calls without CAS to the
existing message overload, but rejects unsupported CAS calls with
`SERVER_NOT_IMPLEMENTED` rather than silently dropping the condition. CAS errors
keep the existing `RESOURCE_CONFLICT` detail code and exception mapping. Shared
HTTP response handling is unchanged.

### 7.3 NamingMaintainerService

`NamingMaintainerService` includes:

- service create, update, remove, detail query, and list operations;
- instance register, deregister, update, list, and metadata maintenance;
- subscriber and client query operations through `NamingClientMaintainerService`;
- naming metrics and log-level operations;
- persistent instance health-status updates;
- health checker listing and cluster metadata updates.

Runtime instance registration remains available in `NamingService`, but service
administration, broad listing, subscriber inspection, and health-check
maintenance belong to the Maintainer SDK.

### 7.4 AiMaintainerService

`AiMaintainerService` exposes typed delegates:

- `mcp()` for MCP Server compatibility operations and typed Version management;
- `a2a()` for AgentCard register, query, update, delete, version, search, and
  list operations;
- `prompt()` for Prompt management;
- `skill()` for Skill management;
- `agentSpec()` for AgentSpec management;
- `pipeline()` for Pipeline management.

The Java Maintainer SDK sends Skill `createDraft` and `updateDraft` requests
with a non-blank `skillCard` as `multipart/form-data`. All draft parameters
are UTF-8 text parts in the request body. The SDK selects the encoding
internally for both direct callers and remote Console. A missing or blank
card keeps the existing URL encoding, including version-only forks.
ZIP uploads and other operations keep their existing encoding.

The Agent management delegate is `agent()`, which returns
`AgentMaintainerService` and maps one-to-one to the Agent Admin HTTP API. Its
instance is not namespace-bound. Operations provide explicit-namespace forms
and convenience overloads that use the default namespace `public`. Agent
Request and Command objects do not contain `namespaceId`; explicit overloads
take it as a separate method argument. Agent definition creation uses
`createDraft`: the first draft creates missing Agent metadata, while later
drafts reuse that metadata. `a2a()` remains available for its compatibility
window.

The MCP management delegate is `mcp()`, which returns `McpMaintainerService`.
Its historical methods remain binary-compatible. Detail and direct-online
create/update methods are deprecated since 3.3.0 and planned for removal in
4.0.0; their Javadoc points to exact Version reads and the typed
draft-submit-publish flow. Historical cross-resource list/search and
published-Version or full-Resource delete methods remain non-deprecated until
semantics-equivalent typed replacements exist. Typed Version-management
additions map one-to-one to the MCP Admin form/query routes: list/get Version,
create/update/delete draft, submit, publish, force-publish, redraft, online,
offline, and label replacement.
Draft create/update additions reuse the established method names as
`createMcpServer(McpServerDraftRequest)` and `updateMcpServer(McpServerDraftRequest)`
overloads; other methods use user-facing Version and operation names rather
than exposing the internal Lifecycle hosting mechanism.
Explicit methods accept `namespaceId` separately; convenience overloads use
the default namespace. `McpServerDraftRequest`,
`McpServerVersionCommand`, and `McpServerLabelsUpdateRequest` add no
top-level namespace or compatibility `mcpId` selector, and they do not expose
JSON-library types. Historical identity fields inside the reused
`McpServerBasicInfo` content do not participate in lifecycle target resolution.

Runtime AI registration and subscription can remain in `AiService`; broad AI
resource management belongs to `AiMaintainerService`.

## 8. Java Compatibility Rules

- `api`, `client`, and `plugin` modules remain Java 8 compatible unless the
  module policy changes.
- Java SDK JSON serialization and deserialization must go through the neutral
  JSON adapter model defined by the
  [Java SDK JSON Adapter Spec](./sdk-java-json-adapter-spec.md). New public
  SDK APIs must not expose concrete Jackson core/databind types.
- Server-side and maintainer modules follow the repository Java version policy.
- Newly added API methods on Client SDK and Maintainer SDK service interfaces
  (`XxxService`) must declare `@Since` with the first Nacos version that
  supports the method.
- Deprecated Client SDK methods should keep binary compatibility when possible,
  but new designs should point callers to the Maintainer SDK.
- Public model changes should preserve source and binary compatibility where
  practical, especially for objects shared with HTTP and gRPC APIs.

## 9. Documentation References

- Java Client SDK user docs:
  `src/content/docs/next/zh-cn/manual/user/java-sdk` in the Nacos docs project.
- Java Maintainer SDK user docs:
  `src/content/docs/next/zh-cn/manual/admin/maintainer-sdk.md` in the Nacos docs
  project.

## Agent snapshot conversion

The API module provides `AgentConverter<T>` and `AgentConverters.a2a()` in
`com.alibaba.nacos.api.ai.converter`; AgentService has a default a2aConverter()
convenience method. The implementation is internal to the API module, uses the
neutral JSON facade and existing A2A utilities, and adds no client-module or
third-party protocol SDK dependency. Both entrypoints obey the
[Agent API converter contract](../ai/agent-api-spec.md#public-discovery-snapshot-converters),
including input/output isolation, explicit application invocation and uniform
IllegalArgumentException failures. No development-draft bytecode compatibility
fixture is required for the newly introduced AgentService API.

### Native Agent Watch initial delivery

Both Java `subscribeAgent` overloads return `void`; see the initial delivery contract in
[Agent API](../ai/agent-api-spec.md). The manager reuses one per-Listener dispatcher and
notification sequence for current state and later updates, including new Listeners on an
existing Watch. Legacy A2A keeps its return value. Wire contracts remain unchanged.

### Accepted Agent Watch recovery

Only explicit unsubscribe or service shutdown ends an accepted subscription.
Authorized Discover target absence produces UNAVAILABLE; empty/unhealthy endpoints
remain snapshots, while transport/auth/quota/migration failures remain internal.
A successful Discover can deliver changed data even while rebuilding the remote
binding fails. Rejected background submissions stay pending for an independent
submission retry entry point.
HTTP growth quota recovery follows the acknowledged/pending-set contract in the
Agent API spec, without changing HTTP/gRPC wire schemas.

Pending Discover work is coalesced while in flight. Active refresh results and errors
are valid only for the activation under which they started; a late response from a
replaced binding cannot overwrite recovered data or restart stale recovery work.

### Agent Watch Implementation Responsibilities

`AgentWatchManager` composes subscription state and Listener delivery: the manager owns
canonical identity, admission, Discover, binding recovery and removal;
`AgentWatchSubscription` holds current state, activation barriers and recovery progress;
`AgentWatchListenerDispatcher` owns per-Listener delivery, local retry checking, the bounded
default callback executor and callback diagnostics. Subscription state and delivery share the
manager's existing state monitor. Reading current state, advancing delivery progress,
cancellation and check generations remain atomic under that monitor. User code and remote
Discover execute outside it. This separation adds no state copies, executors or public APIs.

All three observation strategies share that state and delivery path: gRPC Watch receives
server hints; HTTP Watch obtains changes through batch long polling; Discover polling
periodically triggers authoritative queries when no usable Watch binding is available.
Polling neither invokes HTTP Watch nor chooses HTTP versus gRPC for Discover; query routing
still follows SDK transport configuration. HTTP long polling and periodic Discover are
different observation strategies.

### Latest-State Agent Listener Delivery

The manager retains only current state and sequence per canonical Watch, plus a handled
sequence and one in-flight delivery per Listener. A one-second check on existing background
execution resources retries local delivery differences; rejected check submissions reuse
background submission recovery. Checking only compares local state and submits asynchronous
work: it does not Discover or invoke getExecutor/onEvent. Initial, absent and restored states
share this path and intermediate states may coalesce. SDK/user executor rejection and
getExecutor failure release the in-flight flag and retain the difference. An onEvent invocation
that has started counts as a handled attempt even when it throws, avoiding automatic repeated
side effects. Task identity isolates late submission failures and cancellation. Queued tasks
capture no historical snapshots; invocation copies current state. Removal drops Listener
records, last removal/shutdown stops checking, and stale tasks cannot deliver.

Failure logs use bounded categories for rate limiting and include Watch/Listener identity,
operation, error code, failure count, retry delay and actionable stack traces. Background
recovery and callback submission recovery log summaries. Local checking also observes long
running/queued callbacks without logging full Cards or authentication material. User code
remains isolated from Discover/connection threads and retained memory is independent of
the number of changes.

### Discover notification attribution

Notification-triggered queries and retries of the same refresh carry
`X-Nacos-Agent-Discovery-Trigger: watch-notify` through HTTP headers or gRPC request
headers. Initialization, handshake reconciliation, and polling fallback omit it.
Coalescing, concurrent refresh, recovery, and compatibility rules are defined in the
[Agent API spec](../ai/agent-api-spec.md).

### Agent request construction

The API module exposes connection-free `AgentRequestBuilder` chains following the
[Agent API builder contract](../ai/agent-api-spec.md). Existing SDK/server A2A facades
and migration reuse the conversion kernel while retaining compatibility projection.
Java SDK IT covers real publication, endpoint replacement, conversion, validation and isolation.
