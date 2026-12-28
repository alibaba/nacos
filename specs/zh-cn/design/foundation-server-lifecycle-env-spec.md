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

# Nacos 服务端生命周期与环境配置规范

本文定义 Nacos 进程 bootstrap、启动阶段、环境配置、部署模式、动态服务端配置、application
context 访问、module state 和 server state 的基础规则。

本文与 [Nacos 设计规范](nacos-design-spec.md)、[基础能力规范](foundation-capabilities-spec.md)、
[集群成员规范](foundation-cluster-membership-spec.md)和[可观测钩子规范](foundation-observability-hooks-spec.md)
配合使用。

## 1. 定位

生命周期与环境层在领域模块开始服务流量之前，让 Nacos 进程处于可用状态。它负责准备运行环境、
选择部署模式、初始化 Spring context、加载预置属性、暴露共享环境工具，并上报模块/服务端状态。

这一层不拥有领域资源语义。它决定进程如何启动、共享运行时配置如何读取；Config、Naming、AI、
安全和插件决定各自资源如何行为。

## 2. Bootstrap 与部署类型

`NacosBootstrap` 是打包后的 Nacos server 部署入口。

Bootstrap 规则：

- `nacos.deployment.type` 在创建 context 前选择部署类型，默认值为 `merged`。
- `merged` 在同一进程内启动 core、server web API 和 console context。
- `server` 启动 core 和 server web API context，不启动 console。
- `console` 以独立控制台进程方式启动 console context。
- bootstrap 必须在 module state builder 和条件 bean 依赖部署类型之前设置 `EnvUtil.deploymentType`。
- 不支持的部署类型必须快速失败。
- 当子 context 依赖 core bean 和环境状态时，必须以 core context 作为 parent。

`DeploymentType.SERVER_WITH_MCP` 和类型名 `serverWithMcp` 已存在于代码中，但当前 bootstrap
解析和分支没有把它作为独立公开部署模式启动。在 bootstrap 行为和 module state 规则补齐之前，
不应把它文档化为已支持启动模式。

## 3. 启动阶段

Nacos 启动阶段由 `NacosStartUp` 实现表示，并通过 `NacosStartUpManager` 选择。

启动阶段规则：

- 在 Spring 启动回调使用当前阶段前，必须通过 `NacosStartUpManager.start(phase)` 启动该阶段。
- 内置阶段名为 `core`、`web`、`console` 和 `ai-registry`。
- `StartingApplicationListener` 将 Spring run event 委托给当前 `NacosStartUp`。
- `starting` 创建阶段级启动跟踪和周期性启动日志。
- `environmentPrepared` 创建必要工作目录、注入 Spring environment、加载预置属性并初始化系统属性。
- `contextPrepared` 启动周期性启动日志。
- Core `contextLoaded` 中必须先执行 pre-context 插件初始化，再执行自定义环境处理。
- `started` 标记阶段启动完成并记录启动结果。
- `failed` 必须按已启动阶段的逆序执行，以便资源按启动相反顺序关闭。

Core 启动还会创建 `logs`、`conf` 和 `data` 目录，注入 `EnvUtil.environment`，加载
`application.properties`，监听配置文件变化，初始化 `nacos.mode`、`nacos.function.mode` 和
`nacos.local.ip`，并在启动成功后设置 `ApplicationUtils.started`。

## 4. 环境模型

`EnvUtil` 是 Nacos server 代码共享的环境门面。

环境规则：

- 服务端代码应通过 `EnvUtil` 读取 Nacos 运行时属性，避免分散直接访问 `System.getProperty`、
  `System.getenv` 或原始 Spring environment。
- 普通配置属性被模块读取前，必须完成 `EnvUtil.environment` 注入。
- 未显式设置时，`nacos.home` 默认是 `${user.home}/nacos`。
- `nacos.server.main.port` 默认是 `8848`。
- `server.servlet.context-path` 默认是 `/nacos`；根 context path 会归一化为空字符串。
- 单机模式从 standalone 系统属性读取，并通过 `StandaloneProfileApplicationListener` 激活
  standalone Spring profile。
- function mode 可以是 `config`、`naming`、`microservice`、`ai` 或空。空值表示当前部署中
  适用的能力全部开启。
