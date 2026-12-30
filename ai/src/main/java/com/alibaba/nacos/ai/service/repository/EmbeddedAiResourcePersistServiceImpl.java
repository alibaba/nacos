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
import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.common.notify.NotifyCenter;
import com.alibaba.nacos.plugin.visibility.constant.VisibilityConstants;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.persistence.configuration.condition.ConditionOnEmbeddedStorage;
import com.alibaba.nacos.persistence.datasource.DataSourceService;
import com.alibaba.nacos.persistence.datasource.DynamicDataSource;
import com.alibaba.nacos.persistence.model.event.DerbyImportEvent;
import com.alibaba.nacos.persistence.repository.PaginationHelper;
import com.alibaba.nacos.persistence.repository.embedded.EmbeddedPaginationHelperImpl;
import com.alibaba.nacos.persistence.repository.embedded.EmbeddedStorageContextHolder;
import com.alibaba.nacos.persistence.repository.embedded.operate.DatabaseOperate;
import com.alibaba.nacos.plugin.datasource.MapperManager;
import com.alibaba.nacos.plugin.datasource.constants.CommonConstant;
import com.alibaba.nacos.plugin.datasource.constants.FieldConstant;
import com.alibaba.nacos.plugin.datasource.constants.TableConstant;
import com.alibaba.nacos.plugin.datasource.mapper.AiResourceMapper;
import com.alibaba.nacos.plugin.datasource.model.MapperContext;
import com.alibaba.nacos.plugin.datasource.model.MapperResult;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.springframework.context.annotation.Conditional;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Embedded (Derby) persist service for {@link AiResource}.
 */
@Conditional(value = ConditionOnEmbeddedStorage.class)
@Service
public class EmbeddedAiResourcePersistServiceImpl implements AiResourcePersistService {
    
    private final DatabaseOperate databaseOperate;
    
    private final DataSourceService dataSourceService;
    
    private final MapperManager mapperManager;
    
    public EmbeddedAiResourcePersistServiceImpl(DatabaseOperate databaseOperate) {
        this.databaseOperate = databaseOperate;
        this.dataSourceService = DynamicDataSource.getInstance().getDataSource();
        Boolean isDataSourceLogEnable =
            EnvUtil.getProperty(CommonConstant.NACOS_PLUGIN_DATASOURCE_LOG, Boolean.class,
                false);
        this.mapperManager = MapperManager.instance(isDataSourceLogEnable);
        NotifyCenter.registerToSharePublisher(DerbyImportEvent.class);
    }
    
    // A local JDBC transaction cannot group independent Raft writes. Submit one
    // ordered command and require every statement (including the CAS) to match.
    private static final String DRAFT_BATCH = "ai.numberedDraft";
    
    // Config operations also use the embedded SQL context. Keep their I/O
    // outside the batch, serializing local writers through the final CAS.
    private final Object[] draftLocks =
        IntStream.range(0, 256).mapToObj(i -> new Object()).toArray();
    
    @Override
    public void commitDraft(AiResource expected, AiResource next, Runnable prepare,
        Runnable writes) {
        AiResource key = expected == null ? next : expected;
        int hash =
            Objects.hash(normalizeNamespaceId(key.getNamespaceId()), key.getType(), key.getName());
        synchronized (draftLocks[Math.floorMod(hash, draftLocks.length)]) {
            if (prepare != null) {
                AiResource current = find(key.getNamespaceId(), key.getName(), key.getType());
                if (expected == null ? current != null : current == null
                    || !Objects.equals(expected.getId(), current.getId())
                    || !Objects.equals(expected.getMetaVersion(), current.getMetaVersion())) {
                    throw new OptimisticLockingFailureException("Draft metadata changed");
                }
                prepare.run();
            }
            AiResourcePersistService.super.commitDraft(expected, next, null, writes);
        }
    }
    
    static boolean batchingDraft() {
        return EmbeddedStorageContextHolder.containsExtendInfo(DRAFT_BATCH);
    }
    
    @Override
    public void inDraftTransaction(Runnable writes) {
        if (batchingDraft() || !EmbeddedStorageContextHolder.getCurrentSqlContext().isEmpty()) {
            throw new IllegalStateException("Cannot nest an embedded draft write");
        }
        try {
            EmbeddedStorageContextHolder.putExtendInfo(DRAFT_BATCH, "true");
            writes.run();
            Boolean committed = databaseOperate.blockUpdate();
            if (committed == null) {
                throw new IllegalStateException("Missing embedded draft transaction result");
            }
            if (!committed) {
                throw new OptimisticLockingFailureException("Embedded draft transaction rejected");
            }
        } finally {
            EmbeddedStorageContextHolder.cleanAllContext();
        }
    }
    
