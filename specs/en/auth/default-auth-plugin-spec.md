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

# Default Auth Plugin Implementation Spec

## Scope

The default auth implementation package currently provides the `nacos` and
`ldap` auth plugins. The `nacos` plugin provides username/password login, token
authentication, RBAC permission management, and the default visibility
integration used by AI resources. It implements the
[Auth Plugin Spec](auth-plugin-spec.md), the shared
[Auth And Permission Spec](auth-permission-spec.md), and the
[Visibility Plugin Spec](visibility-plugin-spec.md).

The Java client provides `NacosClientAuthServiceImpl` for the username/password
and token flow exposed by the default plugin. Other built-in client auth
services, such as RAM and OIDC, are Java Client SDK auth extensions and are
specified by the [Java SDK Implementation Spec](../sdk/sdk-java-impl-spec.md)
and the [Auth Plugin Spec](auth-plugin-spec.md), not by this server-side default
plugin implementation.

The default implementation is intended to reduce accidental misuse in trusted
internal networks. It is not a full strong-auth solution for hostile public
networks. Public exposure requires an external security boundary or a stronger
auth plugin.

## Auth Framework Configuration

| Configuration | Purpose | Default since Nacos 3.3 |
|---------------|---------|-------------------------|
| `nacos.core.auth.enabled` | Enable the general auth system and Open API, Java SDK, and gRPC request auth. | `true` |
| `nacos.core.auth.admin.enabled` | Enable Admin API auth. | `true` |
| `nacos.core.auth.console.enabled` | Enable Console API auth and default login behavior. | `true` |
| `nacos.plugin.auth.type` | Select the auth plugin at startup; `nacos.core.auth.system.type` is the legacy alias. | `nacos` |
| `nacos.core.auth.server.identity.key` | Server-to-server identity key. | No shared default |
| `nacos.core.auth.server.identity.value` | Server-to-server identity value. | No shared default |

These settings control the auth module, API scopes, startup plugin selection,
and server identity. They are not configuration items owned by `auth:nacos`.
Plugin selection requires restart. Server identity values must be
deployment-specific.

An explicitly configured auth-scope value overrides the default. In
particular, `nacos.core.auth.enabled=false` remains the supported compatibility
setting while applications are being prepared with credentials. Enabling a
scope that uses the default plugin requires a deployment-specific token secret,
and enabling Client auth also requires non-empty server identity key/value for
server-to-server calls. Distribution startup scripts may generate or migrate
these values, but embedded and custom deployments must supply them explicitly.

## Managed Plugin Configuration

The `nacos` implementation directly implements `PluginConfigSpec` and is
registered as configurable plugin `auth:nacos`. Its canonical configuration
prefix is `nacos.plugin.auth.nacos.`.

| Item key | Canonical static key | Legacy static alias | Type | Effect | Default | Sensitive |
|----------|----------------------|---------------------|------|--------|---------|-----------|
| `token.secret.key` | `nacos.plugin.auth.nacos.token.secret.key` | `nacos.core.auth.plugin.nacos.token.secret.key` | String | `RESTART` | Empty | Yes |
| `token.expire.seconds` | `nacos.plugin.auth.nacos.token.expire.seconds` | `nacos.core.auth.plugin.nacos.token.expire.seconds` | Number | `RUNTIME` | `18000` | No |
| `token.cache.enable` | `nacos.plugin.auth.nacos.token.cache.enable` | `nacos.core.auth.plugin.nacos.token.cache.enable` | Boolean | `RUNTIME` | `false` | No |
| `caching.enabled` | `nacos.plugin.auth.nacos.caching.enabled` | `nacos.core.auth.caching.enabled` | Boolean | `RUNTIME` | `true` | No |
| `anonymous.ai.enabled` | `nacos.plugin.auth.nacos.anonymous.ai.enabled` | `nacos.core.auth.nacos.anonymous.ai.enabled` | Boolean | `RUNTIME` | `false` | No |
| `token.fingerprint.required` | `nacos.plugin.auth.nacos.token.fingerprint.required` | None | Boolean | `RUNTIME` | `false` | No |

