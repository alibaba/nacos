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

# 默认鉴权插件实现规范

## 范围

默认鉴权实现包当前提供 `nacos` 和 `ldap` 两个鉴权插件。`nacos` 插件提供用户名/密码登录、
token 认证、RBAC 权限管理，以及 AI 资源使用的默认可见性集成。它实现
[鉴权插件规范](auth-plugin-spec.md)、共享的[鉴权与权限规范](auth-permission-spec.md)
和[可见性插件规范](visibility-plugin-spec.md)。

Java 客户端为默认插件暴露的用户名/密码和 token 流程提供
`NacosClientAuthServiceImpl`。RAM、OIDC 等其他内置客户端鉴权服务属于 Java Client SDK
鉴权扩展，由 [Java SDK 实现规范](../sdk/sdk-java-impl-spec.md)和
[鉴权插件规范](auth-plugin-spec.md)定义，不属于本文描述的服务端默认插件实现。

默认实现用于在可信内网环境中降低误用风险。它不是面向恶意公网环境的完整强鉴权方案。
如果需要暴露到公网，应使用外部安全边界，或选择更强的鉴权插件。

## 鉴权框架配置

| 配置 | 目的 | Nacos 3.3 起默认值 |
|------|------|--------------------|
| `nacos.core.auth.enabled` | 启用通用鉴权系统和 Open API、Java SDK、gRPC 请求鉴权。 | `true` |
| `nacos.core.auth.admin.enabled` | 启用 Admin API 鉴权。 | `true` |
| `nacos.core.auth.console.enabled` | 启用 Console API 鉴权和默认登录行为。 | `true` |
| `nacos.plugin.auth.type` | 启动时选择鉴权插件；`nacos.core.auth.system.type` 是历史 alias。 | `nacos` |
| `nacos.core.auth.server.identity.key` | 服务端之间调用的身份 key。 | 无共享默认值 |
| `nacos.core.auth.server.identity.value` | 服务端之间调用的身份 value。 | 无共享默认值 |

这些配置负责鉴权模块、API 范围、启动期插件选择和服务端身份，不属于 `auth:nacos` 插件
自身的配置项。插件选择需要重启生效，服务端身份值必须由部署环境独立配置。

显式配置的鉴权范围值优先于默认值。特别是，应用分发身份期间仍可以使用
`nacos.core.auth.enabled=false` 保持兼容。开启使用默认插件的鉴权范围需要部署环境独立的 token
secret；开启 Client 鉴权还要求服务端之间调用使用的 identity key/value 非空。发行包启动脚本可以生成
或迁移这些值，embedded 和自定义部署必须显式提供。

## 统一管理的插件配置

`nacos` 实现直接实现 `PluginConfigSpec`，并以可配置插件 `auth:nacos` 注册。其 canonical
配置前缀为 `nacos.plugin.auth.nacos.`。

| item key | canonical 静态 key | 历史静态 alias | 类型 | 生效模式 | 默认值 | 敏感 |
|----------|--------------------|----------------|------|----------|--------|------|
| `token.secret.key` | `nacos.plugin.auth.nacos.token.secret.key` | `nacos.core.auth.plugin.nacos.token.secret.key` | String | `RESTART` | 空 | 是 |
| `token.expire.seconds` | `nacos.plugin.auth.nacos.token.expire.seconds` | `nacos.core.auth.plugin.nacos.token.expire.seconds` | Number | `RUNTIME` | `18000` | 否 |
| `token.cache.enable` | `nacos.plugin.auth.nacos.token.cache.enable` | `nacos.core.auth.plugin.nacos.token.cache.enable` | Boolean | `RUNTIME` | `false` | 否 |
| `caching.enabled` | `nacos.plugin.auth.nacos.caching.enabled` | `nacos.core.auth.caching.enabled` | Boolean | `RUNTIME` | `true` | 否 |
| `anonymous.ai.enabled` | `nacos.plugin.auth.nacos.anonymous.ai.enabled` | `nacos.core.auth.nacos.anonymous.ai.enabled` | Boolean | `RUNTIME` | `false` | 否 |
| `token.fingerprint.required` | `nacos.plugin.auth.nacos.token.fingerprint.required` | 无 | Boolean | `RUNTIME` | `false` | 否 |

