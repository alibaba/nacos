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

package com.alibaba.nacos.test.maintainer.config;

import com.alibaba.nacos.api.common.Constants;
import com.alibaba.nacos.api.config.ConfigType;
import com.alibaba.nacos.api.config.model.ConfigBasicInfo;
import com.alibaba.nacos.api.config.model.ConfigCloneInfo;
import com.alibaba.nacos.api.config.model.ConfigDetailInfo;
import com.alibaba.nacos.api.config.model.ConfigGrayInfo;
import com.alibaba.nacos.api.config.model.ConfigHistoryBasicInfo;
import com.alibaba.nacos.api.config.model.ConfigHistoryDetailInfo;
import com.alibaba.nacos.api.config.model.ConfigListenerInfo;
import com.alibaba.nacos.api.config.model.SameConfigPolicy;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.api.model.v2.Result;
import com.alibaba.nacos.api.model.Page;
import com.alibaba.nacos.maintainer.client.config.ConfigMaintainerService;
import com.alibaba.nacos.test.maintainer.MaintainerSdkBaseITCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link ConfigMaintainerService}.
 *
 * <p>Scenario coverage:
 * <ul>
 *     <li>Expected capability: maintainer SDK can publish, query, list, search,
 *     update metadata, and delete configuration through the admin API.</li>
 *     <li>Boundary/validation: missing config and invalid required publish
 *     parameters fail with controlled SDK exceptions.</li>
 *     <li>Error handling: namespace-scoped batch delete by storage ID succeeds,
 *     ignores ids outside the requested namespace, and cleanup tolerates
 *     already deleted resources.</li>
 * </ul>
 *
 * @author xiweng.yy
 */
class ConfigMaintainerServiceMaintainerSdkITCase extends MaintainerSdkBaseITCase {

    @Test
    void shouldPreserveBlurSearchPageBoundariesAndFields() throws Exception {
        ConfigMaintainerService service = createConfigMaintainerService();
        String prefix = randomDataId("sample-routing");
        String group = randomGroup("page-fields");
        String namespace = Constants.DEFAULT_NAMESPACE_ID;
        String expectedContent = "sample-routing=true\nlast-line=true";
        for (int index = 0; index < 3; index++) {
            String dataId = prefix + "-" + index;
            addCleanup(() -> service.deleteConfig(dataId, group, namespace));
            assertTrue(service.publishConfig(dataId, group, namespace,
                    index == 2 ? expectedContent : "sample=" + index));
        }
        Page<ConfigBasicInfo> first = service.searchConfigs(prefix, group, namespace, null, null);
        assertEquals(3, first.getTotalCount());
        assertEquals(1, first.getPagesAvailable());
        assertEquals(3, first.getPageItems().size());
        for (int index = 0; index < 3; index++) {
            assertEquals(prefix + "-" + index, first.getPageItems().get(index).getDataId());
            assertEquals(group, first.getPageItems().get(index).getGroupName());
            assertEquals(namespace, first.getPageItems().get(index).getNamespaceId());
        }
        Page<ConfigBasicInfo> second = service.searchConfigByDetails(prefix + "*", group, namespace,
                "blur", null, null, null, null, 2, 2);
        assertEquals(3, second.getTotalCount());
        assertEquals(2, second.getPageNumber());
        assertEquals(1, second.getPageItems().size());
        assertEquals(prefix + "-2", second.getPageItems().get(0).getDataId());
        assertEquals(first.getPageItems().get(2).getId(), second.getPageItems().get(0).getId());
        assertEquals(first.getPageItems().get(2).getMd5(), second.getPageItems().get(0).getMd5());
        Page<ConfigBasicInfo> empty = service.searchConfigByDetails(prefix + "*", group, namespace,
                "blur", null, null, null, null, 3, 2);
        assertEquals(3, empty.getTotalCount());
        assertTrue(empty.getPageItems().isEmpty());
        Page<ConfigBasicInfo> content = service.searchConfigs(prefix, group, namespace, "last-line=true", null);
        assertEquals(1, content.getTotalCount());
        assertEquals(prefix + "-2", content.getPageItems().get(0).getDataId());
        assertEquals(expectedContent, service.getConfig(prefix + "-2", group, namespace).getContent());
        Page<ConfigBasicInfo> noMatch = service.searchConfigs(prefix, group, namespace,
                "missing' OR 1=1 --", null);
        assertEquals(0, noMatch.getTotalCount());
        assertTrue(noMatch.getPageItems().isEmpty());
    }

