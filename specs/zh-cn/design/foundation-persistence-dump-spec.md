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

# Nacos 持久化与 Dump 规范

本文定义 Nacos 领域共用的持久化、dump、本地服务缓存和存储模式基础能力。它是
[基础能力规范](foundation-capabilities-spec.md)中持久化与 dump 部分的展开。

## 1. 定位

持久化与 dump 是基础能力，不是领域资源。

它们提供：

- 持久存储选择和生命周期；
- JDBC datasource 初始化、健康状态和事务访问；
- 面向持久化层交互的抽象，包括 database operation、row mapping、事务和 repository 支撑；
- 开启嵌入式集群存储时，通过 CP 复制嵌入式存储；
- 支撑高频读取的本地 dump 文件和 JVM 服务缓存；
- 从持久状态重建本地服务状态的启动和修复流程。

领域规范拥有逻辑 schema、资源身份、校验、鉴权和用户可见行为。持久化基础能力只拥有存储管线，不得
重新定义 Config、Naming、AI 或鉴权资源语义。

持久化中的数据通常带有领域语义。因此，具体 repository 接口和实现可以位于领域模块中，而不一定全部
位于 `persistence` 模块。例如 Config 拥有 `ConfigInfoPersistService` 及其 embedded/external
实现，因为这些操作理解 Config 记录、历史、灰度字段、容量元数据和 Config 可见性规则。

## 2. 存储模式

Nacos 支持两类存储模式：

| 模式 | 当前实现 | 持久事实来源 |
| --- | --- | --- |
| 嵌入式存储 | 通过 `LocalDataSourceServiceImpl` 使用 Derby；选择 `h2` 时在单机模式下使用 H2；集群模式下写入通过 CP 协议排序。 | 单机 Derby 或单机 H2，或 `nacos_config` CP group 加本地 Derby state machine。 |
| 外部存储 | 通过 `ExternalDataSourceServiceImpl` 使用 Hikari 管理的 JDBC datasource。 | 配置的数据源属性和方言规则选出的外部数据库。 |

选择规则：

- 单机模式默认使用嵌入式存储；
- 集群模式默认使用外部存储；
- datasource platform 非空且不是嵌入式引擎 `derby` 或 `h2` 时，选择外部存储；
- 集群模式可以通过 embedded storage 配置开启嵌入式分布式存储；
- 存储模式确定后，`DynamicDataSource` 必须返回匹配的 `DataSourceService`，并在进程内只初始化一次。

存储模式是部署层面的运行选择。领域规范不得因为持久存储模式不同而暴露不同资源身份。

## 3. Datasource 契约

`DataSourceService` 提供存储运行时契约：

- 用于 SQL 执行的 `JdbcTemplate`；
- 用于事务写入的 `TransactionTemplate`；
- 用于诊断的数据源类型和当前 JDBC URL；
- 健康状态；
- 外部存储的主库可写检查。

外部存储规则：

- datasource 属性可以构造一个或多个 Hikari datasource；
- 当存在多个 datasource 时，主库选择使用写探测，并更新当前 `JdbcTemplate` 和 transaction manager；
- 每个 datasource 必须定期健康检查；
- 外部存储健康状态可以根据主库和从库可用性表现为 `UP`、`WARN` 或 `DOWN`；
- datasource reload 必须替换旧连接池，并安全地解绑旧 template。

嵌入式存储规则：

- 本地 Derby 通过 `derby-schema.sql` 初始化；
- 选择 `h2` 时，本地 H2 通过 `h2-schema.sql` 初始化，且只支持单机模式；
- 单机嵌入式存储直接访问本地 Derby；
- 分布式嵌入式存储启动时会清理并重新打开本地 Derby，因为有效状态必须来自 CP log replay 和
  snapshot recovery；
- 嵌入式 CP state machine 上报不可恢复 apply 错误时，Derby 健康状态必须变为 `DOWN`。

数据源方言插件位于 repository 与物理数据库族之间。它可以为数据库平台适配 SQL、mapper、分页、
生成主键和函数行为，但不得改变逻辑数据含义、schema 归属、鉴权或资源身份。参见
[数据源方言插件规范](../plugin/datasource-dialect-plugin-spec.md)。

