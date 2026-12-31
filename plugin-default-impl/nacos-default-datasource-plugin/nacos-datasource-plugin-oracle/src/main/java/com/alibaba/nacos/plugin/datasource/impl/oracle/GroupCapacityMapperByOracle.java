/*
 * Copyright 1999-2022 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.plugin.datasource.impl.oracle;

import com.alibaba.nacos.common.utils.CollectionUtils;
import com.alibaba.nacos.common.utils.NamespaceUtil;
import com.alibaba.nacos.plugin.datasource.constants.DataSourceConstant;
import com.alibaba.nacos.plugin.datasource.constants.FieldConstant;
import com.alibaba.nacos.plugin.datasource.mapper.GroupCapacityMapper;
import com.alibaba.nacos.plugin.datasource.model.MapperContext;
import com.alibaba.nacos.plugin.datasource.model.MapperResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The oracle implementation of GroupCapacityMapper.
 *
 * @author liam.fu
 **/
public class GroupCapacityMapperByOracle extends AbstractMapperByOracle
    implements GroupCapacityMapper {
    
    /**
     * Oracle stores an empty string as NULL, which breaks equality lookup and the unique constraint. The cluster-level
     * group id is mapped to a non-empty sentinel that cannot be a valid user group name.
     */
    private static final String CLUSTER_GROUP_ID_SENTINEL = "@cluster";
    
    /**
     * Replace the empty cluster group id parameter with the Oracle sentinel. Other parameters and real group ids are
     * kept unchanged.
     */
    private static MapperResult withClusterSentinel(MapperResult result) {
        List<Object> params = new ArrayList<>(result.getParamList().size());
        for (Object param : result.getParamList()) {
            params.add("".equals(param) ? CLUSTER_GROUP_ID_SENTINEL : param);
        }
        return new MapperResult(result.getSql(), params);
    }
    
    @Override
    public String getDataSource() {
        return DataSourceConstant.ORACLE;
    }
    
    @Override
    public MapperResult selectGroupInfoBySize(MapperContext context) {
        String sql = "SELECT id, group_id FROM group_capacity WHERE id > ? FETCH FIRST ? ROWS ONLY";
        return new MapperResult(sql, CollectionUtils
            .list(context.getWhereParameter(FieldConstant.ID), context.getPageSize()));
    }
    
    @Override
    public MapperResult select(MapperContext context) {
        String sql =
            "SELECT id, quota, usage, max_size, max_aggr_count, max_aggr_size, group_id FROM group_capacity "
                + "WHERE group_id = ?";
        return withClusterSentinel(new MapperResult(sql,
            Collections.singletonList(context.getWhereParameter(FieldConstant.GROUP_ID))));
    }
    
    @Override
    public MapperResult insertIntoSelect(MapperContext context) {
        List<Object> paramList = new ArrayList<>();
        paramList.add(context.getUpdateParameter(FieldConstant.GROUP_ID));
        paramList.add(context.getUpdateParameter(FieldConstant.QUOTA));
        paramList.add(context.getUpdateParameter(FieldConstant.MAX_SIZE));
        paramList.add(context.getUpdateParameter(FieldConstant.MAX_AGGR_COUNT));
        paramList.add(context.getUpdateParameter(FieldConstant.MAX_AGGR_SIZE));
        paramList.add(context.getUpdateParameter(FieldConstant.GMT_CREATE));
        paramList.add(context.getUpdateParameter(FieldConstant.GMT_MODIFIED));
        
        String sql =
            "INSERT INTO group_capacity (group_id, quota, usage, max_size, max_aggr_count, max_aggr_size, gmt_create, gmt_modified) "
                + "VALUES (?, ?, (SELECT COUNT(*) FROM config_info), ?, ?, ?, ?, ?)";
        return withClusterSentinel(new MapperResult(sql, paramList));
    }
    
    @Override
    public MapperResult insertIntoSelectByWhere(MapperContext context) {
        String sql =
            "INSERT INTO group_capacity (group_id, quota, usage, max_size, max_aggr_count, max_aggr_size, gmt_create, gmt_modified) "
                + "VALUES (?, ?, (SELECT COUNT(*) FROM config_info WHERE group_id=? AND tenant_id = '"
                + NamespaceUtil.getNamespaceDefaultId() + "'), ?, ?, ?, ?, ?)";
        
        List<Object> paramList = new ArrayList<>();
        paramList.add(context.getUpdateParameter(FieldConstant.GROUP_ID));
        paramList.add(context.getUpdateParameter(FieldConstant.QUOTA));
        paramList.add(context.getWhereParameter(FieldConstant.GROUP_ID));
        paramList.add(context.getUpdateParameter(FieldConstant.MAX_SIZE));
        paramList.add(context.getUpdateParameter(FieldConstant.MAX_AGGR_COUNT));
        paramList.add(context.getUpdateParameter(FieldConstant.MAX_AGGR_SIZE));
        paramList.add(context.getUpdateParameter(FieldConstant.GMT_CREATE));
        paramList.add(context.getUpdateParameter(FieldConstant.GMT_MODIFIED));
        
        return withClusterSentinel(new MapperResult(sql, paramList));
    }
    
    @Override
    public MapperResult incrementUsageByWhereQuotaEqualZero(MapperContext context) {
        return withClusterSentinel(new MapperResult(
            "UPDATE group_capacity SET usage = usage + 1, gmt_modified = ? WHERE group_id = ? AND usage < ? AND quota = 0",
            CollectionUtils.list(context.getUpdateParameter(FieldConstant.GMT_MODIFIED),
                context.getWhereParameter(FieldConstant.GROUP_ID),
                context.getWhereParameter(FieldConstant.USAGE))));
    }
    
    @Override
    public MapperResult incrementUsageByWhereQuotaNotEqualZero(MapperContext context) {
        return withClusterSentinel(new MapperResult(
            "UPDATE group_capacity SET usage = usage + 1, gmt_modified = ? WHERE group_id = ? AND usage < quota AND quota != 0",
            CollectionUtils.list(context.getUpdateParameter(FieldConstant.GMT_MODIFIED),
                context.getWhereParameter(FieldConstant.GROUP_ID))));
    }
    
    @Override
    public MapperResult incrementUsageByWhere(MapperContext context) {
        return withClusterSentinel(new MapperResult(
            "UPDATE group_capacity SET usage = usage + 1, gmt_modified = ? WHERE group_id = ?",
            CollectionUtils.list(context.getUpdateParameter(FieldConstant.GMT_MODIFIED),
                context.getWhereParameter(FieldConstant.GROUP_ID))));
    }
    
    @Override
    public MapperResult decrementUsageByWhere(MapperContext context) {
        return withClusterSentinel(new MapperResult(
            "UPDATE group_capacity SET usage = usage - 1, gmt_modified = ? WHERE group_id = ? AND usage > 0",
            CollectionUtils.list(context.getUpdateParameter(FieldConstant.GMT_MODIFIED),
                context.getWhereParameter(FieldConstant.GROUP_ID))));
    }
    
    @Override
    public MapperResult updateUsage(MapperContext context) {
        return withClusterSentinel(new MapperResult(
            "UPDATE group_capacity SET usage = (SELECT count(*) FROM config_info), gmt_modified = ? WHERE group_id = ?",
            CollectionUtils.list(context.getUpdateParameter(FieldConstant.GMT_MODIFIED),
                context.getWhereParameter(FieldConstant.GROUP_ID))));
    }
    
    @Override
    public MapperResult updateUsageByWhere(MapperContext context) {
        Object groupId = context.getWhereParameter(FieldConstant.GROUP_ID);
        // The cluster-level row is read back with the sentinel, so core takes the non-cluster branch when correcting
        // usage. Reuse the cluster-wide count(*) statement in that case.
        if ("".equals(groupId) || CLUSTER_GROUP_ID_SENTINEL.equals(groupId)) {
            return updateUsage(context);
        }
        return withClusterSentinel(new MapperResult(
            "UPDATE group_capacity SET usage = (SELECT count(*) FROM config_info WHERE group_id=? AND tenant_id = '"
                + NamespaceUtil.getNamespaceDefaultId() + "'),"
                + " gmt_modified = ? WHERE group_id= ?",
            CollectionUtils.list(groupId,
                context.getUpdateParameter(FieldConstant.GMT_MODIFIED), groupId)));
    }
    
    @Override
    public String update(List<String> columns, List<String> where) {
        return super.update(columns, where)
            .replace("group_id = ?", "group_id = NVL(?, '" + CLUSTER_GROUP_ID_SENTINEL + "')");
    }
    
    @Override
    public String delete(List<String> params) {
        return super.delete(params)
            .replace("group_id = ?", "group_id = NVL(?, '" + CLUSTER_GROUP_ID_SENTINEL + "')");
    }
}
