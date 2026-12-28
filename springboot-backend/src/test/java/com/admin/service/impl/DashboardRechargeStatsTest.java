package com.admin.service.impl;

import com.admin.entity.NodeDailyRawFlow;
import com.admin.entity.UserDailyRawFlow;
import com.admin.mapper.OrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DashboardRechargeStatsTest {

    @Test
    void rankingMarksOnlyMissingNamesForTranslation() {
        var dashboard = new DashboardServiceImpl();
        var user = new UserDailyRawFlow();
        user.setUserId(42);
        user.setRawBytes(100L);
        var node = new NodeDailyRawFlow();
        node.setNodeId(3L);
        node.setRawBytes(200L);
        List<Map<String, Object>> users = ReflectionTestUtils.invokeMethod(dashboard, "rankUsers",
                List.of(user), Map.of(42L, "用户42"));
        List<Map<String, Object>> nodes = ReflectionTestUtils.invokeMethod(dashboard, "rankNodes",
                List.of(node), Map.of(3L, "节点#3"));
        assertEquals(Map.of("name", "用户42", "value", 100L), users.get(0));
        assertEquals(Map.of("name", "节点#3", "value", 200L), nodes.get(0));
        users = ReflectionTestUtils.invokeMethod(dashboard, "rankUsers", List.of(user), Map.of());
        nodes = ReflectionTestUtils.invokeMethod(dashboard, "rankNodes", List.of(node), Map.of());
        assertEquals(42L, users.get(0).get("missingNameId"));
        assertEquals(3L, nodes.get(0).get("missingNameId"));
    }

    @Test
    void countsOnlyPaidRechargeAndKeepsArchivedAndLegacyOrders() throws Exception {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE orders (id BIGINT PRIMARY KEY, type VARCHAR(30), order_status INT, status INT, "
                    + "amount DECIMAL(10,2), paid_time BIGINT, created_time BIGINT)");
            ZoneId zone = ZoneId.systemDefault();
            LocalDate date = LocalDate.now(zone);
            long today = date.atStartOfDay(zone).toInstant().toEpochMilli();
            long yesterday = date.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            long lastMonth = date.withDayOfMonth(1).minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            jdbc.update("INSERT INTO orders VALUES (1,'recharge',1,0,100.00,?,?), (2,'package',1,1,60.00,?,?), "
                    + "(3,'recharge',0,1,5.00,NULL,?), (4,'recharge',1,1,12.50,0,?)",
                    today, yesterday, today, today, today, lastMonth);

            MybatisConfiguration configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(OrderMapper.class);
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(database);
            factory.setConfiguration(configuration);
            DashboardServiceImpl dashboard = new DashboardServiceImpl();
            ReflectionTestUtils.setField(dashboard, "orderMapper", new SqlSessionTemplate(factory.getObject()).getMapper(OrderMapper.class));

            DashboardServiceImpl.RechargeStats stats = (DashboardServiceImpl.RechargeStats) dashboard.getRechargeStats().getData();
            assertEquals(new BigDecimal("100.00"), stats.today());
            assertEquals(new BigDecimal("100.00"), stats.thisMonth());
            assertEquals(new BigDecimal("12.50"), stats.lastMonth());
            assertEquals(new BigDecimal("100.00"), stats.dailyTrend().get(13).amount());
            assertEquals(new BigDecimal("100.00"), stats.monthlyTrend().get(5).amount());
            assertEquals(new BigDecimal("12.50"), stats.monthlyTrend().get(4).amount());
        } finally {
            database.shutdown();
        }
    }
}