### 3.1 嵌入式 Derby 运行时契约

嵌入式存储运行时在服务端 Java 17 基线上使用 Derby 10.16.1.1。拆分后的制品职责如下：

| 制品 | 在 Nacos 中的职责 |
| --- | --- |
| `org.apache.derby:derby` | 嵌入式数据库引擎，包含 `org.apache.derby.iapi.jdbc.AutoloadedDriver`。 |
| `org.apache.derby:derbyshared` | 共享运行时类，包含 `org.apache.derby.shared.common.stream.InfoStreams`。 |
| `org.apache.derby:derbytools` | 提供 Nacos 显式加载的 `org.apache.derby.jdbc.EmbeddedDriver`。 |

运行时装配规则：

- 三个制品必须统一使用根 POM 的 `derby.version`，运行时不得混用 Derby 版本；
- 服务端发行包必须在 `plugins/` 下包含三个制品，仅打包引擎 JAR 不足以运行 Nacos 嵌入式存储；
- 直接引用 `EmbeddedDriver` 的模块必须在对应编译或测试 scope 中提供 `derbytools`；使用
  `provided` scope 仍要求发行包在运行时提供该依赖；
- GraalVM runtime hints、反射元数据和运行时初始化配置必须使用所选 Derby 版本中的类位置。
  native-image 集成使用的 Derby 内部类名属于实现细节，不是 Nacos 公共 API。

嵌入式存储选择、数据库目录和逻辑 schema 遵循数据源与领域契约。正常启动使用
`jdbc:derby:...;create=true` URL，不携带 `upgrade=true`。数据库 schema 迁移由对应领域规范定义。