- 集群 member 来源可以是 `conf/cluster.conf` 或 `nacos.member.list`。
- `EnvUtil.getAvailableProcessors` 提供进程级 processor 数量抽象，返回值不得小于 1。

环境值是运行时配置，不是领域数据。领域可以使用环境值选择实现路径，但除非领域规范显式说明，
不得把环境 key 纳入资源身份模型。

## 5. 预置属性与动态配置

Core 启动会从配置好的 application 配置资源加载 `application.properties`，并写入
`nacos_application_conf` property source。

动态配置规则：

- 启动时加载的 application property source 是服务端配置源，不是 Config 领域资源。
- Core 启动会监听 Nacos conf 目录，并在 `application.properties` 变化时重新加载内容。
- 重新加载会通过 `NotifyCenter` 发布 `ServerConfigChangeEvent`。
- 继承 `AbstractDynamicConfig` 的组件必须订阅 `ServerConfigChangeEvent`，从 `EnvUtil` 重新读取值，
  并在 reload 失败时保留上一份有效值。
- 属性缺失时，配置对象、插件激活策略和条件 Bean 必须一致使用所属领域规范定义的默认值。例如 Nacos
  3.3 鉴权规范把缺失的 `nacos.core.auth.enabled` 定义为开启，同时显式 `false` 继续生效。
- 动态服务端配置只应覆盖明确可安全刷新的运行时参数。不得静默改变资源身份、存储 schema、公开
  API 形态或插件类型归属。

文件监听和 `ServerConfigChangeEvent` 投递是节点本地机制。鉴权范围开关等要求集群有效值一致的动态配置，
必须由部署或运维控制面应用并验证到每个成员。

## 6. 自定义环境插件

当 `nacos.custom.environment.enabled` 为 true 时，`EnvUtil.customEnvironment` 会使用
`CustomEnvironmentPluginManager` 获取自定义属性值，并将它们作为第一优先级 property source。

自定义环境规则：

- 自定义环境处理属于启动/环境准备阶段，不属于领域请求处理。
- 开始处理前，pre-context plugin initializer 会加载 enabled environment 实现，解析
  `STATIC > DEFAULT`，对可配置实现执行 apply，并把同一批已初始化实例安装到
  `CustomEnvironmentPluginManager`。
- 不可变初始化结果会继续交给 standard 核心插件管理器，用于 inventory 和 detail 查询；
  后续流程不得再次加载 SPI。
- 自定义环境插件可以把配置 key 转换为运行时值，但不得修改领域状态或执行业务写入。
- 因为自定义 property source 会被放到第一位，自定义值可以覆盖低优先级 property source。插件
  实现必须文档化并约束自己控制的 key。
- 自定义环境处理必须发生在依赖被覆盖值的组件开始服务请求之前。
- Pre-context 配置和实现状态均为 restart-only。运行时插件更新、runtime persisted override、
  local-only override 和后续静态刷新均不得改变启动时已接受结果。

## 7. Application Context 与 Started 状态

`ApplicationUtils` 是共享 application context holder 和 started-state 门面。

Application context 规则：

- 第一个初始化的 Spring context 会被保存为全局 context。当某个子 context 以前一个 context 作为
  parent 初始化时，第一个子 context 会成为保存的 context。
- 共享 bean 查询、事件发布、资源查询和 class loader 访问只有在构造器注入不适用时才应通过
  `ApplicationUtils` 执行。
- `ApplicationUtils.started` 是 gRPC request acceptor 的进程就绪门禁。需要完整启动服务的请求在
  该值为 false 时必须拒绝流量。
- started 标记必须由生命周期代码维护，不应由领域 service 设置。

## 8. Module State 与 Server State

`ModuleStateBuilder`、`ModuleStateHolder` 和 server state service 暴露面向运维的运行时状态。

Module state 规则：

- Module state builder 通过 Nacos SPI 加载。
- builder 可以通过 `isIgnore` 跳过自身。
- builder 必须声明自己是否匹配当前 `DeploymentType`。
- 可缓存 builder 构建一次。不可缓存 builder 可以在查询状态时重建。
- Module state 是诊断和运维状态，不得包含密钥、完整黑盒 Config content 或高基数用户数据。
- Server state 聚合可以在 console 或 maintainer 路径中合并本地 module state 与远端 server
  state，但它仍然是运维视图。