`token.expire.seconds` must be greater than zero. When any Nacos API auth scope
needs token support, `token.secret.key` must be a valid Base64 value that
decodes to at least 32 bytes. A token secret must be deployment-specific; a
default or shared value is unsafe. The secret is returned in masked form by
plugin management APIs and cannot be changed through a runtime update.

The canonical key wins when it and a legacy alias are both present. Legacy
aliases remain readable for compatibility and produce migration diagnostics
without logging configuration values. Runtime and local-only updates use the
item keys in the table and follow the common full-source-map semantics from the
[Nacos Plugin Spec](../plugin/plugin-spec.md).

The plugin owns an immutable effective configuration snapshot. Applying a new
snapshot updates token expiration, token-cache selection, authorization cache
behavior, and anonymous access without making those consumers read Spring
environment properties directly. The JWT parser is created from the accepted
restart-only secret. Enabling token caching selects a cache wrapper around the
same base manager. Disabling token caching switches back to the base manager
and clears the token cache. Changing token expiration also clears the wrapper
cache so the next token request uses the accepted runtime lifetime; tokens
already returned to clients remain valid until their signed expiration.

In an independently deployed Console, the Console-local auth initializer applies the built-in
`auth:nacos` configuration from `STATIC > DEFAULT` before requests are accepted. This initializes
the stable `TokenManagerDelegate` with its concrete token managers. All configurable auth
implementations are applied because identity providers such as LDAP continue to consume token and
authorization infrastructure owned by `auth:nacos`; only the selected implementation receives the
optional startup lifecycle callback.

The `ldap` implementation also implements `PluginConfigSpec` and is registered
as configurable plugin `auth:ldap`. Its canonical configuration prefix is
`nacos.plugin.auth.ldap.`.

| Item key | Canonical static key | Legacy static alias | Type | Effect | Default | Sensitive |
|----------|----------------------|---------------------|------|--------|---------|-----------|
| `url` | `nacos.plugin.auth.ldap.url` | `nacos.core.auth.ldap.url` | String | `RESTART` | `ldap://localhost:389` | No |
| `base-dn` | `nacos.plugin.auth.ldap.base-dn` | `nacos.core.auth.ldap.basedc` | String | `RESTART` | `dc=example,dc=org` | No |
| `timeout` | `nacos.plugin.auth.ldap.timeout` | `nacos.core.auth.ldap.timeout` | Number | `RESTART` | `3000` | No |
| `user-dn` | `nacos.plugin.auth.ldap.user-dn` | `nacos.core.auth.ldap.userDn` | String | `RESTART` | `cn=admin,dc=example,dc=org` | No |
| `password` | `nacos.plugin.auth.ldap.password` | `nacos.core.auth.ldap.password` | String | `RESTART` | `password` | Yes |
| `filter-prefix` | `nacos.plugin.auth.ldap.filter-prefix` | `nacos.core.auth.ldap.filter.prefix` | String | `RESTART` | `uid` | No |
| `case-sensitive` | `nacos.plugin.auth.ldap.case-sensitive` | `nacos.core.auth.ldap.case.sensitive` | Boolean | `RESTART` | `true` | No |
| `ignore-partial-result-exception` | `nacos.plugin.auth.ldap.ignore-partial-result-exception` | `nacos.core.auth.ldap.ignore.partial.result.exception` | Boolean | `RESTART` | `false` | No |

The timeout is expressed in milliseconds and must be greater than zero. The
bind password is masked by plugin management APIs. All LDAP-owned fields are
restart-only in the first managed version, so runtime and local-only updates
that add, modify, or remove one of these fields are rejected.

Canonical keys take precedence over the legacy aliases. The unused historical
template key `nacos.core.auth.ldap.userdn` is not a supported alias because no
production implementation consumed it and its intended user-DN-pattern
semantics were ambiguous.