`token.expire.seconds` 必须大于零。当任一 Nacos API 鉴权范围需要 token 能力时，
`token.secret.key` 必须是有效的 Base64 内容，且解码后不少于 32 字节。token 密钥必须由
部署环境独立设置，使用默认值或共享值是不安全的。插件管理 API 必须返回脱敏后的密钥，
并禁止通过运行时更新修改该字段。

canonical key 与历史 alias 同时存在时，canonical key 优先。历史 alias 为兼容已有部署
继续可读，并在使用时输出不包含配置值的迁移提示。运行时和 localOnly 更新使用表中的
item key，并遵循 [Nacos 插件化规范](../plugin/plugin-spec.md)定义的 source 完整 Map 语义。

插件持有不可变的 effective 配置快照。应用新快照时更新 token 过期时间、token 缓存选择、
鉴权信息缓存和匿名访问，消费者不再直接读取 Spring 环境。JWT parser 由已接受的
restart-only 密钥构建。开启 token 缓存时，在同一个基础 manager 外选择缓存包装；关闭时
切回基础 manager，并清空 token 缓存。token 过期时间变化时也会清空包装缓存，使下一次
取 token 使用新的运行时有效期；已经返回给客户端的 token 仍按签名中的原过期时间有效。

独立部署 Console 时，Console 本地 auth initializer 会在开始接收请求前，从
`STATIC > DEFAULT` 对内置 `auth:nacos` 应用配置，使稳定的 `TokenManagerDelegate` 完成具体
token manager 初始化。LDAP 等身份提供方仍消费 `auth:nacos` 持有的 token 和授权基础设施，
因此所有可配置鉴权实现都要执行 apply，只有当前选中实现接收可选的启动生命周期回调。

`ldap` 实现同样实现 `PluginConfigSpec`，并以可配置插件 `auth:ldap` 注册。其 canonical
配置前缀为 `nacos.plugin.auth.ldap.`。

| item key | canonical 静态 key | 历史静态 alias | 类型 | 生效模式 | 默认值 | 敏感 |
|----------|--------------------|----------------|------|----------|--------|------|
| `url` | `nacos.plugin.auth.ldap.url` | `nacos.core.auth.ldap.url` | String | `RESTART` | `ldap://localhost:389` | 否 |
| `base-dn` | `nacos.plugin.auth.ldap.base-dn` | `nacos.core.auth.ldap.basedc` | String | `RESTART` | `dc=example,dc=org` | 否 |
| `timeout` | `nacos.plugin.auth.ldap.timeout` | `nacos.core.auth.ldap.timeout` | Number | `RESTART` | `3000` | 否 |
| `user-dn` | `nacos.plugin.auth.ldap.user-dn` | `nacos.core.auth.ldap.userDn` | String | `RESTART` | `cn=admin,dc=example,dc=org` | 否 |
| `password` | `nacos.plugin.auth.ldap.password` | `nacos.core.auth.ldap.password` | String | `RESTART` | `password` | 是 |
| `filter-prefix` | `nacos.plugin.auth.ldap.filter-prefix` | `nacos.core.auth.ldap.filter.prefix` | String | `RESTART` | `uid` | 否 |
| `case-sensitive` | `nacos.plugin.auth.ldap.case-sensitive` | `nacos.core.auth.ldap.case.sensitive` | Boolean | `RESTART` | `true` | 否 |
| `ignore-partial-result-exception` | `nacos.plugin.auth.ldap.ignore-partial-result-exception` | `nacos.core.auth.ldap.ignore.partial.result.exception` | Boolean | `RESTART` | `false` | 否 |

`timeout` 单位为毫秒且必须大于零。插件管理 API 必须对绑定密码脱敏。第一阶段 LDAP 自有
字段全部为 `RESTART`，因此运行时或 local-only 更新只要新增、修改或移除这些字段都必须
拒绝。

canonical key 与历史 alias 同时存在时 canonical key 优先。历史模板中的
`nacos.core.auth.ldap.userdn` 没有生产读取点，且原本想表达的 user DN pattern 语义不明确，
因此不作为兼容 alias。