Health、readiness、metrics 和 diagnostics 的可观测形态由
[可观测钩子规范](foundation-observability-hooks-spec.md)进一步定义。

## 9. 生命周期边界

- 生命周期代码负责准备进程，不定义 Config、Naming、AI 或 Auth 资源语义。
- 环境属性配置行为，但领域规范决定某个行为是公开、内部、兼容还是待移除。
- 启动 watcher 和动态配置事件是本地进程机制。当领域需要跨节点一致性时，必须通过持久化、AP
  一致性、CP 一致性或内部 RPC 实现。
- 关闭和启动失败处理必须以可控顺序释放公共 executor、`NotifyCenter`、文件 watcher 和 Spring
  context。
- 新组件需要启动钩子时，应优先使用 `NacosStartUp`、Spring lifecycle callback 或模块级 lifecycle
  抽象，而不是临时静态初始化。

## 10. 实验性多 Context AOT

Native Server 支持位于独立的 `nacos-native` Maven 模块。`bootstrap` 不包含 Native 专属代码与
配置，保持原有标准启动和多 Context 编排；`nacos-native` 通过 Spring Boot 现有扩展机制接入（在
`META-INF/spring.factories` 注册的 `SpringApplicationRunListener` 为每个应用源配置生成的初始化器和
索引校验），不在 `bootstrap` 中暴露公共桥接。初始化器在运行监听器构造时选取，早于分配运行时资源的
启动回调；索引一致性校验仍等待 Context 准备完成。Maven `native` 是 `nacos-native` 的显式 profile：
独立构建 JVM 准备所有选定 Context，编译生成的 Java，并纳入直接生成的字节码与资源。构建工具和
测试依赖不得进入应用运行时。`distribution` 的 `native` profile 依赖 `nacos-native`，而默认 JVM
构建和发行包不会引入它。`release-native` 需要同时启用 `native`，打包适用于构建平台的可执行程序；
普通构建和 JVM 启动脚本保持不变。插件实现、驱动及其 Native 元数据必须进入构建 classpath。
内嵌 Derby 必须显式选择实验性运行时类加载，不能在默认构建中静默开启。

AOT 是显式开启的构建/运行模式。普通 JVM 未开启 AOT 时必须保持原有启动、条件 Bean、
数据源插件和扩展协议装载行为，不得依赖 AOT 产物或执行其一致性校验。

- Native 构建没有 `spring.datasource.*` 配置且类路径没有内嵌 JDBC 驱动时，
  跳过 Spring Boot 的备用数据源自动配置。保留显式 Spring 数据源配置、插件自行注册的 Bean
  和实验性 Derby 路径。Nacos 存储继续使用自己的数据源。

- 构建器按部署类型准备 core、web、console，并按配置准备独立 ai-registry context；子 context
  必须保留原有 parent 关系。构建期不得 refresh 启动业务服务或将服务标记为 ready。
- 每个阶段生成独立初始化代码，通过带版本的阶段索引选取。缺失或过期的索引必须明确失败。
- 生成的初始化类按类名选取，因此它们的反射提示必须无条件注册。Spring 自带的提示只有在应用类被
  初始化之后才生效，而多 Context 启动用类字面量创建 Context，从不初始化这些应用类。
- AOT 运行直接生成字节码的类（CGLIB 子类、基于类的 AOP 代理及其 FastClass 辅助类）必须以构造器、
  方法、字段和 unsafe 分配的完整成员类别注册反射。Spring 自带的提示只覆盖其运行时对这些类所用
  的一部分：回调字段、回调 setter 以及不经构造器的代理实例化。
- 不得将 Derby 或关闭扩展协议硬编码为 AOT 的永久限制。数据源选择遵循
  `nacos.plugin.datasource-dialect.type` 优先、`spring.sql.init.platform` 兼容的既有语义。
  外部方言、Mapper 和 JDBC 驱动必须进入构建 classpath；扩展协议的 context 必须一起生成。
- 索引记录部署、单机/嵌入式存储、function mode、profiles、数据源及扩展协议等结构性选择，
  并记录数据源和启动扩展 SPI provider 集合。运行期在前置环境插件处理后、refresh 前校验。
  端口、数据库地址、账号、密码和日志目录不得固化在此索引中。