The LDAP plugin owns an immutable effective configuration snapshot. Spring
LDAP context and template construction reads that accepted snapshot lazily;
LDAP consumers do not read a second set of `@Value` properties. LDAP changes
identity authentication only. Token signing and lifetime, Nacos user and role
storage, and authorization continue to use the infrastructure configured by
`auth:nacos`; those shared settings are not duplicated in `auth:ldap`
definitions.

## Identity

The plugin accepts these identity inputs:

| Input | Usage |
|-------|-------|
| `Authorization: Bearer ...` | Token authentication. |
| `accessToken` | Token authentication through request parameter or header. |
| `username` and `password` | Login or direct username/password authentication. |
| Server identity key/value | Server-to-server request identity. |

After successful authentication, the plugin enriches `IdentityContext` with the
authenticated Nacos user and user id. Global administrator status is derived from
the user role model.

### Token Revocation on Credential Changes

Tokens issued at login carry a password fingerprint claim (`pwd`): the first
128 bits of the SHA-256 digest of the user's stored, already encoded password
hash, Base64URL encoded without padding (22 characters). The raw
password is never used. Because the stored hash is salted, deleting a user and
recreating it, even with the same username and password, produces a different
fingerprint. No token revocation list and no database schema change is needed.

Token authentication verifies the signature and expiration first, then checks
that the token subject still exists and that the token fingerprint matches the
fingerprint of the subject's current stored password hash:

- Deleting or recreating a user, or changing the password, invalidates
  previously issued tokens that carry a fingerprint.
- Role and permission changes do not affect tokens. They keep taking effect
  through normal authorization on every request.
- The user lookup reuses the user cache when `caching.enabled` is `true`. The
  fingerprint is computed once per loaded user and memoized, so a request does
  not recompute digests. When the token does not match the cached user, the
  user is reloaded once from storage, so a user created or a password changed on
  another node within the cache refresh interval does not reject a valid token.
  User writes on the local node refresh only the changed cache entry. A change
  made on another node revokes old tokens on the local node at the latest after
  the next user cache refresh (15 seconds); with `caching.enabled=false` the
  change applies immediately.
- With `token.cache.enable=true`, a token issued for a previous password is
  evicted from the token cache when the user logs in again, and the cache never
  returns a token whose fingerprint differs from the current password.
- LDAP logins issue tokens bound to the fingerprint of the `LDAP_` shadow user;
  deleting the shadow user revokes them.

**Temporary compatibility for rolling upgrades**

`nacos.plugin.auth.nacos.token.fingerprint.required` is a temporary migration
setting. It controls acceptance of tokens without a fingerprint. It does not
disable validation of a fingerprint when one is present.

- With `false`, an otherwise valid legacy token is accepted while its user
  exists. Deleting the user invalidates the token, but changing the password
  does not. Accepting a legacy token produces a rate-limited warning.
- With `true`, authentication rejects tokens without a fingerprint before
  looking up the user.

Older servers ignore the new claim. During a rolling upgrade, keep the setting
at `false` on upgraded servers while older servers can still issue tokens.
After upgrading the last issuer, wait for all legacy tokens to expire, then set
the option to `true` on every server. Allow for the longest token lifetime
(`token.expire.seconds`) previously in use. Reducing it does not shorten the
lifetime of an issued token.

The following release targets are tentative.

| Target | Migration behavior |
| --- | --- |
| 3.3.2 | Introduce the setting with a default of `false`. |
| 3.4.0 | Default to `true`. An explicit `false` still permits migration. |
| 3.5.0 or 3.6.0, no later than 4.0 | Remove the setting and always require a fingerprint. |

The Console-to-server remote user service keeps its existing cache behavior:
it does not reload a user whose cached password differs from a token, so in an
independently deployed Console a password change applies at the next user
cache refresh.

Anonymous AI access is allowed only when all of these are true:

- The endpoint marks the request as allowing anonymous access.
- `anonymous.ai.enabled` is enabled in `auth:nacos` configuration.
- The default plugin accepts the request as the built-in anonymous identity.

Anonymous fallback is available only when the request does not explicitly
supply any default-auth credential key. Supplying `Authorization`,
`accessToken`, `username`, or `password` counts as explicit credential
presence even when the supplied value is blank. If such a credential is blank
or invalid, the plugin must return an authentication failure instead of
falling back to anonymous identity. At the HTTP filter layer, failed identity
or authority results are converted to an `ACCESS_DENIED` response with HTTP
403; the plugin-level failure code and message may remain visible in the
response detail.

Enabling anonymous access immediately enables only identity acceptance. A
background reconciler then ensures the reserved anonymous user and role exist.
On first initialization it adds read permission on `public:*:ai/*` and writes
the anonymous role binding last as the durable completion marker. Concurrent
nodes use read-after-conflict verification so duplicate creation is treated as
success only when the expected persisted state is observable.

An existing anonymous role binding is treated as already initialized. The
reconciler does not restore the broad default permission in that case, so
administrator-customized anonymous permission scope is preserved. Disabling
anonymous access stops identity acceptance but does not delete the reserved
user, role, or permissions. Reconciliation state is only a local database-work
optimization and is not an authorization condition: normal RBAC authority
checks still deny the anonymous identity when no matching role or permission is
present.

## Default Java Client Auth Integration

The Java client-side integration for this default plugin is
`NacosClientAuthServiceImpl`. It is loaded through the client auth SPI and uses
the default `/v3/auth/user/login` API when `username` and `password` are
configured.

| Client implementation | Identity material | Contract |
|-----------------------|-------------------|----------|
| `NacosClientAuthServiceImpl` | `username`, `password`, and `accessToken`. | Log in through the default auth API, attach the returned `accessToken`, and refresh the token before expiration. |

This integration must not mutate request payloads. It only provides identity
material consumed by the selected server-side auth plugin. Additional client
auth implementations, including [RAM](ram-auth-plugin-spec.md) and
[OIDC](oidc-auth-plugin-spec.md), are documented as Java Client SDK extensions
in the [Java SDK Implementation Spec](../sdk/sdk-java-impl-spec.md).

### Login Response Compatibility

Successful default-auth login responses from `/v3/auth/user/login` and the
legacy v1 login routes remain a flat token object containing `accessToken`,
`tokenTtl`, `globalAdmin`, and `username`. They are not wrapped in `Result<T>`
because released Java clients parse this flat shape directly.

An unknown username, an incorrect password, or blank credentials must produce
the same HTTP 403 status and the same generic
`User not found! Please check user exist or password is right!` response body.
The HTTP status and response body must not disclose whether the username exists.
Unknown-user authentication does not perform a password hash comparison, so
arbitrary usernames cannot force the server to execute the CPU-intensive
password encoder. Unexpected user storage or token issuance failures are
operational errors and must not be converted into credential failures.

## RBAC Storage Model

External user, role, and permission persistence beans must initialize their datasource before
first use, on both ordinary JVM and AOT paths. AOT bean definitions must expose lifecycle
callbacks declared on the implementation; interface factory return types must not hide
`@PostConstruct`. This does not change ordinary JVM bean names, implementation selection,
initialization order, or authentication API contracts.

The default plugin stores:

| Object | Meaning |
|--------|---------|
| `User` | Username and password identity. |
| `RoleInfo` | Role assigned to a username. |
| `PermissionInfo` | Resource and action assigned to a role. |

`ROLE_ADMIN` is the global administrator role. Users with this role may access
all resources and console management operations.