LDAP 插件持有不可变的 effective 配置快照。Spring LDAP context 和 template 从已接受快照
延迟构建，LDAP 消费者不再通过第二套 `@Value` 属性读取配置。LDAP 只改变身份认证方式；
token 签名和有效期、Nacos 用户与角色存储及授权仍使用 `auth:nacos` 配置的基础设施，相关
共享字段不复制到 `auth:ldap` definitions。

## 身份

插件接受以下身份输入：

| 输入 | 用途 |
|------|------|
| `Authorization: Bearer ...` | token 认证。 |
| `accessToken` | 通过请求参数或 header 进行 token 认证。 |
| `username` 和 `password` | 登录或直接用户名/密码认证。 |
| 服务端身份 key/value | 服务端之间调用的身份。 |

认证成功后，插件会向 `IdentityContext` 补充已认证的 Nacos 用户和用户 ID。全局管理员状态由
用户角色模型推导。

### 凭据变更后的 token 失效

登录签发的 token 携带口令指纹声明（`pwd`）：用户已存储（已编码）口令 hash 的 SHA-256
摘要前 128 位，以无填充 Base64URL 编码（22 个字符），不涉及明文口令。由于存储的 hash 带随机盐，删除用户后以相同用户名、甚至
相同口令重建，也会得到不同的指纹。该机制不需要 token 吊销列表，也不修改数据库表结构。

token 认证先校验签名和过期时间，再校验 token 主体仍然存在，且 token 指纹与主体当前存储
口令 hash 的指纹一致：

- 删除用户、修改口令或重建同名用户后，此前签发的带指纹 token 认证失败。
- 角色和权限变更不影响 token，仍在每次请求时通过正常授权生效。
- `caching.enabled` 为 `true` 时，用户查询复用用户缓存；指纹按已加载用户计算一次并缓存，
  请求路径不重复计算摘要。token 与缓存中的用户不一致时，会从存储中重新加载该用户一次，
  使其它节点在缓存刷新周期内新建的用户或修改的口令不会误拒合法 token。本节点上的用户
  写操作只刷新被修改的那一条缓存。其它节点上的变更最迟在本节点下一次用户缓存刷新
  （15 秒）后使旧 token 失效；`caching.enabled=false` 时立即生效。
- `token.cache.enable=true` 时，用户再次登录会从 token 缓存中淘汰旧口令对应的 token，
  缓存不会返回指纹与当前口令不一致的 token。
- LDAP 登录签发的 token 绑定 `LDAP_` 影子用户的指纹；删除影子用户即可使其失效。

**滚动升级期间的临时兼容**

`nacos.plugin.auth.nacos.token.fingerprint.required` 是仅用于升级过渡的临时配置，
控制是否接受不带指纹的旧 token。对于带有指纹的 token，服务端始终校验指纹。

- 设为 `false` 时，只要用户仍存在，签名和有效期校验通过的旧 token 仍可使用。
  删除用户会使旧 token 失效，修改口令则不会。接受旧 token 时会输出限频告警。
- 设为 `true` 时，服务端在查询用户之前就会拒绝不带指纹的 token。

旧版服务端会忽略新增的指纹声明。滚动升级期间，只要旧节点仍可能签发 token，
已升级节点就应保持 `false`。最后一个签发节点升级完成后，等所有旧 token 过期，
再在所有节点上设为 `true`。等待时间应按升级前使用过的最长 token 有效期
（`token.expire.seconds`）计算。调短配置不会缩短已签发 token 的有效期。

以下版本计划为暂定安排。

| 目标版本 | 迁移行为 |
| --- | --- |
| 3.3.2 | 引入该配置，默认值为 `false`。 |
| 3.4.0 | 默认值改为 `true`，升级过渡期间仍可显式设置为 `false`。 |
| 3.5.0 或 3.6.0，最迟 4.0 | 移除该配置，强制校验指纹。 |

Console 到服务端的远程用户服务保持现有缓存行为：缓存口令与 token 不一致时不会重新加载
用户，因此独立部署 Console 时，口令变更在下一次用户缓存刷新后生效。

匿名 AI 访问只有在以下条件同时满足时才允许：

- 端点标记该请求允许匿名访问。
- `auth:nacos` 的 `anonymous.ai.enabled` 已启用。
- 默认插件将请求接受为内置匿名身份。

