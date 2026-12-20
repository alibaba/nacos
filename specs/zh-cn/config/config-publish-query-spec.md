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

# Config 发布与查询规范

本文定义 Config 发布、删除、查询、列表、导入、导出和克隆语义。

## 1. 发布

发布正式 Config 会写入由 `namespaceId + group + dataId` 标识的资源。

发布行为：

- 校验身份、内容、tag、元数据、namespace 和容量限制；
- 将空 namespace 归一化为默认 namespace id；
- 将非法配置 `type` 归一化为 `text`；
- 当 dataId 匹配加密插件且请求未提供 `encryptedDataKey` 时，对内容进行加密；
- 根据请求字段写入正式配置或灰度配置版本；
- 记录持久化 trace 数据；
- 写入成功后发布 Config 变更事件。

Config 变更事件遵循
[事件分发与 NotifyCenter 规范](../design/foundation-event-dispatch-spec.md)。

CAS 发布必须比较请求携带的 `casMd5` 和已存储 md5。md5 不匹配表示资源冲突，不能覆盖已存储配置。

正式 Config 更新时，省略 `configTags` 或 `desc` 保留对应字段的已有值，显式传入空字符串清空
该字段，传入非空值则更新该字段。普通发布与 CAS 发布均独立处理这两个字段。CAS 冲突时保留原正文
和元数据。

## 2. 删除

删除正式 Config 会移除由 `namespaceId + group + dataId` 标识的资源，记录删除 trace，并发布
Config 变更事件。删除灰度配置只会移除指定灰度版本。

兼容接口允许删除不存在的配置表现为成功，但新的管理流程不应把这种结果展示为该资源曾经存在。
按存储 ID 批量删除属于管理操作；请求必须携带或默认出归一化后的 `namespaceId`，实现只能删除该
namespace 内匹配的 ID。不存在的 ID 或属于其他 namespace 的 ID 可以被跳过，但不得删除其他
namespace 的配置。

当前批量删除 API 中的 `ids` 参数属于已废弃并待移除的兼容选择器。后续批量删除 API 应按
`namespaceId`、`groupName`、`dataId`，或这些身份元组的显式列表选择配置，而不是透出持久化 ID。

## 3. 运行时查询链

运行时查询使用 Config 查询链。默认链路为：

```text
entry/cache lock
  -> content type wrapper
  -> gray rule match
  -> special tag not-found handling
  -> formal config fallback
```

有效语义顺序为：

1. 归一化 namespace，并按 `dataId + group + namespace` 查找缓存项。
2. 如果缓存项不存在，返回 config-not-found。
3. 如果缓存项正在 dump 或被写锁修改，返回 query conflict，由客户端重试。
4. 用请求标签匹配灰度规则，例如客户端 IP 和 tag。
5. 如果命中灰度规则，返回命中的灰度内容、md5、`encryptedDataKey`、最后修改时间、配置类型和灰度元数据。
6. 如果请求显式指定了特殊 tag 但没有命中 tag 灰度，返回 tag-specific not-found。
7. 否则返回正式配置内容、md5、`encryptedDataKey`、最后修改时间和配置类型。
8. 根据配置类型解析响应 content type，默认使用 text。

已存在的正式配置内容允许为空字符串或仅含空白，查询必须原样返回内容和元数据。
读取结果为 `null` 时才表示正式配置内容缺失，不得使用空白判断代替存在性判断。

运行时查询必须使用缓存和 dump 内容，而不是大范围持久化查询。共享 dump 与 cache 边界由
[持久化与 Dump 规范](../design/foundation-persistence-dump-spec.md)定义。

同步运行时查询中的 Config identity 被磁盘路径安全校验拒绝时，HTTP API 必须返回 400 参数校验错误，
RPC API 必须返回对应的非法参数错误码；不得把该拒绝转换为 500 服务端错误。

## 4. 管理查询

V3 Admin 和 Console 配置详情响应包含来自配置存储元数据的可选文本字段 `schema`。
响应保留存储文本（包括显式存储的空字符串）；未存储值时模型字段为 null，
响应可遵循默认序列化规则省略该字段。
该字段不改变运行时配置正文或校验行为。
灰度详情模型继承该字段；灰度存储不保留 schema 元数据，因此模型字段为 null，响应也可省略该字段。

Admin 查询面向管理用户返回配置详情。当存储的配置为加密配置时，Admin 查询会先解密内容，再返回
详情对象。

运行时查询响应可能包含加密后的内容和 `encryptedDataKey`。客户端侧解密属于
[配置加密插件规范](../plugin/config-encryption-plugin-spec.md)描述的客户端配置 filter 和加密插件链路。

