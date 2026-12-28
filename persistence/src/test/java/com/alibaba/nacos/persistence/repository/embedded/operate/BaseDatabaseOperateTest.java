/*
 * Copyright 1999-2023 Alibaba Group Holding Ltd.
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

package com.alibaba.nacos.persistence.repository.embedded.operate;

import com.alibaba.nacos.persistence.exception.NJdbcException;
import com.alibaba.nacos.persistence.repository.embedded.EmbeddedStorageContextHolder;
import com.alibaba.nacos.persistence.repository.embedded.sql.ModifyRequest;
import org.apache.derby.jdbc.EmbeddedDriver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BaseDatabaseOperateTest {
    
    private static final String TEST_SQL = "UPDATE config_info SET data_id = 'test' WHERE id = ?;";
    
    private static final Object[] ARGS = new Object[1];
    
    @Spy
    BaseDatabaseOperate baseDatabaseOperate;
    
    @Mock
    BiConsumer<Boolean, Throwable> consumer;
    
    @Mock
    TransactionTemplate transactionTemplate;
    
    @Mock
    JdbcTemplate jdbcTemplate;
    
    @AfterEach
    void tearDown() {
        EmbeddedStorageContextHolder.cleanAllContext();
    }
    
    @Test
    void testUpdateSuccessWithConsumer() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenReturn(1);
        assertTrue(
            baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, consumer));
        verify(consumer).accept(eq(Boolean.TRUE), eq(null));
    }
    
    @Test
    void testUpdateSuccessWithConsumerAndRollback() {
        List<ModifyRequest> requests = mockRequest(true);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenReturn(1);
        assertTrue(
            baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, consumer));
        verify(consumer).accept(eq(Boolean.TRUE), eq(null));
    }
    
    @Test
    void testUpdateFailedWithConsumerAndRollback() {
        List<ModifyRequest> requests = mockRequest(true);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenReturn(0);
        assertFalse(
            baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, consumer));
        verify(consumer).accept(eq(Boolean.FALSE), any(IllegalTransactionStateException.class));
    }
    
    @Test
    void testUpdateFailedWithConsumerAndBadSqlException() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenThrow(
            new BadSqlGrammarException("test", TEST_SQL, new SQLException("test")));
        assertFalse(
            baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, consumer));
        verify(consumer).accept(eq(Boolean.FALSE), any(BadSqlGrammarException.class));
    }
    
    @Test
    void testUpdateWithConsumerAndDataIntegrityViolationException() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS))
            .thenThrow(new DataIntegrityViolationException("test"));
        assertFalse(
            baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, consumer));
        verify(consumer).accept(eq(Boolean.FALSE), any(DataIntegrityViolationException.class));
    }
    
    @Test
    void testDerbyBatchRollsBackBeforeFailureCallback(@TempDir Path directory) {
        new EmbeddedDriver();
        String url = "jdbc:derby:" + directory.resolve("database").toAbsolutePath();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url + ";create=true");
        JdbcTemplate derby = new JdbcTemplate(dataSource);
        TransactionTemplate transaction = new TransactionTemplate(
            new DataSourceTransactionManager(dataSource));
        derby.execute("CREATE TABLE config_state (content VARCHAR(32))");
        try {
            derby.execute("CREATE TABLE config_history (source_ip VARCHAR(8))");
            derby.update("INSERT INTO config_state (content) VALUES ('original')");
            String selectContent = "SELECT content FROM config_state";
            List<ModifyRequest> requests = List.of(
                request("UPDATE config_state SET content = 'updated'"),
                request("INSERT INTO config_history (source_ip) VALUES ('192.0.2.10')"));
            AtomicBoolean callbackInTransaction = new AtomicBoolean();
            doAnswer(invocation -> {
                callbackInTransaction
                    .set(TransactionSynchronizationManager.isActualTransactionActive());
                return null;
            }).when(consumer).accept(eq(Boolean.FALSE), any(DataIntegrityViolationException.class));
            
            assertFalse(baseDatabaseOperate.update(transaction, derby, requests, consumer));
            
            verify(consumer).accept(eq(Boolean.FALSE), any(DataIntegrityViolationException.class));
            verifyNoMoreInteractions(consumer);
            assertEquals("original", derby.queryForObject(selectContent, String.class));
            assertFalse(callbackInTransaction.get());
            assertEquals(0,
                derby.queryForObject("SELECT COUNT(*) FROM config_history", Integer.class));
            assertTrue(baseDatabaseOperate.update(transaction, derby, List.of(requests.get(0))));
            assertEquals("updated", derby.queryForObject(selectContent, String.class));
        } finally {
            SQLException shutdown = assertThrows(SQLException.class,
                () -> DriverManager.getConnection(url + ";shutdown=true"));
            assertEquals("08006", shutdown.getSQLState());
        }
    }
    
    @Test
    void testUpdateWithConsumerAndCannotGetJdbcConnectionException() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS))
            .thenThrow(new CannotGetJdbcConnectionException("test"));
        assertThrows(CannotGetJdbcConnectionException.class,
            () -> baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests,
                consumer));
        verify(consumer, never()).accept(any(), any());
    }
    
    @Test
    void testUpdateWithConsumerAndDataAccessException() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenThrow(new NJdbcException("test"));
        assertThrows(NJdbcException.class,
            () -> baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests,
                consumer));
        verify(consumer, never()).accept(any(), any());
    }
    
    @Test
    void testUpdateSuccessWithoutConsumer() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenReturn(1);
        assertTrue(baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, null));
    }
    
    @Test
    void testUpdateFailedWithoutConsumerAndRollback() {
        List<ModifyRequest> requests = mockRequest(true);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS)).thenReturn(0);
        assertFalse(baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, null));
    }
    
    @Test
    void testUpdateWithoutConsumerAndDataIntegrityViolationException() {
        List<ModifyRequest> requests = mockRequest(false);
        when(transactionTemplate.execute(any(TransactionCallback.class))).then(invocationOnMock -> {
            TransactionCallback callback =
                invocationOnMock.getArgument(0, TransactionCallback.class);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(jdbcTemplate.update(TEST_SQL, ARGS))
            .thenThrow(new DataIntegrityViolationException("test"));
        assertFalse(baseDatabaseOperate.update(transactionTemplate, jdbcTemplate, requests, null));
    }
    
    private List<ModifyRequest> mockRequest(boolean rollback) {
        ModifyRequest modifyRequest1 = new ModifyRequest();
        modifyRequest1.setSql(TEST_SQL);
        modifyRequest1.setArgs(ARGS);
        modifyRequest1.setRollBackOnUpdateFail(rollback);
        List<ModifyRequest> modifyRequests = new ArrayList<>();
        modifyRequests.add(modifyRequest1);
        return modifyRequests;
    }
    
    private ModifyRequest request(String sql) {
        ModifyRequest request = new ModifyRequest();
        request.setSql(sql);
        request.setArgs(new Object[0]);
        return request;
    }
}