只有当请求没有显式提供任何默认鉴权凭据 key 时，才允许降级为匿名身份。提供
`Authorization`、`accessToken`、`username` 或 `password` 都视为显式凭据存在，
即使对应值为空白也一样。如果这些凭据为空白或无效，插件必须返回认证失败，而不能降级为
匿名身份。在 HTTP 过滤器层，身份或权限校验失败会被转换为 HTTP 403 的
`ACCESS_DENIED` 响应；插件级失败码和消息可以保留在响应详情中。

开启匿名访问后，只会立即开启匿名身份接受。后台协调任务随后保证保留的匿名用户和角色
存在；首次初始化时增加 `public:*:ai/*` 读权限，并最后写入匿名角色绑定，将该绑定作为
持久化完成标记。多节点并发创建发生冲突时，只有重新读取到预期持久化状态才视为成功。

如果匿名角色绑定已经存在，则视为已经初始化，协调任务不会重新补回宽泛的默认权限，
从而保留管理员自定义的匿名权限范围。关闭匿名访问只会停止匿名身份接受，不删除保留的
用户、角色或权限。协调任务的本地状态只用于减少数据库操作，不参与鉴权判断；当找不到
匹配的角色或权限时，普通 RBAC 权限校验仍然必须拒绝匿名身份。

## 默认 Java 客户端鉴权集成

默认插件对应的 Java 客户端侧集成为 `NacosClientAuthServiceImpl`。它通过客户端鉴权 SPI
加载，并在配置了 `username` 和 `password` 时调用默认 `/v3/auth/user/login` API。

| 客户端实现 | 身份材料 | 契约 |
|------------|----------|------|
| `NacosClientAuthServiceImpl` | `username`、`password` 和 `accessToken`。 | 通过默认鉴权 API 登录，附加返回的 `accessToken`，并在 token 过期前刷新。 |

该集成不得修改请求 payload，只提供当前服务端鉴权插件消费的身份材料。
[RAM](ram-auth-plugin-spec.md)、[OIDC](oidc-auth-plugin-spec.md) 等其他客户端鉴权实现作为
Java Client SDK 扩展在 [Java SDK 实现规范](../sdk/sdk-java-impl-spec.md)中描述。

### 登录响应兼容性

`/v3/auth/user/login` 和遗留 v1 登录路由的默认鉴权登录成功响应保持为平铺 token 对象，
包含 `accessToken`、`tokenTtl`、`globalAdmin` 和 `username`。该响应不使用 `Result<T>`
包装，因为已发布的 Java 客户端会直接解析这一平铺结构。

用户名不存在、密码错误或凭据为空时，必须返回相同的 HTTP 403 状态和相同的通用
`User not found! Please check user exist or password is right!` 响应体，HTTP 状态和响应体不得
泄露用户名是否存在。未知用户认证不执行密码哈希比对，避免攻击者使用任意用户名迫使服务端执行高 CPU
开销的密码编码操作。用户存储或 token 签发的非预期故障属于运行异常，不得转换为凭据错误。

## RBAC 存储模型

外部存储的用户、角色、权限持久化 Bean 必须在第一次访问前完成数据源初始化；
普通 JVM 与 AOT 运行均须遵守此要求。用于 AOT 的 Bean 定义必须暴露实现类型上的生命周期
回调，不得仅因工厂方法声明接口类型而丢失 `@PostConstruct`。此要求不改变普通 JVM
的 Bean 名称、实现选择、初始化顺序或鉴权 API 契约。

默认插件存储：

| 对象 | 含义 |
|------|------|
| `User` | 用户名和密码身份。 |
| `RoleInfo` | 分配给用户名的角色。 |
| `PermissionInfo` | 分配给角色的资源和动作。 |

`ROLE_ADMIN` 是全局管理员角色。拥有该角色的用户可以访问所有资源和控制台管理操作。

用户、角色和权限的模糊搜索先转义反斜杠（`\`），再转义 `_` 以按字面量匹配，最后将 Nacos 通配符 `*`
转换为 SQL `LIKE` 通配符 `%`。

反斜杠只在部分数据库上是 `LIKE` 的默认转义字符，因此嵌入式存储显式声明 `ESCAPE '\'`。
该子句只作用于紧邻其前的那一个 `LIKE` 谓词，所以组合多个模糊过滤条件的查询必须在每个谓词之后都重复声明该子句。