- 此结构性索引不等同于所有条件 Bean 的完整指纹。其他影响 Bean 选择的配置或插件实现发生变化
  时仍需重新生成；验证报告必须说明实际覆盖范围。
- JVM AOT 与 Native Image 分开验收。Native 的插件和驱动在镜像构建时纳入，增加实现后需要重建；
  不能承诺加载镜像构建时不存在的任意 jar。普通 JVM 的插件扩展契约保持不变。
- HTTP Controller 的隐式 `NacosForm` 参数在 AOT 构建期注册绑定元数据，包括父类属性和可选
  字段的访问器；不得只依赖采集请求中出现的字段。该处理不得实例化 Controller 或改变普通
  JVM 的请求绑定逻辑，独立 Console 到 Native Server 的代理请求必须使用相同契约。
- 内嵌 Derby 在运行时将 SQL 编译为新类；JVM AOT 可用不代表其能在不支持运行时类定义的传统
  Native Image 中使用。必须分别记录实测 GraalVM 版本及实验参数，不得为绕过该限制改变普通
  JVM 的存储行为。详见 [AOT 实验说明](../../../native/README-AOT.md)。
- 回归覆盖普通 JVM（含默认 merged）、JVM AOT、外部数据源插件和独立扩展协议端口。
  Native 编译成功、进程启动成功和接口成功是三个独立检查点，不得相互替代。嵌入式存储还必须
  保留数据重启，验证检查点/日志恢复及持久化认证，不得仅以空数据库首次启动作为验收依据。
- 常规 CI 显式运行 `nacos-native` 的单元测试以及 RAT、Checkstyle、SpotBugs、Spotless 检查，
  在 JVM 安装后以 MySQL 和默认 merged 部署执行一次 `prepare-package` AOT 构建，并检查现有
  JVM 产物在 Native 准备期间保持不变且不包含 `nacos-native` 依赖、Native 构建辅助类或生成的
  AOT 索引。`.github/workflows/native-it.yml` 中的 H2 单机 Native 集成测试覆盖完整 Native
  构建、打包、启动及适用的 OpenAPI、Java SDK 和 Maintainer SDK 套件；常规 CI 不重复执行 H2
  构建。非法参数、实验性 Derby、自定义插件、其他部署组合和启动脚本模拟由自定义配置的使用者
  验证，生产构建保护保持不变。

### 10.1 内置可达性元数据

`nacos-native` 为默认 Server 组合内置 GraalVM 可达性元数据，Native 构建无需操作者先对 Server 做追踪。

- 位置与格式。元数据是 `nacos-native` 资源中 `META-INF/native-image/` 下一组 GraalVM 统一格式的
  `reachability-metadata.json`，每个归属方一个文件：
  `com.alibaba.nacos/nacos-native` 存放 Nacos 自身构建的内容，每个第三方构件使用它自己的
  `<groupId>/<artifactId>/<version>/` 目录，`jdk/runtime` 存放 JDK 的类。条目的归属方是 Native
  classpath 上包含该类或资源的 jar 所属的构件。目录上的版本号即该 jar 的版本，因此版本升级不可能
  静默复用另一个版本的条目。`native` profile
  将这些文件作为 `nacos-native` 类的一部分读取。普通 JVM 不得读取它们，JVM 产物契约也不得依赖它们。
- 范围。覆盖静态分析和 Spring AOT 看不到的动态访问，对象为 `native` profile 逐个选定的插件（MySQL 与
  PostgreSQL 数据源插件及其驱动，以及默认的鉴权和控制插件）、gRPC payload 与模型类、SPI provider、资源与资源包，依据是独立 Server 的
  OpenAPI、Java SDK 和 Maintainer SDK 集成测试所实际执行的路径，以及这些测试覆盖不到、在各自独立
  构建上所实际执行的路径：三个 AI registry context、Kubernetes 同步、Istio 适配器、DNS 适配器和由
  三个节点组成的集群（Distro、Raft 以及节点之间的请求）。其他插件与驱动、AI 插件、LDAP 与 OIDC 鉴权插件、内嵌 Derby 以及 Oracle
  不在内置范围内，`native` profile 也不选定它们；它们的元数据来自扩展自身、GraalVM 可达性元数据仓库（只适用于模块的 Maven 依赖，
  不适用于插件目录中的 jar）或 `nacos.native.metadata`，其支持情况必须单独验证和报告。Oracle 驱动还有
  额外要求：在驱动的再分发条款，以及驱动所支持的数据库版本（少于数据源插件支持的 Oracle 12c 及以后
  版本）明确之前，不支持带该驱动的 Native 构建。