## 5. 列表与搜索

Config 列表和搜索是管理操作。它们根据 API 支持的范围，对 `dataId`、`groupName`、
`namespaceId`、`appName`、`configTags`、`type` 和内容详情进行精确或模糊检索。

搜索必须受队列、线程数、容量和等待时间控制，避免大范围管理查询影响运行时查询和监听链路。
Executor 和队列边界由[任务执行规范](../design/foundation-task-execution-spec.md)定义。

## 6. 导入、导出与克隆

导入、导出和克隆是管理操作：

- 导出打包配置内容和元数据；
- 导入要求元数据和内容互相匹配，应用请求指定的同名配置策略，并为成功写入发布变更事件；
- V3 Admin 和 Console 导入在缺少上传文件时返回 `DATA_EMPTY`，归档元数据缺失、为空或格式错误时
  返回 `METADATA_ILLEGAL`。这两类错误均通过标准 V3 结果结构返回；
- 克隆将选中的配置复制到目标 namespace，并可选择目标 group 或目标 dataId；
- 克隆中的源配置 ID 只能在归一化后的源 namespace 内解析，克隆结果写入归一化后的目标
  namespace；缺省源 namespace 时默认等于目标 namespace，以保持同 namespace 克隆兼容；
- 独立部署的 Console 保留 Admin 克隆响应中的业务码、消息和数据，包括 HTTP 200 中的业务失败；
- Next Console 在两种部署模式下均展示克隆业务失败。克隆返回 `DATA_EMPTY` 时，界面使用
  国际化文案提示找不到源配置，并建议刷新列表；
- Maintainer SDK 的 `cloneConfigWithResult` 返回完整克隆结果；无法提供完整结果的实现返回
  `SERVER_NOT_IMPLEMENTED`，已有返回 Map 的克隆方法保留原有语义。
- 导入和导出必须保留配置类型、描述、应用名、group、dataId、内容、配置标签和加密语义。
  V3 导出的归档条目使用显式空字符串表示无标签配置。覆盖时，归档条目省略 `configTags` 或
  使用 YAML null 值则保留目标标签，空字符串清空标签，非空值替换标签。
- Admin 和 Console 导入在写入任何配置之前，按现有配置标签约束校验归档中的所有条目
  （最多 5 个标签，单个标签最多 64 个字符）。标签非法时返回 `METADATA_ILLEGAL`，
  `succCount = 0`。校验通过后，在持久化前对完全相同的标签保序去重，保留首次出现的标签。
- 当导出通过存储 ID 选择配置时，导出结果必须限制在请求中归一化后的 `namespaceId` 内。
- 当前导出 API 中的 `ids` 选择器属于已废弃并待移除的兼容路径；后续导出选择应基于
  `namespaceId`、`groupName`、`dataId` 身份，而不是持久化 ID。

## 7. 接口规则

| 接口面 | 规则 |
| --- | --- |
| HTTP Open API | 通过 `/v3/client/cs/config` 查询单个已知配置，不提供 HTTP 监听或大范围管理行为。 |
| HTTP Admin API | CRUD、元数据、列表/搜索、导入、导出、克隆、beta 查询/删除、监听、容量、指标和运维使用 `/v3/admin/cs/*`；Admin 克隆中 `namespaceId` 表示目标 namespace，可选 `sourceNamespaceId` 表示源 namespace。 |
| HTTP Console API | Console 克隆中 `namespaceId` 表示源 namespace，`targetNamespaceId` 表示目标 namespace；缺省 `namespaceId` 时源 namespace 默认等于目标 namespace。 |
| gRPC API | 查询、兼容发布、兼容删除、监听、模糊订阅和推送消息必须保持同一套 Config 身份和 md5 语义。 |
| Client SDK | 应用应优先使用运行时查询和监听 API；大范围管理 API 属于 Maintainer SDK。 |

### 发布操作说明

普通发布及 CAS 发布 API 可选接收 `changeMessage`，对插入和更新采用相同处理，不判断配置
是否首次创建。控制台新建和删除流程不提供说明入口；删除、Beta、Tag/灰度和回滚 API 不在
首期支持范围。说明属于本次成功发布，不属于配置描述或正文；省略参数保持原行为，CAS
失败不得记录说明。
输入细则（最多 512 个 Unicode 码点）、JSON 存储、历史详情展示、插件降级和验收场景见
[Config 持久化与历史规范](config-persistence-history-spec.md#发布操作说明)。
本节描述待审阅的目标，不代表当前 API 已按该范围完成实现和验证。