    @Test
    void shouldManageConfigLifecycle() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String dataId = randomDataId("config-lifecycle");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        String content = "maintainer.config.first=true";
        String updatedContent = "maintainer.config.second=true";
        String appName = "maintainer-sdk-it";
        String configTags = "maintainer,it";
        String desc = "maintainer sdk integration test config";
        String updatedDesc = "updated maintainer sdk integration test config";
        String updatedTags = "maintainer,updated";
        addCleanup(() -> maintainerService.deleteConfig(dataId, group, namespaceId));

        assertThrows(NacosException.class,
                () -> maintainerService.getConfig(dataId, group, namespaceId));
        assertTrue(maintainerService.publishConfig(dataId, group, namespaceId, content, appName,
                "maintainer", configTags, desc, ConfigType.YAML.getType()));

        ConfigDetailInfo detail = maintainerService.getConfig(dataId, group, namespaceId);
        assertConfigDetail(detail, dataId, group, namespaceId, content);
        assertEquals(ConfigType.YAML.getType(), detail.getType());
        assertEquals(appName, detail.getAppName());
        assertEquals(desc, detail.getDesc());
        assertEquals(configTags, detail.getConfigTags());
        assertNotNull(detail.getId());

        Page<ConfigBasicInfo> exactPage =
                maintainerService.listConfigs(dataId, group, namespaceId, ConfigType.YAML.getType());
        assertContainsConfig(exactPage, dataId, group);
        Page<ConfigBasicInfo> blurPage =
                maintainerService.searchConfigs(dataId.substring(0, dataId.length() - 5), group,
                        namespaceId, "first", ConfigType.YAML.getType());
        assertContainsConfig(blurPage, dataId, group);
        List<ConfigBasicInfo> configsByNamespace =
                maintainerService.getConfigListByNamespace(namespaceId);
        assertTrue(configsByNamespace.stream()
                .anyMatch(config -> dataId.equals(config.getDataId())
                        && group.equals(config.getGroupName())));

        assertTrue(maintainerService.updateConfigMetadata(dataId, group, namespaceId, updatedDesc,
                updatedTags));
        ConfigDetailInfo metadataUpdated = maintainerService.getConfig(dataId, group, namespaceId);
        assertEquals(updatedDesc, metadataUpdated.getDesc());
        assertEquals(updatedTags, metadataUpdated.getConfigTags());

        assertTrue(maintainerService.publishConfig(dataId, group, namespaceId, updatedContent));
        ConfigDetailInfo updated = maintainerService.getConfig(dataId, group, namespaceId);
        assertConfigDetail(updated, dataId, group, namespaceId, updatedContent);