For fuzzy searches over users, roles, and permissions, escape backslashes (`\`)
first, then escape `_` so that it matches literally, and finally convert the
Nacos wildcard `*` to the SQL `LIKE` wildcard `%`.

A backslash is only the default `LIKE` escape character on some databases, so
the embedded storage declares `ESCAPE '\'` explicitly. The clause qualifies the
single `LIKE` predicate it immediately follows, so a query combining several
fuzzy filters MUST repeat the clause after every one of them.

The rule applies to every fuzzy entry point of a resource, not only to the paged
search. The name searches backing the console autocompletion (`findRoleNames`,
`findUserNames`) MUST escape their argument the same way the paged searches do,
so that one keyword selects the same rows in both.

## Permission Resource Format

Default resource permissions use:

```text
{namespaceId}:{group}:{signType}/{resourceName}
```

Examples:

| Resource | Example |
|----------|---------|
| Config data | `public:DEFAULT_GROUP:config/example.properties` |
| Naming service | `public:DEFAULT_GROUP:naming/com.example.Service` |
| Console users | `console/users` |
| Console roles | `console/roles` |
| Console permissions | `console/permissions` |
| Visibility permission | `@@visibility/public/mcp/example-mcp` |

Rules:

- `*` may be used as a wildcard in permission resources.
- If group is empty, the permission check uses `*` for the group segment.
- If resource name is empty, the resource name segment becomes `*`.
- A stored resource that starts with `:` is interpreted with the default
  namespace `public`.
- `SPECIFIED` resources use the explicit resource string directly.
- Stored actions may include `r`, `w`, or `rw`.

Non-admin roles must not manage console users, roles, or permissions.

## Default Auth APIs

The default plugin owns these v3 API families:

| Path | Purpose |
|------|---------|
| `/v3/auth/user` | User management and password update. |
| `/v3/auth/user/login` | Login and token issuance. |
| `/v3/auth/user/admin` | Administrator bootstrap when no global admin exists. |
| `/v3/auth/role` | Role management. |
| `/v3/auth/permission` | Permission management. |
| `/v3/auth/visibility` | Explicit visibility grant management. |

Management endpoints must be protected by console-scoped `@Secured` resources
such as `console/users`, `console/roles`, `console/permissions`, and
`console/user/password`.

Login is intentionally public. Administrator bootstrap is intentionally exposed
only for the no-admin initialization state and must be rejected after a global
administrator exists. These APIs are part of the
[V3 API Surface](../http-api/v3-api-surface.md) and must follow the
[HTTP Authorization Spec](../http-api/authorization-spec.md).

The visibility grant API is plugin-owned, not part of any domain controller
family. It uses `ApiType.ADMIN_API` with identity-only request authentication
and enforces resource management authority in the grant service. When auth is
enabled, only the resource owner or a global administrator may grant or revoke
explicit visibility access for that resource.

## Default Visibility Implementation

The default visibility implementation is also named `nacos` and is currently
used by AI resources.

Default behavior:

- New `agent` and `mcp` resources default to `PUBLIC`; other resource types retain
  the `PRIVATE` default. This is a creation default, never a publish-time scope reset.
- Global administrators can read and write all visibility-aware resources.
- A resource owner can read and write the resource.
- `PUBLIC` resources can be read by non-owners.
- Explicit visibility permission can grant access through the auth plugin.
- Anonymous AI read access is allowed only through the anonymous AI opt-in path.
- Denied reads may be reported as not found to hide resource existence.
- Denied writes are reported as access denied.

Explicit visibility permission resources use:

```text
@@visibility/{namespaceId}/{resourceType}/{resourceName}
```

The exact canonical resource string must be stored in the default RBAC
`permissions.resource` column. The column must support at least 512 characters
so namespaced resources can be persisted without truncation. Resource matching
is exact and case-sensitive; the default MySQL schema therefore uses
`utf8mb4_bin` for this column and `ROW_FORMAT=DYNAMIC` for the `permissions`
table to keep the existing `(role, resource, action)` indexes valid with
`utf8mb4`.

Existing MySQL deployments should review the MySQL version, InnoDB page size,
row format, and current `permissions` table definition before applying the
upgrade SQL. Operators must configure a compatible InnoDB storage mode before
running the MySQL migration so the existing `UNIQUE(role, resource, action)`
index can accept the enlarged `utf8mb4` resource column.

Upgrade scripts for this change are delivered in `distribution/conf`:

| Database | Upgrade script | Exact schema change |
|----------|----------------|---------------------|
| MySQL | `mysql-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions ROW_FORMAT=DYNAMIC, MODIFY COLUMN resource VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;` |
| Derby | `derby-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions ALTER COLUMN resource SET DATA TYPE VARCHAR(512);` |
| PostgreSQL | `pg-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions ALTER COLUMN resource TYPE VARCHAR(512);` |
| Oracle | `oracle-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions MODIFY (resource VARCHAR2(512 CHAR) NOT NULL);` |

The MySQL script documents these preflight checks:

```sql
SELECT VERSION();
SHOW VARIABLES LIKE 'innodb_page_size';
SHOW VARIABLES LIKE 'innodb_default_row_format';
SHOW CREATE TABLE permissions;
```

These scripts only expand the raw canonical resource column. They must not add
grant-list-only reverse indexes such as `permissions(resource, action, role)` or
`roles(role, username)`.
The operator-facing upgrade note is
[`doc/visibility-permission-resource-upgrade.md`](../../../doc/visibility-permission-resource-upgrade.md).

Explicit visibility grants for currently supported resources are managed through:

```text
POST /v3/auth/visibility
DELETE /v3/auth/visibility
```

Both endpoints are secured with `ApiType.ADMIN_API`.

Grant behavior:

- Read grants store action `r`.
- Write or read-write grant requests store action `rw`, and `rw` implies read
  visibility when list/search queries are advised.
- Grant data reuses the default RBAC persistence by storing plugin-owned
  internal roles and permissions in the auth backend.
- The default implementation creates at most one reserved internal visibility
  role for each grantee user. The role name is deterministic, unique to the
  grantee, and bounded by the existing role-name column. Resource and action
  data must be stored only in permission rows attached to that role, not encoded
  into the role name.
- List/search authorization must derive explicit resources from the actual
  permission rows attached to the caller's reserved visibility role. A role
  binding without a matching permission row must not grant visibility.
- Resource existence and owner metadata are resolved through a domain-provided
  visibility resource locator instead of a direct compile-time dependency from
  the auth plugin to domain persistence types.

Range queries must combine the base visibility predicate with explicitly
authorized resources. The default visibility implementation populates
explicit authorized resources from the grant service so list/search paths can
include private resources that were granted to the caller.

For AI list and search paths, visibility must be converted into repository query
conditions before count and page queries run. This keeps `totalCount` aligned
with the visible resource set and avoids full-load in-memory filtering.

## Compatibility

Legacy or compatibility endpoints may remain for existing clients, but new
documentation and new development should target the v3 auth API and the plugin
contracts defined here.

Nacos 3.3 changes only the default value of Client API authentication. A
missing `nacos.core.auth.enabled` setting and a new distribution template both
enable Client auth. An existing configuration that explicitly contains
`nacos.core.auth.enabled=false` remains disabled, and an explicit environment
or deployment-tool value continues to win. Operators may distribute client
credentials first while the switch is explicitly disabled and then enable the
runtime-refreshable switch on every cluster member.

Legacy static configuration aliases in the managed-plugin table remain
supported. New distribution templates use canonical keys and identify the old
keys in comments. Startup scripts migrate a valid legacy token secret to the
canonical key when the canonical key is absent or empty; when both are set, the
canonical value wins. Secret values must never be printed during migration.

## Pending Issues

- The `ldap` plugin now owns its LDAP connection and lookup configuration
  through `PluginConfigSpec`, but still consumes token, user, role, and
  authorization infrastructure configured by `auth:nacos`. A later refactor
  should move those shared capabilities behind an explicit auth-module service
  so the identity-provider plugin does not depend on default-plugin ownership.