上游运行要求和制品职责参见
[Derby 10.16.1.1 发布说明](https://db.apache.org/derby/releases/release-10_16_1_1.cgi)和
[Derby 模块概览](https://db.apache.org/derby/docs/10.16/publishedapi/)。

### 3.2 嵌入式 H2 运行时契约

`h2` 是 standalone 服务器可显式选择的嵌入式存储引擎。只有
`nacos.plugin.datasource-dialect.type=h2` 会选择它；standalone 和
`embeddedStorage=true` 的集群仍默认使用 Derby 作为嵌入式引擎。

| 规则 | 要求 |
| --- | --- |
| 制品 | `com.h2database:h2` 2.2.224，由根 POM 的 `h2.version` 统一管理；默认插件包不包含它。H2 部署需要把它与 `nacos-datasource-plugin-h2` 一起放入 `plugins/`；Native Image 已包含这两者，见 Native Image 行。 |
| 选择器 | 名称为小写 `h2`（`nacos.plugin.datasource-dialect.type=h2`，或历史别名 `spring.sql.init.platform=h2`）。方言和 mapper 查找都精确匹配该名称，因此服务端进程选择 `H2` 时会在启动时失败，错误信息会指出该属性。 |
| 模式 | 仅支持单机模式。服务端进程在集群模式下选择 `h2` 时启动失败，并指出选择器属性；集群嵌入式存储继续使用 Derby。启动检查只在承载服务端持久化的进程中执行：仅充当控制台的进程（`nacos.deployment.type=console`）通过远程服务端读取配置，不执行这些检查，因此不需要 H2 驱动即可启动。 |
| 位置 | `${nacos.home}/data/h2-data/nacos.mv.db`，以 `jdbc:h2:file:<dir>/nacos;WRITE_DELAY=0;TRACE_LEVEL_FILE=0` 打开。 |
| 持久性 | 必须使用 `WRITE_DELAY=0`，因为 H2 默认 500 ms 的写延迟会让已提交的变更最多等待这么久才刷盘。单机服务在 publish 返回后被 SIGKILL，重启后该次 publish 仍然保留。这些检查不覆盖掉电场景的持久性。 |
| 关闭 | H2 在自己的 JVM 关闭钩子里关闭数据库（`DB_CLOSE_ON_EXIT` 保持默认），该钩子与服务端停机同时运行。此时正在处理的请求或后台任务可能以 `Database is already closed` 失败，服务端会记录失败的语句。失败请求的客户端会收到错误，可以重新发送。服务端在停机前已确认的写入会保留。 |
| Schema | 来自 H2 dialect 插件的 `h2-schema.sql`。所有语句都是幂等的（`IF NOT EXISTS`），每次启动执行且不改变已有行。失败的语句会中止初始化，并在错误中指出该语句。失败的初始化不会被保留：它打开的连接池会被关闭，嵌入式数据源只在初始化成功之后才被缓存。捕获该错误后再次获取数据源的调用方会触发一次新的初始化，schema 仍然无效时同样失败。Derby 会对已有对象重复执行 schema，因此仍然只记录并跳过失败语句。 |
| 仅 Derby 的操作 | Derby ops 的查询与导入会检查活动数据源是否为嵌入式 Derby 引擎；CP 快照的 reopen 路径（`cleanAndReopenDerby`、`restoreDerby`）要求 Derby。两者在 `h2` 下都会被拒绝。 |
| 迁移 | 不提供 Derby 到 H2 的自动迁移。切换引擎的服务器从新的 H2 数据库开始，其中只有 schema 和服务器自身启动时写入的记录，Derby 数据保持不动。 |
| 备份 | 停止服务器后，将 `data/h2-data` 作为一个目录整体复制。 |
| Native Image | 使用 `nacos-native` 构建的 Native Image 通过其 `native` profile 包含 H2。选择 `h2` 仍然是显式的。Native Image 遵循与 JVM 服务端相同的契约，且既不需要 `nacos.native.derby.experimental`，也不需要运行时类加载。 |
| 维护 | H2 方言、mapper 与 schema 属于数据源插件 `nacos-datasource-plugin-h2`，以及 `persistence` 的嵌入式数据源路径。对它们的变更与这两个模块一起由 Nacos 维护者评审。两个模块的 H2 单元测试随常规构建运行。`.github/workflows/native-it.yml` 中的 H2 单机 Native 集成测试会在每个拉取请求上构建、打包并在嵌入式 H2 上启动 Native 可执行文件，运行适用的 OpenAPI、Java SDK 和 Maintainer SDK 套件。Native 重启检查发布一个配置、更新它、在同一数据目录上重启服务端，并比较配置与历史。当 H2 插件、嵌入式数据源、schema 或 `native` profile 中的 H2 依赖变更时，维护者在 Native 构建上运行该检查。 |

## 4. Repository 契约

Repository service 在 datasource 细节之上定义领域存储语义。它是领域语义与持久化层抽象相遇的边界。

规则：

- `persistence` 模块可以提供 database operation、row mapper 注册、存储常量和异步执行等通用基础能力；
- 当存储数据带有领域含义时，领域模块可以定义具体 repository 接口和实现，例如 Config 的
  `ConfigInfoPersistService`；
- repository 接口拥有 add、update、remove、query、history、capacity、metadata persistence 等逻辑操作；
- embedded 和 external storage 的 repository 实现可以不同，但必须保持同一领域语义；
- repository 实现可以使用数据源方言 mapper 构造数据库相关 SQL，但校验、资源身份、历史、trace 和鉴权语义
  必须留在领域 repository 层；
- controller、request handler 和领域 service 应依赖领域 repository 接口，而不是直接调用 mapper 或方言 SPI；
- 当领域规范要求时，用户可见写入必须在同一领域操作中记录所需 history、trace、capacity 和变更元数据；
- 大范围 list 和 search 操作必须分页或通过其他方式限制边界；
- repository 代码不得把公开 API 输入中的原始 SQL 片段未经校验和方言控制就用于查询构造；
- 数据源方言插件和 mapper 不得成为定义领域行为或兼容策略的替代位置；
- 仅为兼容保留的 schema 字段不得成为新的语义契约，除非领域规范显式提升其语义。

Config 的 repository 语义由
[Config 持久化、Dump 与历史规范](../config/config-persistence-history-spec.md)定义。

### 4.1 嵌入式写入批次

在公共嵌入式写入执行器中，语句抛出 `BadSqlGrammarException` 或
`DataIntegrityViolationException` 时，必须回滚事务，包括批次中已执行的语句。
执行器在回滚后返回失败。如有失败回调，执行器应携带原始异常调用一次。
带有 `rollBackOnUpdateFail` 标记的更新影响零行时，批次也必须回滚。

## 5. 分布式嵌入式存储

分布式嵌入式存储使用 CP 基础能力进行持久写入排序。当前 Config 嵌入式存储 group 是
`nacos_config`。

模型如下：

```text
Repository operation
  -> ModifyRequest list
  -> DatabaseOperate.update / blockUpdate
  -> CP WriteRequest(group = nacos_config)
  -> JRaft commit
  -> DistributedDatabaseOperateImpl.onApply
  -> local Derby transaction
  -> embedded apply hooks
```

规则：

- 分布式嵌入式写入必须先经过 CP commit，才能将本地 Derby apply 视为持久成功；
- 当实现要求顺序时，`ModifyRequest` 必须按 execute number 排序后确定性执行；
- SQL limiter 必须在执行前拒绝不支持的 query 或 modify 形式；
- apply hook 必须在 committed apply 之后运行，不得用慢任务阻塞 state machine；
- `BadSqlGrammarException` 和 `DataIntegrityViolationException` 应作为操作失败返回，而不是停止 Raft
  state machine；
- 严重 datasource 访问失败可以表现为 consistency error，并必须更新可观测的存储健康状态。

启用分布式嵌入式存储时，读路径使用 CP read。启动 dump 可以设置阻塞读上下文，让节点等到已有可读数据
后再重建服务缓存。

分布式嵌入式读请求必须在执行 JDBC 前校验其声明的结果目标。基于 mapper 的查询只能使用已注册到
持久化 RowMapper 注册表中的类名；标量查询只能使用显式白名单中的基础结果类型，并从固定 Class 常量
解析，禁止根据请求内容动态加载类。结果目标缺失、未知或与 query type 不匹配时，必须使读请求失败。

Snapshot 规则由[CP 一致性规范](foundation-cp-consistency-spec.md)定义。嵌入式存储必须提供足够
snapshot 数据，使本地 Derby state 可以在重启或成员变化后重建。

## 6. Dump 与本地服务缓存

Dump 是本地服务状态的重建和刷新机制，不是第二套持久事实来源。

当前 Config dump 模型如下：

```text
Durable write or cluster change notification
  -> ConfigDataChangeEvent or ConfigChangeClusterSyncRequest
  -> DumpRequest
  -> DumpTask keyed by groupKey or groupKey + "+gray+" + grayName
  -> repository reload
  -> ConfigDumpEvent
  -> ConfigCacheService
  -> local disk dump and JVM cache
  -> LocalDataChangeEvent
  -> listener/watch push
```

启动 dump 规则：

- 启动阶段必须清理旧的正式和灰度 dump 文件，再从持久化层重建本地 dump 数据；
- 启动阶段必须将正式和灰度记录 dump 到本地磁盘和 JVM 缓存；
- 嵌入式集群启动必须等待 CP group 已有可读数据后，才完成启动 dump；
- 外部存储启动可以直接从配置的数据源执行 dump；
- 启动 dump 失败是服务端启动失败。

运行时 dump 规则：

- 持久写成功后，领域必须为受影响资源调度 dump refresh；
- 集群变更通知可以要求 peer 节点从持久化层重新加载本地 dump；通知 payload 不是权威内容；
- full dump 任务是修复和漂移控制机制；
- change dump task 应带有 key，使同一资源的重复变更能按
  [任务执行](foundation-task-execution-spec.md)规则合并或替换；
- dump apply 必须在本地服务状态更新后，按
  [事件分发](foundation-event-dispatch-spec.md)规则发布本地变更事件。

对于当前 Config 实现，运行时客户端读取从本地 cache 和 dump 文件服务。持久化层仍然是持久事实来源。

## 7. 本地 Dump 存储

本地 dump 存储由 `ConfigDiskServiceFactory` 选择。

规则：

- `rawdisk` 是默认的 `config_disk_type`；未知值也回退到 raw disk 行为；
- `rocksdb` 可以作为另一种本地 dump backend；
- 本地 dump 存储必须实现正式和灰度记录的保存、删除、读取和清理；
- raw disk 存储将正式和灰度内容保存在 Nacos home 下的数据目录，并区分带 namespace 和不带
  namespace 的路径；
- dump 存储 key 必须从经过校验和编码的 Config 身份字段派生；
- 不安全的派生 identity 必须 fail-closed，并记录有长度边界且已处理控制字符的诊断信息。单个 identity
  被拒绝不得阻止其他无关 dump identity 执行，同时必须保持已有任务重试和启动失败语义；
- 切换本地 dump backend 不得改变 Config 资源身份、md5 语义、鉴权或持久事实来源。

本地 dump 存储属于服务缓存路径，不是 repository 契约，也不得作为独立持久数据库使用。

## 8. 缓存更新规则

本地服务缓存必须为每个资源 key 保留单调可见性。

规则：

- `lastModified` 更旧的 dump 必须忽略；
- 内容 md5 变化时，dump 必须同时更新本地磁盘内容和 JVM cache md5 状态；
- md5 未变化但时间戳更新时，可以只更新时间戳而不重写内容；
- remove dump 必须删除本地磁盘数据并移除 JVM cache 状态；
- 灰度 dump 还必须在对应字段变化时更新 gray rule、encrypted data key 和灰度排序；
- 同一资源 key 的 cache 和 dump 变更必须由本地读写锁保护；
- `LocalDataChangeEvent` 是本地可见性事件，不得视为跨节点复制保证；参见
  [事件分发与 NotifyCenter 规范](foundation-event-dispatch-spec.md)。

如果本地磁盘已满或无法安全保存正式 dump 内容，服务端必须将其视为致命条件，因为运行时查询路径依赖
本地服务状态。

## 9. 维护与清理

持久化与 dump 维护操作属于管理能力。

规则：

- history cleanup 必须只在存储模式选出的 owner 节点执行：
  - 嵌入式单机：唯一节点；
  - 嵌入式集群：Config storage group 的 CP leader；
  - 外部存储：按 member 顺序选出的第一个 Nacos member；
- local-cache full dump 是修复操作，不得替代正常发布或删除路径；
- Derby import 和 query 操作是 maintainer-only 操作，必须受显式运维开关和权限保护；
- 大批量 import 和 dump 操作必须批量化并设置边界；
- 维护 API 必须报告失败，不得把部分成功的存储修复静默视为成功。

## 10. 边界规则

- 持久化是 durable storage 管线；领域规范定义资源含义。
- 除非领域规范另有说明，dump 文件和 JVM cache 都是派生服务状态。
- 分布式嵌入式存储的持久性来自 CP commit 和 snapshot recovery，而不是单次本地 Derby 写入。
- 外部存储的持久性来自配置的外部数据库，而不是 Nacos 集群复制。
- 数据源方言插件适配 SQL，不适配领域语义。
- 除非接口规范显式暴露，本地事件、dump task 和 cache update 都是实现内部细节。
- 当 schema 兼容字段不再代表领域语义时，必须记录为兼容字段或待移除项。

## 11. 相关规范

- [基础能力规范](foundation-capabilities-spec.md)
- [CP 一致性规范](foundation-cp-consistency-spec.md)
- [AP 一致性规范](foundation-ap-consistency-spec.md)
- [内部 RPC 与集群请求规范](foundation-internal-rpc-spec.md)
- [任务执行规范](foundation-task-execution-spec.md)
- [事件分发与 NotifyCenter 规范](foundation-event-dispatch-spec.md)
- [Config 持久化、Dump 与历史规范](../config/config-persistence-history-spec.md)
- [Config 监听与 Watch 规范](../config/config-listener-watch-spec.md)
- [数据源方言插件规范](../plugin/datasource-dialect-plugin-spec.md)
- [Config 加密插件规范](../plugin/config-encryption-plugin-spec.md)
