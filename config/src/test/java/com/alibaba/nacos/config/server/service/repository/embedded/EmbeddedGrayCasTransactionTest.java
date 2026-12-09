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

package com.alibaba.nacos.config.server.service.repository.embedded;

import com.alibaba.nacos.common.utils.MD5Utils;
import com.alibaba.nacos.config.server.model.ConfigInfo;
import com.alibaba.nacos.config.server.model.ConfigInfoGrayWrapper;
import com.alibaba.nacos.config.server.model.ConfigOperateResult;
import com.alibaba.nacos.core.distributed.id.IdGeneratorManager;
import com.alibaba.nacos.persistence.datasource.DataSourceService;
import com.alibaba.nacos.persistence.datasource.DynamicDataSource;
import com.alibaba.nacos.persistence.repository.embedded.EmbeddedStorageContextHolder;
import com.alibaba.nacos.persistence.repository.embedded.operate.StandaloneDatabaseOperateImpl;
import com.alibaba.nacos.sys.env.EnvUtil;
import org.apache.derby.jdbc.EmbeddedDriver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.alibaba.nacos.config.server.service.repository.ConfigRowMapperInjector.CONFIG_INFO_GRAY_WRAPPER_ROW_MAPPER;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddedGrayCasTransactionTest {
    
    private static final String DATA_ID = "gray-cas-data";
    
    private static final String GROUP = "gray-cas-group";
    
    private static final String TENANT = "gray-cas-tenant";
    
    private static final String GRAY_NAME = "beta";
    
    private static final String GRAY_RULE =
        "{\"type\":\"beta\",\"version\":\"1.0.0\",\"expr\":\"127.0.0.1\",\"priority\":2147483647}";
    
    @TempDir
    Path directory;
    
    private ConfigurableEnvironment previousEnvironment;
    
    private boolean previousStandalone;
    
    private String jdbcUrl;
    
    private JdbcTemplate jdbcTemplate;
    
    private BarrierDatabaseOperate databaseOperate;
    
    private EmbeddedHistoryConfigInfoPersistServiceImpl historyPersistService;
    
    private EmbeddedConfigInfoGrayPersistServiceImpl grayPersistService;
    
    @BeforeEach
    void setUp() throws Exception {
        new EmbeddedDriver();
        previousEnvironment = EnvUtil.getEnvironment();
        previousStandalone = EnvUtil.getStandaloneMode();
        EnvUtil.setEnvironment(new MockEnvironment());
        EnvUtil.setIsStandalone(true);
        jdbcUrl = "jdbc:derby:" + directory.resolve("database").toAbsolutePath() + ";create=true";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(jdbcUrl, "nacos", "nacos");
        createSchema(dataSource);
        jdbcTemplate = new JdbcTemplate(dataSource);
        
        databaseOperate = new BarrierDatabaseOperate();
        ReflectionTestUtils.setField(databaseOperate, "jdbcTemplate", jdbcTemplate);
        ReflectionTestUtils.setField(databaseOperate, "transactionTemplate",
            new TransactionTemplate(
                new DataSourceTransactionManager(dataSource)));
        
        DataSourceService dataSourceService = Mockito.mock(DataSourceService.class);
        Mockito.when(dataSourceService.getDataSourceType()).thenReturn("derby");
        DynamicDataSource dynamicDataSource = Mockito.mock(DynamicDataSource.class);
        Mockito.when(dynamicDataSource.getDataSource()).thenReturn(dataSourceService);
        try (MockedStatic<DynamicDataSource> mocked = Mockito.mockStatic(DynamicDataSource.class)) {
            mocked.when(DynamicDataSource::getInstance).thenReturn(dynamicDataSource);
            historyPersistService =
                new EmbeddedHistoryConfigInfoPersistServiceImpl(databaseOperate);
            grayPersistService = new EmbeddedConfigInfoGrayPersistServiceImpl(databaseOperate,
                Mockito.mock(IdGeneratorManager.class), historyPersistService);
        }
        
        grayPersistService.addConfigInfoGrayAtomic(1L, config("old", "old"), GRAY_NAME, GRAY_RULE,
            "127.0.0.1", "seed");
        historyPersistService.insertConfigHistoryAtomic(1L, config("old", "old"), "127.0.0.1",
            "seed", new Timestamp(System.currentTimeMillis()), "I", "gray", GRAY_NAME, "{}");
        assertTrue(databaseOperate.blockUpdate());
        assertEquals(1, historyCount());
    }
    
    @AfterEach
    void tearDown() {
        EmbeddedStorageContextHolder.cleanAllContext();
        try {
            DriverManager.getConnection(jdbcUrl.replace(";create=true", ";shutdown=true"),
                "nacos", "nacos");
        } catch (SQLException e) {
            assertEquals("08006", e.getSQLState());
        }
        EnvUtil.setIsStandalone(previousStandalone);
        EnvUtil.setEnvironment(previousEnvironment);
    }
    
    @Test
    void successfulCasPersistsPreviousVersionWithConfig() {
        ConfigOperateResult result = cas("new", "old");
        reopen();
        
        assertAll(() -> assertTrue(result.isSuccess()), () -> assertEquals("new", content()),
            () -> assertEquals(2, historyCount()), () -> assertEquals(1,
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM his_config_info "
                    + "WHERE op_type='U' AND CAST(content AS VARCHAR(100))='old'", Integer.class)));
    }
    
    @Test
    void staleMd5DoesNotChangeConfigOrHistory() {
        ConfigOperateResult result = cas("rejected", "stale");
        reopen();
        
        assertAll(() -> assertFalse(result.isSuccess()), () -> assertEquals("old", content()),
            () -> assertEquals(1, historyCount()));
    }
    
    @Test
    void queryThenRaceRejectsLosingCasAndAllowsNextRequest() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        databaseOperate.readDone = new CountDownLatch(1);
        databaseOperate.resume = new CountDownLatch(1);
        Future<ConfigOperateResult> losing = executor.submit(() -> {
            databaseOperate.blockThread = Thread.currentThread();
            ConfigOperateResult result = cas("loser", "old");
            assertTrue(EmbeddedStorageContextHolder.getCurrentSqlContext().isEmpty());
            assertTrue(EmbeddedStorageContextHolder.getCurrentExtendInfo().isEmpty());
            return result;
        });
        try {
            assertTrue(databaseOperate.readDone.await(20, TimeUnit.SECONDS));
            assertTrue(grayPersistService.updateConfigInfo4Gray(config("winner", "old"), GRAY_NAME,
                GRAY_RULE, "127.0.0.1", "competitor").isSuccess());
            databaseOperate.resume.countDown();
            ConfigOperateResult losingResult = losing.get(20, TimeUnit.SECONDS);
            int raceHistoryCount = historyCount();
            String raceContent = content();
            ConfigOperateResult next = executor.submit(() -> cas("next", "winner"))
                .get(20, TimeUnit.SECONDS);
            reopen();
            
            assertAll(() -> assertFalse(losingResult.isSuccess()),
                () -> assertEquals("winner", raceContent),
                () -> assertEquals(2, raceHistoryCount), () -> assertTrue(next.isSuccess()),
                () -> assertEquals("next", content()), () -> assertEquals(3, historyCount()));
        } finally {
            databaseOperate.resume.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(20, TimeUnit.SECONDS));
        }
    }
    
    @Test
    void historyInsertFailureRollsBackConfigAndNextRequestSucceeds() {
        ConfigOperateResult failed =
            grayPersistService.insertOrUpdateGrayCas(config("rejected", "old"),
                GRAY_NAME, GRAY_RULE, "x".repeat(51), "writer");
        reopen();
        String failedContent = content();
        int failedHistoryCount = historyCount();
        assertTrue(EmbeddedStorageContextHolder.getCurrentSqlContext().isEmpty());
        assertTrue(EmbeddedStorageContextHolder.getCurrentExtendInfo().isEmpty());
        
        ConfigOperateResult next =
            grayPersistService.insertOrUpdateGray(config("next", "old"), GRAY_NAME,
                GRAY_RULE, "127.0.0.1", "writer");
        reopen();
        
        assertAll(() -> assertFalse(failed.isSuccess()), () -> assertEquals("old", failedContent),
            () -> assertEquals(1, failedHistoryCount), () -> assertTrue(next.isSuccess()),
            () -> assertEquals("next", content()), () -> assertEquals(2, historyCount()));
    }
    
    private void createSchema(DriverManagerDataSource dataSource) throws Exception {
        String schema;
        try (var schemaStream =
            new ClassPathResource("META-INF/derby-schema.sql").getInputStream()) {
            schema = new String(schemaStream.readAllBytes(), StandardCharsets.UTF_8);
        }
        String createStatements = schema.split("ALTER TABLE his_config_info", 2)[0];
        new ResourceDatabasePopulator(new ByteArrayResource(
            createStatements.getBytes(StandardCharsets.UTF_8))).execute(dataSource);
    }
    
    private ConfigInfo config(String content, String expectedContent) {
        ConfigInfo configInfo = new ConfigInfo(DATA_ID, GROUP, TENANT, "app", content);
        configInfo.setMd5(MD5Utils.md5Hex(expectedContent, "UTF-8"));
        return configInfo;
    }
    
    private ConfigOperateResult cas(String content, String expectedContent) {
        return grayPersistService.insertOrUpdateGrayCas(config(content, expectedContent), GRAY_NAME,
            GRAY_RULE, "127.0.0.1", "writer");
    }
    
    private int historyCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM his_config_info", Integer.class);
    }
    
    private String content() {
        ConfigInfoGrayWrapper configInfo = grayPersistService.findConfigInfo4Gray(DATA_ID, GROUP,
            TENANT, GRAY_NAME);
        return configInfo.getContent();
    }
    
    private void reopen() {
        try {
            DriverManager.getConnection(jdbcUrl.replace(";create=true", ";shutdown=true"), "nacos",
                "nacos");
        } catch (SQLException e) {
            assertEquals("08006", e.getSQLState());
        }
        assertEquals(1, jdbcTemplate.queryForObject("VALUES 1", Integer.class));
    }
    
    private static class BarrierDatabaseOperate extends StandaloneDatabaseOperateImpl {
        
        private volatile Thread blockThread;
        
        private volatile CountDownLatch readDone;
        
        private volatile CountDownLatch resume;
        
        @Override
        public <R> R queryOne(String sql, Object[] args,
            org.springframework.jdbc.core.RowMapper<R> mapper) {
            R result = super.queryOne(sql, args, mapper);
            if (Thread.currentThread() == blockThread
                && mapper == CONFIG_INFO_GRAY_WRAPPER_ROW_MAPPER) {
                blockThread = null;
                readDone.countDown();
                try {
                    assertTrue(resume.await(20, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
            return result;
        }
    }
}