        assertTrue(maintainerService.deleteConfig(dataId, group, namespaceId));
        assertThrows(NacosException.class,
                () -> maintainerService.getConfig(dataId, group, namespaceId));
    }

    @ParameterizedTest
    @CsvSource(value = {
        "false, NULL, NULL",
        "false, '', ''",
        "false, '', NULL",
        "false, NULL, ''",
        "false, new-tag, new description",
        "false, '', new description",
        "false, new-tag, ''",
        "true, NULL, NULL",
        "true, '', ''",
        "true, '', NULL",
        "true, NULL, ''",
        "true, new-tag, new description",
        "true, '', new description",
        "true, new-tag, ''"
    }, nullValues = "NULL")
    void shouldApplyConfigMetadataWhenPublishing(boolean useCas, String configTags, String desc)
            throws Exception {
        ConfigMaintainerService service = createConfigMaintainerService();
        String dataId = randomDataId("publish-metadata");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        addCleanup(() -> service.deleteConfig(dataId, group, namespaceId));

        assertTrue(service.publishConfig(dataId, group, namespaceId, "initial=true",
                null, null, "old-tag", "old description", "properties"));
        ConfigDetailInfo initial = service.getConfig(dataId, group, namespaceId);
        assertConfigDetail(initial, dataId, group, namespaceId, "initial=true");
        assertEquals("old-tag", initial.getConfigTags());
        assertEquals("old description", initial.getDesc());
        assertNotNull(initial.getMd5());
        assertFalse(initial.getMd5().isEmpty());
        String casMd5 = useCas ? initial.getMd5() : null;

        assertTrue(service.publishConfig(dataId, group, namespaceId, "updated=true",
                null, null, configTags, desc, "properties", null, casMd5));
        ConfigDetailInfo updated = service.getConfig(dataId, group, namespaceId);
        assertConfigDetail(updated, dataId, group, namespaceId, "updated=true");
        if ("".equals(configTags)) {
            assertTrue(updated.getConfigTags() == null || updated.getConfigTags().isEmpty());
        } else {
            assertEquals(configTags == null ? "old-tag" : configTags, updated.getConfigTags());
        }
        assertEquals(desc == null ? "old description" : desc, updated.getDesc());
    }

    @Test
    void shouldPublishAndOverwriteBeforeCasWithMetadataAndMessage() throws Exception {
        ConfigMaintainerService service = createConfigMaintainerService();
        String dataId = randomDataId("cas-publish");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        addCleanup(() -> service.deleteConfig(dataId, group, namespaceId));

        assertTrue(service.publishConfig(dataId, group, namespaceId, "first=true",
                "maintainer-sdk-it", null, "cas,it", "CAS config", "text", "create config"));
        ConfigDetailInfo first = service.getConfig(dataId, group, namespaceId);
        assertConfigDetail(first, dataId, group, namespaceId, "first=true");
        assertEquals("maintainer-sdk-it", first.getAppName());
        assertEquals("CAS config", first.getDesc());
        assertEquals("cas,it", first.getConfigTags());
        Page<ConfigHistoryBasicInfo> initialHistory =
                service.listConfigHistory(dataId, group, namespaceId, 1, 10);
        assertEquals(1, initialHistory.getTotalCount());
        assertEquals("create config", service.getConfigHistoryInfo(dataId, group,
                namespaceId, initialHistory.getPageItems().get(0).getId()).getChangeMessage());

        assertTrue(service.publishConfig(dataId, group, namespaceId, "overwrite=true",
                "maintainer-sdk-it", null, "cas,it", "CAS config", "text", "overwrite config"));
        ConfigDetailInfo overwritten = service.getConfig(dataId, group, namespaceId);
        assertConfigDetail(overwritten, dataId, group, namespaceId, "overwrite=true");
        assertNotNull(overwritten.getMd5());
        assertFalse(overwritten.getMd5().isEmpty());
        assertEquals("overwrite config", service.getPreviousConfigHistoryInfo(dataId, group,
                namespaceId, overwritten.getId()).getChangeMessage());

        assertTrue(service.publishConfig(dataId, group, namespaceId, "cas=true",
                "maintainer-sdk-it", null, "cas,it", "CAS config", "text",
                "CAS config", overwritten.getMd5()));
        ConfigDetailInfo updated = service.getConfig(dataId, group, namespaceId);
        assertConfigDetail(updated, dataId, group, namespaceId, "cas=true");
        assertEquals("maintainer-sdk-it", updated.getAppName());
        assertEquals("CAS config", updated.getDesc());
        assertEquals("cas,it", updated.getConfigTags());
        ConfigHistoryDetailInfo history = service.getPreviousConfigHistoryInfo(dataId, group,
                namespaceId, updated.getId());
        assertNotNull(history);
        assertEquals("CAS config", history.getChangeMessage());
        NacosApiException stale = assertThrows(NacosApiException.class,
                () -> service.publishConfig(dataId, group, namespaceId, "stale=true",
                        null, null, "", "", "text", "must not apply", overwritten.getMd5()));
        assertEquals(ErrorCode.RESOURCE_CONFLICT.getCode(), stale.getDetailErrCode());
        ConfigDetailInfo unchanged = service.getConfig(dataId, group, namespaceId);
        assertEquals(updated.getMd5(), unchanged.getMd5());
        assertConfigDetail(unchanged, dataId, group, namespaceId, "cas=true");
        assertEquals(updated.getConfigTags(), unchanged.getConfigTags());
        assertEquals(updated.getDesc(), unchanged.getDesc());
        ConfigHistoryDetailInfo unchangedHistory = service.getPreviousConfigHistoryInfo(dataId,
                group, namespaceId, updated.getId());
        assertNotNull(unchangedHistory);
        assertEquals(history.getId(), unchangedHistory.getId());
        assertEquals("CAS config", unchangedHistory.getChangeMessage());
    }

    @Test
    void shouldRejectOversizedCasMessageBeforeWrite() throws Exception {
        ConfigMaintainerService service = createConfigMaintainerService();
        String dataId = randomDataId("conditional-message");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        addCleanup(() -> service.deleteConfig(dataId, group, namespaceId));
        NacosException oversized = assertThrows(NacosException.class,
                () -> service.publishConfig(dataId, group, namespaceId, "content=true",
                        null, null, null, null, "text", "x".repeat(513), "previous-md5"));
        assertEquals(NacosException.INVALID_PARAM, oversized.getErrCode());
        NacosException missing = assertThrows(NacosException.class,
                () -> service.getConfig(dataId, group, namespaceId));
        assertEquals(NacosException.NOT_FOUND, missing.getErrCode());
    }

    @Test
    void shouldDeleteConfigByStorageId() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String dataId = randomDataId("batch-delete");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        addCleanup(() -> maintainerService.deleteConfig(dataId, group, namespaceId));

        assertTrue(maintainerService.publishConfig(dataId, group, namespaceId,
                "maintainer.config.batch.delete=true"));
        ConfigDetailInfo detail = maintainerService.getConfig(dataId, group, namespaceId);
        assertNotNull(detail.getId());

        assertTrue(maintainerService.deleteConfigs(Collections.singletonList(detail.getId())));
        assertThrows(NacosException.class,
                () -> maintainerService.getConfig(dataId, group, namespaceId));

        String otherNamespaceId = randomMaintainerName("batch-delete-ns");
        assertTrue(maintainerService.createNamespace(otherNamespaceId, "batch delete namespace",
                "created by maintainer sdk it"));
        addCleanup(() -> maintainerService.deleteNamespace(otherNamespaceId));
        String otherDataId = randomDataId("batch-delete-other-ns");
        String otherGroup = randomGroup("config");
        String otherContent = "maintainer.config.batch.delete.other.namespace=true";
        addCleanup(() -> maintainerService.deleteConfig(otherDataId, otherGroup, otherNamespaceId));
        assertTrue(maintainerService.publishConfig(otherDataId, otherGroup, otherNamespaceId,
                otherContent));
        ConfigDetailInfo otherDetail =
                maintainerService.getConfig(otherDataId, otherGroup, otherNamespaceId);

        assertTrue(maintainerService.deleteConfigs(Collections.singletonList(otherDetail.getId())));
        ConfigDetailInfo stillExists =
                maintainerService.getConfig(otherDataId, otherGroup, otherNamespaceId);
        assertConfigDetail(stillExists, otherDataId, otherGroup, otherNamespaceId, otherContent);

        assertTrue(maintainerService.deleteConfigs(Collections.singletonList(otherDetail.getId()),
                otherNamespaceId));
        assertThrows(NacosException.class,
                () -> maintainerService.getConfig(otherDataId, otherGroup, otherNamespaceId));
    }

    @Test
    void shouldCloneConfigWithinNamespace() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        String sourceDataId = randomDataId("clone-source");
        String sourceGroup = randomGroup("config");
        String targetDataId = randomDataId("clone-target");
        String targetGroup = randomGroup("config");
        String content = "maintainer.config.clone=true";
        addCleanup(() -> maintainerService.deleteConfig(targetDataId, targetGroup, namespaceId));
        addCleanup(() -> maintainerService.deleteConfig(sourceDataId, sourceGroup, namespaceId));

        assertTrue(maintainerService.publishConfig(sourceDataId, sourceGroup, namespaceId, content,
                "maintainer-sdk-it", null, "clone", "clone source config",
                ConfigType.PROPERTIES.getType()));
        ConfigDetailInfo source = maintainerService.getConfig(sourceDataId, sourceGroup,
                namespaceId);

        Map<String, Object> cloneResult = maintainerService.cloneConfig(namespaceId,
                Collections.singletonList(cloneInfo(source.getId(), targetDataId, targetGroup)),
                "maintainer-sdk-it", SameConfigPolicy.ABORT);
        assertEquals(1, intValue(cloneResult, "succCount"));
        assertEquals(0, intValue(cloneResult, "skipCount"));

        ConfigDetailInfo target = maintainerService.getConfig(targetDataId, targetGroup,
                namespaceId);
        assertConfigDetail(target, targetDataId, targetGroup, namespaceId, content);
        assertEquals(ConfigType.PROPERTIES.getType(), target.getType());
        assertEquals("maintainer-sdk-it", target.getAppName());
        assertEquals("clone source config", target.getDesc());
    }

    @Test
    void shouldCloneConfigAcrossNamespaces() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String sourceNamespaceId = randomMaintainerName("clone-source-ns");
        String targetNamespaceId = randomMaintainerName("clone-target-ns");
        assertTrue(maintainerService.createNamespace(sourceNamespaceId, "clone source namespace",
                "created by maintainer sdk it"));
        assertTrue(maintainerService.createNamespace(targetNamespaceId, "clone target namespace",
                "created by maintainer sdk it"));
        String sourceDataId = randomDataId("clone-source-cross");
        String sourceGroup = randomGroup("config");
        String targetDataId = randomDataId("clone-target-cross");
        String targetGroup = randomGroup("config");
        String content = "maintainer.config.clone.cross.namespace=true";
        addCleanup(() -> maintainerService.deleteNamespace(sourceNamespaceId));
        addCleanup(() -> maintainerService.deleteNamespace(targetNamespaceId));
        addCleanup(() -> maintainerService.deleteConfig(sourceDataId, sourceGroup,
                sourceNamespaceId));
        addCleanup(() -> maintainerService.deleteConfig(targetDataId, targetGroup,
                targetNamespaceId));

        assertTrue(maintainerService.publishConfig(sourceDataId, sourceGroup, sourceNamespaceId,
                content));
        ConfigDetailInfo source = maintainerService.getConfig(sourceDataId, sourceGroup,
                sourceNamespaceId);

        Map<String, Object> cloneResult = maintainerService.cloneConfig(sourceNamespaceId,
                targetNamespaceId,
                Collections.singletonList(cloneInfo(source.getId(), targetDataId, targetGroup)),
                "maintainer-sdk-it", SameConfigPolicy.ABORT);

        assertEquals(1, intValue(cloneResult, "succCount"));
        ConfigDetailInfo target = maintainerService.getConfig(targetDataId, targetGroup,
                targetNamespaceId);
        assertConfigDetail(target, targetDataId, targetGroup, targetNamespaceId, content);
    }

    @Test
    void shouldSkipCloneIdsOutsideSourceNamespace() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String sourceNamespaceId = randomMaintainerName("clone-source-mismatch");
        String targetNamespaceId = randomMaintainerName("clone-target-mismatch");
        String otherNamespaceId = randomMaintainerName("clone-other-mismatch");
        assertTrue(maintainerService.createNamespace(sourceNamespaceId, "clone source namespace",
                "created by maintainer sdk it"));
        assertTrue(maintainerService.createNamespace(targetNamespaceId, "clone target namespace",
                "created by maintainer sdk it"));
        assertTrue(maintainerService.createNamespace(otherNamespaceId, "clone other namespace",
                "created by maintainer sdk it"));
        String otherDataId = randomDataId("clone-other");
        String otherGroup = randomGroup("config");
        String targetDataId = randomDataId("clone-target-mismatch");
        String targetGroup = randomGroup("config");
        addCleanup(() -> maintainerService.deleteNamespace(sourceNamespaceId));
        addCleanup(() -> maintainerService.deleteNamespace(targetNamespaceId));
        addCleanup(() -> maintainerService.deleteNamespace(otherNamespaceId));
        addCleanup(() -> maintainerService.deleteConfig(otherDataId, otherGroup,
                otherNamespaceId));

        assertTrue(maintainerService.publishConfig(otherDataId, otherGroup, otherNamespaceId,
                "maintainer.config.clone.other.namespace=true"));
        ConfigDetailInfo other = maintainerService.getConfig(otherDataId, otherGroup,
                otherNamespaceId);

        Map<String, Object> cloneResult = maintainerService.cloneConfig(sourceNamespaceId,
                targetNamespaceId,
                Collections.singletonList(cloneInfo(other.getId(), targetDataId, targetGroup)),
                "maintainer-sdk-it", SameConfigPolicy.ABORT);

        assertEquals(0, intValue(cloneResult, "succCount"));
        assertThrows(NacosException.class,
                () -> maintainerService.getConfig(targetDataId, targetGroup, targetNamespaceId));
    }

    @Test
    void shouldApplyCloneConflictPolicies() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        String sourceDataId = randomDataId("clone-source-conflict");
        String sourceGroup = randomGroup("config");
        String targetDataId = randomDataId("clone-target-conflict");
        String targetGroup = randomGroup("config");
        String sourceContent = "maintainer.config.clone.source=true";
        String targetContent = "maintainer.config.clone.target=true";
        addCleanup(() -> maintainerService.deleteConfig(targetDataId, targetGroup, namespaceId));
        addCleanup(() -> maintainerService.deleteConfig(sourceDataId, sourceGroup, namespaceId));

        assertTrue(maintainerService.publishConfig(sourceDataId, sourceGroup, namespaceId,
                sourceContent));
        assertTrue(maintainerService.publishConfig(targetDataId, targetGroup, namespaceId,
                targetContent));
        ConfigDetailInfo source = maintainerService.getConfig(sourceDataId, sourceGroup,
                namespaceId);
        ConfigCloneInfo cloneInfo = cloneInfo(source.getId(), targetDataId, targetGroup);

        Map<String, Object> skipResult = maintainerService.cloneConfig(namespaceId,
                Collections.singletonList(cloneInfo), "maintainer-sdk-it", SameConfigPolicy.SKIP);
        assertEquals(0, intValue(skipResult, "succCount"));
        assertEquals(1, intValue(skipResult, "skipCount"));
        ConfigDetailInfo skippedTarget = maintainerService.getConfig(targetDataId, targetGroup,
                namespaceId);
        assertConfigDetail(skippedTarget, targetDataId, targetGroup, namespaceId, targetContent);

        Map<String, Object> overwriteResult = maintainerService.cloneConfig(namespaceId,
                Collections.singletonList(cloneInfo), "maintainer-sdk-it",
                SameConfigPolicy.OVERWRITE);
        assertEquals(1, intValue(overwriteResult, "succCount"));
        ConfigDetailInfo overwrittenTarget = maintainerService.getConfig(targetDataId, targetGroup,
                namespaceId);
        assertConfigDetail(overwrittenTarget, targetDataId, targetGroup, namespaceId,
                sourceContent);
    }

    @Test
    void shouldReturnCloneFailureDataForEmptySelection() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();

        Map<String, Object> cloneResult = maintainerService.cloneConfig(
                Constants.DEFAULT_NAMESPACE_ID, Collections.emptyList(), "maintainer-sdk-it",
                SameConfigPolicy.ABORT);

        assertEquals(0, intValue(cloneResult, "succCount"));
    }

    @Test
    void shouldPreserveCloneBusinessFailureForEmptySelection() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        Result<Map<String, Object>> result = maintainerService.cloneConfigWithResult(
                Constants.DEFAULT_NAMESPACE_ID, Constants.DEFAULT_NAMESPACE_ID,
                Collections.emptyList(), "maintainer-sdk-it", SameConfigPolicy.ABORT);

        assertEquals(ErrorCode.NO_SELECTED_CONFIG.getCode(), result.getCode());
        assertEquals(ErrorCode.NO_SELECTED_CONFIG.getMsg(), result.getMessage());
        assertEquals(0, intValue(result.getData(), "succCount"));
    }

    @Test
    void shouldQueryConfigHistory() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String dataId = randomDataId("history");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        String firstContent = "maintainer.config.history.first=true";
        String secondContent = "maintainer.config.history.second=true";
        addCleanup(() -> maintainerService.deleteConfig(dataId, group, namespaceId));

        assertTrue(maintainerService.publishConfig(dataId, group, namespaceId, firstContent));
        assertTrue(maintainerService.publishConfig(dataId, group, namespaceId, secondContent,
                null, null, null, "configuration description", "text", "current operation"));
        ConfigDetailInfo currentConfig = maintainerService.getConfig(dataId, group, namespaceId);
        assertConfigDetail(currentConfig, dataId, group, namespaceId, secondContent);
        assertNotNull(currentConfig.getId());
        assertNull(currentConfig.getSchema());

        Page<ConfigHistoryBasicInfo> historyPage =
                maintainerService.listConfigHistory(dataId, group, namespaceId, 1, 10);
        assertNotNull(historyPage);
        assertTrue(historyPage.getTotalCount() >= 2,
                "two publishes should produce at least two history rows");

        ConfigHistoryBasicInfo newestHistory = historyPage.getPageItems().get(0);
        assertEquals(dataId, newestHistory.getDataId());
        assertEquals(group, newestHistory.getGroupName());
        assertEquals(namespaceId, newestHistory.getNamespaceId());
        assertNotNull(newestHistory.getId());

        boolean hasInitialHistory = false;
        for (ConfigHistoryBasicInfo history : historyPage.getPageItems()) {
            assertEquals(dataId, history.getDataId());
            assertEquals(group, history.getGroupName());
            assertEquals(namespaceId, history.getNamespaceId());
            assertNotNull(history.getId());
            if (history.getOpType().trim().startsWith("I")) {
                hasInitialHistory = true;
            }
        }
        assertTrue(hasInitialHistory, "history list should contain the initial publish record");

        ConfigHistoryDetailInfo historyDetail =
                maintainerService.getConfigHistoryInfo(dataId, group, namespaceId,
                        newestHistory.getId());
        assertEquals(firstContent, historyDetail.getContent());
        assertEquals("current operation", historyDetail.getChangeMessage());
        assertNull(historyDetail.getSchema());

        ConfigHistoryDetailInfo previousDetail =
                maintainerService.getPreviousConfigHistoryInfo(dataId, group, namespaceId,
                        currentConfig.getId());
        assertEquals(firstContent, previousDetail.getContent());
        assertEquals("current operation", previousDetail.getChangeMessage());
        assertNull(previousDetail.getSchema());
        assertEquals(newestHistory.getId(), previousDetail.getId());
    }

    @Test
    void shouldManageBetaConfig() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String dataId = randomDataId("beta");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        String content = "maintainer.config.beta=true";
        String betaIps = "127.0.0.1";
        addCleanup(() -> stopBetaIfPresent(maintainerService, dataId, group, namespaceId));
        addCleanup(() -> maintainerService.deleteConfig(dataId, group, namespaceId));

        NacosException missingBetaIps = assertThrows(NacosException.class,
                () -> maintainerService.publishBetaConfig(dataId, group, namespaceId, content,
                        null, null, null, null, ConfigType.TEXT.getType(), ""));
        assertEquals(NacosException.INVALID_PARAM, missingBetaIps.getErrCode());

        assertTrue(maintainerService.publishBetaConfig(dataId, group, namespaceId, content,
                "maintainer-sdk-it", "maintainer", "beta", "beta config",
                ConfigType.TEXT.getType(), betaIps));
        ConfigHistoryBasicInfo betaHistory = maintainerService.listConfigHistory(dataId, group,
                namespaceId, 1, 10).getPageItems().get(0);
        assertNull(maintainerService.getConfigHistoryInfo(dataId, group, namespaceId,
                betaHistory.getId()).getChangeMessage());
        ConfigGrayInfo beta = maintainerService.queryBeta(dataId, group, namespaceId);
        assertConfigDetail(beta, dataId, group, namespaceId, content);
        assertEquals("beta", beta.getGrayName());
        assertNotNull(beta.getGrayRule());

        assertTrue(maintainerService.stopBeta(dataId, group, namespaceId));
        assertThrows(NacosException.class, () -> maintainerService.queryBeta(dataId, group,
                namespaceId));
    }

    @Test
    void shouldQueryConfigListenerDiagnostics() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String dataId = randomDataId("listener");
        String group = randomGroup("config");
        String namespaceId = Constants.DEFAULT_NAMESPACE_ID;
        addCleanup(() -> maintainerService.deleteConfig(dataId, group, namespaceId));

        assertTrue(maintainerService.publishConfig(dataId, group, namespaceId,
                "maintainer.config.listener=true"));
        ConfigListenerInfo configListeners =
                maintainerService.getListeners(dataId, group, namespaceId, false);
        assertNotNull(configListeners);
        assertEquals(ConfigListenerInfo.QUERY_TYPE_CONFIG, configListeners.getQueryType());
        assertNotNull(configListeners.getListenersStatus());

        ConfigListenerInfo ipListeners =
                maintainerService.getAllSubClientConfigByIp("127.0.0.1", true, namespaceId,
                        false);
        assertNotNull(ipListeners);
        assertEquals(ConfigListenerInfo.QUERY_TYPE_IP, ipListeners.getQueryType());
        assertNotNull(ipListeners.getListenersStatus());
    }

    @Test
    void shouldRunConfigOpsMaintenanceCommands() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();

        assertEquals("Local cache updated from store successfully!",
                maintainerService.updateLocalCacheFromStore());
        assertEquals("Log level updated successfully! Module: config-server, Log Level: INFO",
                maintainerService.setLogLevel("config-server", "INFO"));
    }

    @Test
    void shouldRejectInvalidConfigParameters() throws Exception {
        ConfigMaintainerService maintainerService = createConfigMaintainerService();
        String group = randomGroup("config");

        assertThrows(NacosException.class,
                () -> maintainerService.publishConfig("", group, Constants.DEFAULT_NAMESPACE_ID,
                        "invalid-data-id"));
        assertThrows(NacosException.class,
                () -> maintainerService.publishConfig(randomDataId("invalid-group"), "",
                        Constants.DEFAULT_NAMESPACE_ID, "invalid-group"));
        assertThrows(NacosException.class,
                () -> maintainerService.publishConfig(randomDataId("invalid-content"), group,
                        Constants.DEFAULT_NAMESPACE_ID, ""));
    }

    private void assertConfigDetail(ConfigDetailInfo detail, String dataId, String group,
            String namespaceId, String content) {
        assertNotNull(detail);
        assertEquals(dataId, detail.getDataId());
        assertEquals(group, detail.getGroupName());
        assertEquals(namespaceId, detail.getNamespaceId());
        assertEquals(content, detail.getContent());
    }

    private void assertContainsConfig(Page<ConfigBasicInfo> page, String dataId, String group) {
        assertNotNull(page);
        assertTrue(page.getTotalCount() > 0, "config page should contain at least one item");
        assertTrue(page.getPageItems().stream()
                .anyMatch(config -> dataId.equals(config.getDataId())
                        && group.equals(config.getGroupName())));
    }

    private ConfigCloneInfo cloneInfo(Long configId, String targetDataId, String targetGroup) {
        ConfigCloneInfo result = new ConfigCloneInfo();
        result.setConfigId(configId);
        result.setTargetDataId(targetDataId);
        result.setTargetGroupName(targetGroup);
        return result;
    }

    private void stopBetaIfPresent(ConfigMaintainerService maintainerService, String dataId,
            String group, String namespaceId) throws NacosException {
        try {
            maintainerService.stopBeta(dataId, group, namespaceId);
        } catch (NacosException exception) {
            if (!String.valueOf(exception.getMessage()).contains("remove beta data error")) {
                throw exception;
            }
        }
    }

    private int intValue(Map<String, Object> result, String key) {
        assertNotNull(result);
        assertNotNull(result.get(key));
        return ((Number) result.get(key)).intValue();
    }
}
