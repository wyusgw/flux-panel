package com.admin.service.impl;

import com.admin.common.lang.R;
import com.admin.entity.TaskQueue;
import com.admin.mapper.TaskQueueMapper;
import com.admin.service.TaskHandler;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TaskQueueWakeupTest {

    private final LinkedBlockingQueue<TaskQueue> handled = new LinkedBlockingQueue<>();
    private TaskQueueServiceImpl service;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:queue" + System.nanoTime()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        String schema = Files.readString(Path.of("..", "database", "install.sql"));
        int start = schema.indexOf("CREATE TABLE `task_queue` (");
        int end = schema.indexOf(") ENGINE=InnoDB", start);
        jdbc.execute(schema.substring(start, end).replace("`id` int(10) NOT NULL", "`id` BIGINT AUTO_INCREMENT PRIMARY KEY")
                .replace(" STORED", "") + ")");

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(TaskQueueMapper.class);
        factory.setConfiguration(configuration);

        TaskHandler handler = mock(TaskHandler.class);
        when(handler.getTaskType()).thenReturn("FORWARD_SYNC");
        when(handler.handle(any())).thenAnswer(call -> {
            handled.add(call.getArgument(0));
            return R.ok();
        });
        service = new TaskQueueServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", new SqlSessionTemplate(factory.getObject()).getMapper(TaskQueueMapper.class));
        ReflectionTestUtils.setField(service, "taskHandlers", List.of(handler));
        ReflectionTestUtils.invokeMethod(service, "initHandlerMap");
    }

    @AfterEach
    void tearDown() {
        if (service != null) {
            ReflectionTestUtils.invokeMethod(service, "shutdownDispatchExecutor");
        }
    }

    @Test
    void startupRestoresRetryAndWakesItWhenTheBackoffExpires() throws Exception {
        long now = System.currentTimeMillis();
        insert("delayed", 1, now - 299_000);
        insert("exhausted", 20, now - 3_700_000);
        insert("deployment:12", 0, now);

        service.wakePendingTasks();

        assertNull(handled.poll(100, TimeUnit.MILLISECONDS));
        assertEquals("delayed", handled.poll(5, TimeUnit.SECONDS).getDedupKey());
        assertNull(handled.poll(150, TimeUnit.MILLISECONDS));
    }

    @Test
    void committedEnqueueWakesDispatcherWhileRolledBackEnqueueDoesNotRun() throws Exception {
        insert("future", 1, System.currentTimeMillis());
        service.wakePendingTasks();

        transaction.executeWithoutResult(status -> {
            service.enqueue("FORWARD_SYNC", "rolled-back", "{}", List.of(), null);
            status.setRollbackOnly();
        });
        transaction.executeWithoutResult(status -> service.enqueue("FORWARD_SYNC", "committed", "{}", List.of(), null));

        assertEquals("committed", handled.poll(5, TimeUnit.SECONDS).getDedupKey());
        assertNull(handled.poll(150, TimeUnit.MILLISECONDS));
    }

    @Test
    void dashboardHealthCountsPendingRetriesAndRecentCompletions() {
        long now = System.currentTimeMillis();
        insert("waiting", 0, now);
        insert("retrying", 1, now);
        insert("exhausted", 20, now);
        jdbc.update("INSERT INTO task_queue (task_type,status,retry_count,created_time,updated_time,completed_time) "
                + "VALUES ('NODE_SETTINGS_SYNC','SUCCESS',0,1,1,?),('ORDER_PURCHASE','SUCCESS',0,1,1,?)",
                now - 3700000, now);
        assertEquals(Map.of(
                "running", true,
                "queuedCount", 1L,
                "retryingCount", 1L,
                "exhaustedCount", 1L,
                "successLastHour", 1L
        ), service.getHealth().getData());
    }

    private void insert(String dedupKey, int retries, long updatedTime) {
        jdbc.update("INSERT INTO task_queue (task_type, dedup_key, status, retry_count, created_time, updated_time) "
                        + "VALUES ('FORWARD_SYNC', ?, 'PENDING', ?, ?, ?)",
                dedupKey, retries, updatedTime, updatedTime);
    }
}
