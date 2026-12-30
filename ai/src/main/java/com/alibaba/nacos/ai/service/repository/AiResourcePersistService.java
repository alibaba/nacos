/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.ai.service.repository;

import com.alibaba.nacos.ai.model.AiResource;
import com.alibaba.nacos.api.model.Page;
import org.springframework.dao.OptimisticLockingFailureException;

/**
 * Persist service for ai_resource.
 *
 * @author nacos
 * @since 3.2.0
 */
public interface AiResourcePersistService {
    
    /**
     * Commit the metadata CAS and the associated numbered version writes together.
     * The callback must not depend on generated ids.
     */
    default void inDraftTransaction(Runnable writes) {
        throw new UnsupportedOperationException(
            "Numbered drafts require transactional persistence");
    }
    
    /**
     * Reserve the metadata row before touching shared files. Immutable bundles
     * are staged independently. A rejected insert or CAS must not run prepare.
     */
    default void commitDraft(AiResource expected, AiResource next, Runnable prepare,
        Runnable writes) {
        inDraftTransaction(() -> {
            if (expected == null) {
                insert(next);
            } else if (!updateMetaCas(expected.getId(), expected.getNamespaceId(),
                expected.getName(),
                expected.getType(), expected.getMetaVersion(), next)) {
                throw new OptimisticLockingFailureException("Draft metadata changed");
            }
            if (prepare != null) {
                prepare.run();
            }
            writes.run();
        });
    }
    
    String PATTERN_STR = "*";
    
    /**
     * Convert a search argument that may contain Nacos wildcard ({@code *}) to SQL LIKE syntax ({@code %}).
     * Also escapes the escape character ({@code \}) itself and the SQL single-char wildcard ({@code _}),
     * so the produced argument stays valid for the {@code ESCAPE '\'} clause declared by the mappers.
     *
     * <p>The escape character must be doubled before {@code _} is escaped, otherwise a literal backslash
     * in the search value would start an invalid escape sequence and the database would reject the query
     * (Oracle {@code ORA-01424}, Derby {@code SQLSTATE 22025}).</p>
     *
     * <p>Aligned with {@code ConfigInfoPersistService#generateLikeArgument}.</p>
     *
     * @param s the raw search string, e.g. {@code *keyword*}
     * @return the SQL-safe LIKE argument, e.g. {@code %keyword%}
     */
    default String generateLikeArgument(String s) {
        String escapeCharacter = "\\";
        if (s.contains(escapeCharacter)) {
            s = s.replace(escapeCharacter, "\\\\");
        }
        String underscore = "_";
        if (s.contains(underscore)) {
            s = s.replace(underscore, "\\_");
        }
        String fuzzySearchSign = "*";
        String sqlLikePercentSign = "%";
        if (s.contains(PATTERN_STR)) {
            return s.replace(fuzzySearchSign, sqlLikePercentSign);
        } else {
            return s;
        }
    }
    
    long insert(AiResource resource);
    
    AiResource find(String namespaceId, String name, String type);
    
    /**
     * List resources with basic filters.
     */
    default Page<AiResource> list(String namespaceId, String type, String nameLike,
        String bizTagsLike, int pageNo,
        int pageSize) {
        QueryCondition condition = new QueryCondition();
        condition.setNamespaceId(namespaceId);
        condition.setType(type);
        condition.setNameLike(nameLike);
        condition.setBizTagsLike(bizTagsLike);
        return list(condition, pageNo, pageSize);
    }
    
    /**
     * List resources with optional ordering.
     *
     * @param orderBy sort field (e.g. "download_count"), null defaults to gmt_modified
     */
    default Page<AiResource> list(String namespaceId, String type, String nameLike,
        String bizTagsLike, String orderBy,
        int pageNo, int pageSize) {
        QueryCondition condition = new QueryCondition();
        condition.setNamespaceId(namespaceId);
        condition.setType(type);
        condition.setNameLike(nameLike);
        condition.setBizTagsLike(bizTagsLike);
        condition.setOrderBy(orderBy);
        return list(condition, pageNo, pageSize);
    }
    
    /**
     * List resources by unified query condition.
     *
     * @param queryCondition unified table-oriented query conditions
     * @param pageNo         page number (1-based)
     * @param pageSize       page size
     * @return paged resources
     */
    Page<AiResource> list(QueryCondition queryCondition, int pageNo, int pageSize);
    
    /**
     * Update mutable metadata with optimistic lock on meta_version.
     *
     * <p>This operation does not update {@code owner} or {@code scope}. Scope changes use the
     * dedicated {@link #updateScope(String, String, String, String)} operation.</p>
     *
     * @return true if updated successfully (affectedRows == 1)
     */
    boolean updateMetaCas(String namespaceId, String name, String type, long expectedMetaVersion,
        AiResource newValue);
    
    /**
     * Atomically update mutable metadata with optimistic lock on both primary key {@code id} and
     * {@code meta_version}, preventing delete-and-recreate ABA updates against a newly created
     * resource sharing the same {@code (namespaceId, name, type)}.
     *
     * <p>Shared by all {@code ai_resource}-backed resource types (Skill, AgentSpec, Prompt, MCP,
     * etc.). Implementations MUST override this method with a single atomic conditional update; the
     * default fails closed rather than degrading to a non-atomic read-then-write.</p>
     *
     * @param id                  expected primary key {@code ai_resource.id}
     * @param namespaceId         namespace ID
     * @param name                resource name
     * @param type                resource type
     * @param expectedMetaVersion expected optimistic-lock revision
     * @param newValue            replacement metadata fields
     * @return true if updated successfully (affectedRows == 1)
     */
    default boolean updateMetaCas(long id, String namespaceId, String name, String type,
        long expectedMetaVersion, AiResource newValue) {
        throw new UnsupportedOperationException(
            "Atomic id-bound updateMetaCas must be implemented by AiResourcePersistService");
    }
    
    /**
     * Update resource source with optimistic lock on meta_version.
     *
     * @return true if updated successfully (affectedRows == 1)
     */
    boolean updateSourceCas(String namespaceId, String name, String type, long expectedMetaVersion,
        String source);
    
    int delete(String namespaceId, String name, String type);
    
    /**
     * Update the scope (visibility) of a resource.
     *
     * @return true if updated successfully (affectedRows == 1)
     */
    boolean updateScope(String namespaceId, String name, String type, String scope);
    
    /**
     * Increment download count for a skill (total).
     *
     * @param namespaceId namespace ID
     * @param name        resource name
     * @param type        resource type
     * @param increment   amount to add
     * @return true if updated successfully
     */
    boolean incrementDownloadCount(String namespaceId, String name, String type, long increment);
    
}