该规则适用于同一资源的所有模糊查询入口，而不仅是分页搜索。控制台名称联想所依赖的名称搜索
（`findRoleNames`、`findUserNames`）必须与分页搜索采用相同的转义方式，使同一个关键字在两者中
选出相同的记录。

## 权限资源格式

默认资源权限使用：

```text
{namespaceId}:{group}:{signType}/{resourceName}
```

示例：

| 资源 | 示例 |
|------|------|
| 配置数据 | `public:DEFAULT_GROUP:config/example.properties` |
| 注册发现服务 | `public:DEFAULT_GROUP:naming/com.example.Service` |
| 控制台用户 | `console/users` |
| 控制台角色 | `console/roles` |
| 控制台权限 | `console/permissions` |
| 可见性权限 | `@@visibility/public/mcp/example-mcp` |

规则：

- 权限资源中可以使用 `*` 作为通配符。
- group 为空时，权限检查会在 group 段使用 `*`。
- resource name 为空时，资源名段会变成 `*`。
- 存储资源以 `:` 开头时，会补充默认命名空间 `public`。
- `SPECIFIED` 资源直接使用显式资源字符串。
- 存储动作可以是 `r`、`w` 或 `rw`。

非管理员角色不得管理控制台用户、角色或权限。

## 默认鉴权 API

默认插件拥有以下 v3 API 族：

| 路径 | 目的 |
|------|------|
| `/v3/auth/user` | 用户管理和密码更新。 |
| `/v3/auth/user/login` | 登录和 token 签发。 |
| `/v3/auth/user/admin` | 当不存在全局管理员时进行管理员初始化。 |
| `/v3/auth/role` | 角色管理。 |
| `/v3/auth/permission` | 权限管理。 |
| `/v3/auth/visibility` | 显式资源可见性授权管理。 |

管理端点必须使用控制台域的 `@Secured` 资源保护，例如 `console/users`、
`console/roles`、`console/permissions` 和 `console/user/password`。

登录端点是有意公开的。管理员初始化端点只在无管理员初始化状态下有意暴露；一旦全局管理员
已经存在，必须拒绝该端点。这些 API 属于 [V3 API 范围](../http-api/v3-api-surface.md)，
并必须遵守 [HTTP 鉴权规范](../http-api/authorization-spec.md)。

可见性授权 API 属于插件自有接口，而不是任何领域 controller 家族的一部分。它使用
`ApiType.ADMIN_API` 与 identity-only 请求鉴权，并在授权服务层执行资源管理权限判断。
启用鉴权时，只有资源 owner 或全局管理员可以对该资源执行 grant 或 revoke
显式可见性授权。

## 默认可见性实现

默认可见性实现名称同样为 `nacos`，当前用于 AI 资源。

默认行为：

- 新建 `agent`、`mcp` 资源默认 `PUBLIC`；其他类型保持默认 `PRIVATE`。这仅是首建默认值，
  发布时不得重置已有 scope。
- 全局管理员可以读写所有具备可见性语义的资源。
- 资源 owner 可以读写该资源。
- `PUBLIC` 资源可以被非 owner 读取。
- 显式可见性权限可以通过鉴权插件授予访问。
- 匿名 AI 读访问只能通过匿名 AI 显式选择路径开启。
- 读拒绝可以返回 not found，以隐藏资源存在性。
- 写拒绝返回 access denied。

显式可见性权限资源使用：

```text
@@visibility/{namespaceId}/{resourceType}/{resourceName}
```

默认 RBAC `permissions.resource` 列必须保存完整、精确的 canonical 资源字符串。
该列至少需要支持 512 个字符，以避免命名空间资源持久化时被截断。资源匹配语义是精确且
大小写敏感的；因此默认 MySQL schema 对该列使用 `utf8mb4_bin`，并为
`permissions` 表使用 `ROW_FORMAT=DYNAMIC`，以保证现有 `(role, resource, action)`
索引在 `utf8mb4` 下可用。

已有 MySQL 部署在应用升级 SQL 前，应检查 MySQL 版本、InnoDB page size、row format
以及当前 `permissions` 表结构。运维人员必须先配置兼容的 InnoDB 存储模式，再执行
MySQL 迁移，以确保现有 `UNIQUE(role, resource, action)` 索引能够接受扩展后的
`utf8mb4` resource 列。

