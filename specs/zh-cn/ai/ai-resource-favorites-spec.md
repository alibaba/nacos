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

# AI 资源收藏提案

**状态** — [#15313](https://github.com/alibaba/nacos/issues/15313) 评审稿。尚未新增接口或数据表。

同一用户应能在不同设备上找到自己收藏的 Skill 和 MCP Server。收藏属于个人，不修改共享标签，不授予读取权限，不触发订阅，也不锁定版本。

## 首期范围

沿用[资源模型](ai-resource-model-spec.md)中的命名空间、类型和名称。首期支持 `skill` 和 `mcp`。例如，同名的 `weather` Skill 和 MCP Server 可以分别收藏、分别取消。接入其他类型前需明确其客户端读取和生命周期规则。

建议沿用统一资源路径，提供 `/v3/client/ai/resources/favorites`。已有搜索和各类型接口保持不变。

| 方法 | 输入 | 预期结果 |
| --- | --- | --- |
| PUT | 命名空间、类型、名称 | 收藏符合条件的资源。重复请求只保留一条记录，排序位置不变。 |
| DELETE | 命名空间、类型、名称 | 只取消当前用户的收藏。记录不存在或资源已不可读时仍返回成功。 |
| GET | 命名空间、可选类型、pageNo、pageSize | 返回当前可见的资源摘要分页和可见总数，最近收藏的资源排在前面。 |

字段使用 `namespaceId`、`resourceType` 和 `resourceName`，默认命名空间按已有规则归一化。摘要包含这三个字段和当前客户端可见的描述。沿用 V3 响应结构、参数校验和分页限制。拒绝不支持的类型。请求参数不接受用户身份。

## 读写规则

- 所有操作都从请求上下文获取稳定的已认证身份。即使目标资源公开，缺少身份也应拒绝请求，避免匿名用户共享收藏列表。
- PUT 沿用对应类型客户端读取所需的权限、可见性、启用状态和可用版本条件。资源不可读时沿用按不存在处理的语义。DELETE 只操作调用方自己的关系，不暴露目标是否存在。
- GET 取当前用户收藏与当前可用资源的交集。先应用[可见性查询建议](../auth/visibility-plugin-spec.md)、显式授权和逐资源校验，再计算总数和分页。跨类型统一排序，不能拼接各类型独立分页的结果。
- 按收藏时间和唯一关系 ID 降序排列。重复 PUT 保留二者。撤权、禁用或最后一个可用版本下线时隐藏条目，恢复可读后重新显示。
- 例如，用户依次收藏 A、B、C，随后失去 B 的读取权限。每页两条时，第一页应返回 C 和 A，总数为 2。

## 持久化与生命周期

收藏关系与资源元数据、版本内容分开存储。调用方身份、归一化命名空间、类型和名称共同构成逻辑唯一键。内部同时绑定当前元数据行 ID，以区分删除前后的同名资源。对外不暴露该 ID。描述在读取时解析。

复用外部和嵌入式持久化路径，通过存储层唯一约束保证多实例一致性。收藏与最终删除元数据时，使用针对同一行 ID 的短事务或条件写协调。旧实例的写入不得关联到新实例。仅当重复记录指向同一资源实例时，重复 PUT 才能按幂等成功处理。

在[最终删除元数据](ai-resource-lifecycle-spec.md)时一并清理该资源实例的所有收藏。清理失败时保留现有重试路径。仅发生版本变更时保留收藏。迟到的清理重试不得删除新实例的收藏。

## 实现验收条件

- 使用两个用户、两个命名空间及两种同名资源，验证身份隔离、身份缺失、重复写入、重复取消及描述更新。
- 验证可见性变化、显式授权撤销、分页边界和收藏时间相同时的排序，同时检查列表和总数。
- 在 MySQL 和嵌入式 Derby 上验证跨实例并发收藏、删除与收藏竞争、清理回滚、删除后同名重建。
- 实现 PR 同步更新 V3 接口清单、Client API 场景矩阵、OpenAPI 集成用例和覆盖登记，补充可见性账号测试。首期不修改 SDK、控制台、订阅及其他资源类型。

## 待确认事项

1. 个人收藏首期采用上述统一 Client 路径，还是由 Console 接口承载？
2. 两种类型一起交付，还是先用通用关系支持 Skill？