- 责任边界。Nacos 负责其内部实现和社区支持的默认组合所需的 Native 适配，使用户无需理解或修复这些
  内部细节。上游元数据已覆盖的访问优先复用；上游未覆盖，或按 AOT 模型要求由应用提供元数据的访问，由
  Nacos 在支持范围内保留必要的本地补充。用户负责自己的配置值和自定义构建选择：日志配置、插件、数据源
  以及明确支持组合之外的实现由用户或扩展提供方提供并验证；Nacos 提供必要的构建接口和文档，说明哪些
  选择需要重新构建、哪些值可以在运行时提供。选择受支持的配置并不意味着把内部适配缺口转给用户：例如
  受支持的 `HikariConfig` setter 或默认日志实现缺少元数据，仍属于 Nacos 集成问题。替换默认日志实现或
  扩展超出支持范围的日志行为属于自定义需求；Native 不承诺支持 JVM 上每一种日志配置方式。
- 内容规则。条目来自在 Native 构建的同一 classpath 上追踪具有代表性的运行。追踪记录不到的条目来自
  exact 模式构建的缺失报告；对 tracing agent 不记录的查找（例如 protobuf 对生成消息及其 Builder 的
  访问器查找），则按产生这些查找的代码推导，并必须由 exact 模式构建和在同一份数据上重启 Native Server 来确认。只在集群中才会被
  序列化的类（节点之间的请求、Distro 携带的数据、`plugin_state` 组的命令）连同其属性的类一并完整
  登记：Jackson 对看不到的属性会不声不响地丢弃，而未登记的 getter 或 setter 在第一次调用时失败，
  exact 模式构建只能一次发现一个。每个文件必须
  确定性：排序，每个条目一行。任何文件都不得包含同一构建中由 Spring AOT 生成的类、agent 或 JVM
  内部类、测试或工具类，
  也不得包含与机器或运行相关的数据，例如绝对路径、主机名、地址或凭据。对 Native classpath 上不存在的
  类和资源的探测，以及 lambda 代理类的条目（GraalVM 25 无法对其应用元数据）都不记录；该元数据面向
  默认可达性模式，不承诺兼容 `--exact-reachability-metadata`。
- 其他来源。这些文件只保存 Native 构建不会从别处得到的内容，避免同一登记保留两份，也避免来源
  变化后遗留过期条目。构建还会读取 Native classpath 上各 jar 内的 `META-INF/native-image`
  文件（`native-image.args` 排除的除外），以及同一构建中 AOT 生成器写出的文件。这些来源已完整提供的
  条目不保留，只提供一部分的条目只保留其余部分。只有不带条件的条目才会在无需额外验证的情况下算作已提供：
  带 `typeReached` 条件的条目要等其条件类型被触达后才可用，而内置条目所服务的访问可能发生得更早。带条件
  的条目只有在完成“上游修复与本地移除”中的验证后才可替换本地条目。
- 可达性元数据仓库。`native` profile 始终会把根 POM 的 `graalvm-reachability-metadata.version`
  所指定版本的 GraalVM 可达性元数据仓库加入 Native classpath。`native-maven-plugin` 只会把仓库加入
  它自己构建的 classpath，因此 profile 运行其 `add-reachability-metadata` 目标，并把输出放到
  Native classpath 上。该输出目录会在目标运行前删除，避免依赖或仓库版本变化后残留过期元数据。
  这些文件不依赖它，也不把它当作自动替换本地条目的来源，因为它给几乎所有条目都加了条件：仓库发布
  新版本无需改动这些文件。上游的等价替换仍须按“上游修复与本地移除”中的规则验证。