本次变更的升级脚本通过 `distribution/conf` 交付：

| 数据库 | 升级脚本 | 精确 schema 变更 |
|--------|----------|------------------|
| MySQL | `mysql-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions ROW_FORMAT=DYNAMIC, MODIFY COLUMN resource VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;` |
| Derby | `derby-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions ALTER COLUMN resource SET DATA TYPE VARCHAR(512);` |
| PostgreSQL | `pg-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions ALTER COLUMN resource TYPE VARCHAR(512);` |
| Oracle | `oracle-upgrade-visibility-permission-resource.sql` | `ALTER TABLE permissions MODIFY (resource VARCHAR2(512 CHAR) NOT NULL);` |

MySQL 脚本包含以下预检查：

```sql
SELECT VERSION();
SHOW VARIABLES LIKE 'innodb_page_size';
SHOW VARIABLES LIKE 'innodb_default_row_format';
SHOW CREATE TABLE permissions;
```

这些脚本只扩展原始 canonical resource 列，不得添加仅服务于授权列表反查的
`permissions(resource, action, role)` 或 `roles(role, username)` 索引。
面向运维人员的升级说明见
[`doc/visibility-permission-resource-upgrade.md`](../../../doc/visibility-permission-resource-upgrade.md)。

当前支持资源的显式可见性授权通过以下接口管理：

```text
POST /v3/auth/visibility
DELETE /v3/auth/visibility
```

两个端点均使用 `ApiType.ADMIN_API` 保护。

授权行为：

- 只读授权存储为动作 `r`。
- 写或读写授权请求统一存储为 `rw`，并且 `rw` 在列表/搜索查询建议中隐式包含读权限。
- 授权数据复用默认 RBAC 持久化，在鉴权后端以插件自有的内部角色和权限形式存储。
- 默认实现最多为每个被授权用户创建一个保留的内部可见性角色。角色名必须确定性生成、
  对被授权用户唯一，并受限于现有角色名列长度。资源和动作信息只能存储在绑定到该角色
  的权限行中，不得编码进角色名。
- 列表/搜索鉴权必须从调用方保留可见性角色绑定的实际权限行推导显式可见资源。只有角色
  绑定、但没有匹配权限行时，不得授予可见性。
- 资源存在性和 owner 元数据通过领域提供的可见性资源定位桥接解析，而不是让鉴权插件直接
  编译依赖领域持久化类型。

范围查询必须组合基础可见性谓词和显式授权资源。当前默认实现已经暴露显式授权资源结构；
默认可见性实现会从授权服务填充显式授权资源，使列表/搜索路径能够返回授权给当前调用方
的私有资源。

对于 AI 列表和搜索路径，可见性必须在 count 和分页查询前转换为仓储层查询条件。这可以让
`totalCount` 与可见资源集合保持一致，并避免全量加载后在内存中过滤。

## 兼容性

旧端点或兼容端点可以为已有客户端保留，但新的文档和新的开发应以 v3 鉴权 API 以及本文档
定义的插件契约为准。

Nacos 3.3 只修改 Client API 鉴权的默认值。缺失 `nacos.core.auth.enabled` 的配置和新的发行包模板
都会开启 Client 鉴权。已有配置显式包含 `nacos.core.auth.enabled=false` 时继续关闭，显式环境变量或
部署工具值仍然优先。运维人员可以在显式关闭期间先分发 Client 凭据，再把可运行时刷新的开关应用到
每个集群成员。

统一管理表中的历史静态 alias 继续兼容。新的发行版模板使用 canonical key，并在注释中
标明历史 key。canonical token 密钥缺失或为空时，启动脚本会把合法的历史密钥迁移到
canonical key；二者同时存在时 canonical 值优先。迁移过程不得输出密钥内容。

## 待处理问题

- `ldap` 插件已经通过 `PluginConfigSpec` 接管 LDAP 连接和查找配置，但仍消费由
  `auth:nacos` 配置的 token、用户、角色和授权基础设施。后续应把这些共享能力迁移到显式的
  auth 模块服务，使身份提供方插件不再依赖默认插件的配置所有权。