    @Override
    public long insert(AiResource resource) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        String sql = mapper.insert(
            Arrays.asList("name", "type", "c_desc", "status", "namespace_id", "biz_tags", "ext",
                "c_from", "version_info", "meta_version", "scope", "owner", "gmt_create@NOW()",
                "gmt_modified@NOW()"));
        
        Object[] args = new Object[] {resource.getName(), resource.getType(), resource.getDesc(),
            resource.getStatus(),
            normalizeNamespaceId(resource.getNamespaceId()), resource.getBizTags(),
            resource.getExt(),
            resource.getFrom() == null ? "local" : resource.getFrom(),
            resource.getVersionInfo(),
            resource.getMetaVersion() == null ? 1L : resource.getMetaVersion(),
            resource.getScope() == null ? VisibilityConstants.SCOPE_PRIVATE
                : resource.getScope(),
            resource.getOwner() == null ? "" : resource.getOwner()};
        
        EmbeddedStorageContextHolder.addSqlContext(true, sql, args);
        if (batchingDraft()) {
            return 0;
        }
        Boolean success = databaseOperate.blockUpdate();
        if (success == null || !success) {
            throw new IllegalStateException("insert ai_resource failed");
        }
        
        AiResource inserted =
            find(resource.getNamespaceId(), resource.getName(), resource.getType());
        if (inserted == null || inserted.getId() == null) {
            throw new IllegalStateException("insert ai_resource failed, cannot query inserted row");
        }
        return inserted.getId();
    }
    
    @Override
    public AiResource find(String namespaceId, String name, String type) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        String sql = mapper.select(
            Arrays.asList("id", "gmt_create", "gmt_modified", "name", "type", "c_desc", "status",
                "namespace_id",
                "biz_tags", "ext", "c_from", "version_info", "meta_version", "scope", "owner",
                "download_count"),
            Arrays.asList("namespace_id", "name", "type"));
        return databaseOperate.queryOne(sql,
            new Object[] {normalizeNamespaceId(namespaceId), name, type},
            AiResourceRowMappers.AI_RESOURCE_ROW_MAPPER);
    }
    
    @Override
    public Page<AiResource> list(QueryCondition queryCondition, int pageNo, int pageSize) {
        if (queryCondition == null) {
            queryCondition = new QueryCondition();
        }
        PaginationHelper<AiResource> helper = new EmbeddedPaginationHelperImpl<>(databaseOperate);
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        MapperContext context = buildListContext(queryCondition, pageNo, pageSize);
        mergeQueryConditionToContext(context, queryCondition);
        context.putWhereParameter(AiResourceMapper.QUERY_CONDITION_ALWAYS_EMPTY,
            queryCondition.isAlwaysEmpty());
        MapperResult count = mapper.findAiResourceCountRows(context);
        MapperResult fetch = mapper.findAiResourceFetchRows(context);
        return helper.fetchPageLimit(count, fetch, pageNo, pageSize,
            AiResourceRowMappers.AI_RESOURCE_ROW_MAPPER);
    }
    
    @Override
    public boolean updateMetaCas(String namespaceId, String name, String type,
        long expectedMetaVersion,
        AiResource newValue) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        
        String sql =
            "UPDATE ai_resource SET status=?, c_desc=?, biz_tags=?, ext=?, version_info=?, meta_version=meta_version+1, "
                + "gmt_modified=" + mapper.getFunction("NOW()")
                + " WHERE namespace_id=? AND name=? AND type=? AND meta_version=?";
        
        Object[] args = new Object[] {newValue.getStatus(), newValue.getDesc(),
            newValue.getBizTags(), newValue.getExt(),
            newValue.getVersionInfo(), normalizeNamespaceId(namespaceId), name, type,
            expectedMetaVersion};
        
        EmbeddedStorageContextHolder.addSqlContext(sql, args);
        Boolean success = databaseOperate.blockUpdate();
        if (success == null || !success) {
            return false;
        }
        AiResource updated = find(namespaceId, name, type);
        return updated != null && updated.getMetaVersion() == expectedMetaVersion + 1;
    }
    
    @Override
    public boolean updateMetaCas(long id, String namespaceId, String name, String type,
        long expectedMetaVersion, AiResource newValue) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        
        String sql =
            "UPDATE ai_resource SET status=?, c_desc=?, biz_tags=?, ext=?, version_info=?, meta_version=meta_version+1, "
                + "gmt_modified=" + mapper.getFunction("NOW()")
                + " WHERE id=? AND namespace_id=? AND name=? AND type=? AND meta_version=?";
        
        Object[] args = new Object[] {newValue.getStatus(), newValue.getDesc(),
            newValue.getBizTags(), newValue.getExt(),
            newValue.getVersionInfo(), id, normalizeNamespaceId(namespaceId), name, type,
            expectedMetaVersion};
        
        EmbeddedStorageContextHolder.addSqlContext(true, sql, args);
        if (batchingDraft()) {
            return true;
        }
        Boolean success = databaseOperate.blockUpdate();
        if (success == null || !success) {
            return false;
        }
        AiResource updated = find(namespaceId, name, type);
        return updated != null && Long.valueOf(id).equals(updated.getId())
            && updated.getMetaVersion() == expectedMetaVersion + 1;
    }
    
    @Override
    public boolean updateSourceCas(String namespaceId, String name, String type,
        long expectedMetaVersion,
        String source) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        
        String sql = "UPDATE ai_resource SET c_from=?, meta_version=meta_version+1, "
            + "gmt_modified=" + mapper.getFunction("NOW()")
            + " WHERE namespace_id=? AND name=? AND type=? AND meta_version=?";
        
        Object[] args = new Object[] {source, normalizeNamespaceId(namespaceId), name, type,
            expectedMetaVersion};
        
        EmbeddedStorageContextHolder.addSqlContext(sql, args);
        Boolean success = databaseOperate.blockUpdate();
        if (success == null || !success) {
            return false;
        }
        AiResource updated = find(namespaceId, name, type);
        return updated != null && updated.getMetaVersion() == expectedMetaVersion + 1;
    }
    
    @Override
    public int delete(String namespaceId, String name, String type) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        String sql = mapper.delete(Arrays.asList("namespace_id", "name", "type"));
        
        AiResource existed = find(namespaceId, name, type);
        if (existed == null) {
            return 0;
        }
        
        EmbeddedStorageContextHolder.addSqlContext(sql,
            new Object[] {normalizeNamespaceId(namespaceId), name, type});
        Boolean success = databaseOperate.blockUpdate();
        if (success == null || !success) {
            return 0;
        }
        return 1;
    }
    
    @Override
    public boolean updateScope(String namespaceId, String name, String type, String scope) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        String sql = "UPDATE ai_resource SET scope=?, gmt_modified=" + mapper.getFunction("NOW()")
            + " WHERE namespace_id=? AND name=? AND type=?";
        EmbeddedStorageContextHolder.addSqlContext(sql,
            new Object[] {scope, normalizeNamespaceId(namespaceId), name, type});
        Boolean success = databaseOperate.blockUpdate();
        return success != null && success;
    }
    
    @Override
    public boolean incrementDownloadCount(String namespaceId, String name, String type,
        long increment) {
        AiResourceMapper mapper = mapperManager.findMapper(dataSourceService.getDataSourceType(),
            TableConstant.AI_RESOURCE);
        String sql = "UPDATE ai_resource SET download_count = download_count + ?, gmt_modified="
            + mapper.getFunction("NOW()")
            + " WHERE namespace_id=? AND name=? AND type=?";
        EmbeddedStorageContextHolder.addSqlContext(sql,
            new Object[] {increment, normalizeNamespaceId(namespaceId), name, type});
        Boolean success = databaseOperate.blockUpdate();
        return success != null && success;
    }
    
    private MapperContext buildListContext(QueryCondition queryCondition, int pageNo,
        int pageSize) {
        MapperContext context = new MapperContext((pageNo - 1) * pageSize, pageSize);
        context.putWhereParameter(FieldConstant.NAMESPACE_ID,
            normalizeNamespaceId(queryCondition.getNamespaceId()));
        return context;
    }
    
    private void mergeQueryConditionToContext(MapperContext context, QueryCondition condition) {
        if (context == null || condition == null) {
            return;
        }
        if (StringUtils.isNotBlank(condition.getType())) {
            context.putWhereParameter(FieldConstant.TYPE, condition.getType());
        }
        if (StringUtils.isNotBlank(condition.getNameLike())) {
            context.putWhereParameter(FieldConstant.NAME, condition.getNameLike());
        }
        if (StringUtils.isNotBlank(condition.getBizTagsLike())) {
            context.putWhereParameter(FieldConstant.BIZ_TAGS, condition.getBizTagsLike());
        }
        if (StringUtils.isNotBlank(condition.getScope())) {
            context.putWhereParameter(FieldConstant.SCOPE, condition.getScope());
        }
        if (StringUtils.isNotBlank(condition.getOwner())) {
            context.putWhereParameter(FieldConstant.OWNER, condition.getOwner());
        }
        if (StringUtils.isNotBlank(condition.getOrderBy())) {
            context.putWhereParameter(FieldConstant.ORDER_BY, condition.getOrderBy());
        }
        if (condition.getOrGroup() != null && !condition.getOrGroup().isEmpty()) {
            context.putWhereParameter(AiResourceMapper.QUERY_CONDITION_OR_GROUP,
                condition.getOrGroup());
        }
    }
    
    private String normalizeNamespaceId(String namespaceId) {
        return StringUtils.isBlank(namespaceId) ? Constants.DEFAULT_NAMESPACE_ID : namespaceId;
    }
}