- 条件。每个条目都带有取决于其归属方的 `typeReached` 条件。Nacos 自身与 JDK 的条目使用
  `com.alibaba.nacos.bootstrap.NacosBootstrap`，即 Server 入口类，它先于其他 Server 代码完成初始化。
  第三方构件的条目使用“让 Server 用到该构件”的类型，例如 Spring 家族以及由 Spring Boot 查找其类的库
  使用 `org.springframework.boot.SpringApplication`，JDBC 驱动使用 `com.zaxxer.hikari.HikariConfig`。
  条目在运行时只有在其条件类开始初始化之后才可用，因此条件类必须先于该条目所服务的第一次动态访问
  完成初始化，这常常早于该构件自身类的首次使用；仅以类字面量出现的类永远不会被初始化。对于客户端和服务端都会使用的
  构件，条件类必须是两者都会初始化的类型：集群中的节点在构建核心 context 时就创建 RPC 客户端，早于任何
  gRPC 服务端启动。条件类须经与 Server 一次运行的类加载与初始化顺序比对后才能采用。
  同一归属方的所有条目带有相同的条件。
- 上游修复与本地移除。Nacos 可以在支持范围内先进行本地修复，不必等待上游接受或发布，也可以并行向上游
  报告。报告发给真正负责缺口的项目：一般依赖缺口发给依赖库，由重打包或类迁移引入的缺口发给执行转换的
  项目，适合共享维护的条目可以提交到 GraalVM 可达性元数据仓库。只针对 Nacos 使用方式的元数据不必被
  上游接受。只有确认上游支持构成等价替换后，才移除本地条目：需要检查 Nacos 实际使用的依赖或元数据
  仓库版本，确认它覆盖所需的类、成员和资源，并且其登记在相关访问发生时可用。对于带条件的元数据，还
  必须在实际 Nacos 路径上验证条件在正确时机被触达；仅有相同类名不足以作为证据。移除本地补充前必须
  验证受影响的场景。
- 维护。依赖集合、插件 SPI provider、被反射序列化的模型类或反射代码路径发生变化时，必须在同一变更中
  检查受影响的元数据，必要时刷新，并重新验证 Native 可执行程序。变更需要说明是否需要更新，并提供
  相应的验证结果供评审。刷新属于需要评审的源码变更，每个条目放进其归属方的文件。CI 只验证它覆盖的
  社区支持场景；一次成功的 CI 运行不能证明支持所有自定义组合。
- 验收。通过对 Native 可执行程序运行独立 Server 集成测试来验收。可执行程序包含什么在构建时就已
  固定（数据源、AI 注册表开关、适配器、插件 jar、单机或集群模式），因此每个被验收的配置都是一个
  验证场景，在独立的构建上运行；套件无法覆盖的部分（AI 注册表、Kubernetes 同步、DNS 适配器、
  集群）需要单独的测试。在相同环境下普通 JVM Server 同样失败的用例不属于 Native 回归。套件不会
  重启 Server，因此验收还必须创建套件不会创建的数据，等待命名服务的 Raft 快照包含这些数据，在同一份
  数据上重启 Native Server，从日志确认各 Raft 组加载了这些快照，并再次读取这些数据。早于这些数据的
  快照不包含它们，此时重启只会回放日志，不会执行加载快照的代码。可使用 `--exact-reachability-metadata`
  构建并以 `-XX:MissingRegistrationReportingMode=Warn` 运行，以列出缺少元数据的动态访问。验证报告
  必须写明 GraalVM 版本、场景、数据源、实际运行的套件和测试以及是否在同一份数据上重启过 Server。

## 11. 待处理问题

- 代码中存在部署类型名 `serverWithMcp`，但 `NacosBootstrap` 尚未将其作为可接受分支接入。正式
  暴露为支持的部署类型前，应先定义它的进程行为。
- 部分模块仍因历史兼容直接读取少量 system property。新的服务端代码应优先使用 `EnvUtil`，除非
  底层 JVM 集成明确需要直接访问。

## 12. 相关规范

- [Nacos 设计规范](nacos-design-spec.md)
- [基础能力规范](foundation-capabilities-spec.md)
- [请求过滤与运行时上下文规范](foundation-request-context-spec.md)
- [集群成员规范](foundation-cluster-membership-spec.md)
- [持久化与 Dump 规范](foundation-persistence-dump-spec.md)
- [任务执行规范](foundation-task-execution-spec.md)
- [事件分发与 NotifyCenter 规范](foundation-event-dispatch-spec.md)
- [可观测钩子规范](foundation-observability-hooks-spec.md)
- [插件规范](../plugin/plugin-spec.md)
- [环境插件规范](../plugin/environment-plugin-spec.md)
