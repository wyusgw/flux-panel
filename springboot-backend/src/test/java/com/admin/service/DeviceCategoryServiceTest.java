package com.admin.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import static org.junit.jupiter.api.Assertions.*;

class DeviceCategoryServiceTest {
    @Test
    void categoriesAreSeparateFromPersonalGroupsAndVisibility() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:deviceCategories;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE device_category(id int auto_increment primary key, name varchar(100) not null unique)");
        jdbc.execute("CREATE TABLE device_group(id int primary key, category_id int, single_tunnel_group_id int)");
        var service = new DeviceCategoryService(jdbc);
        assertNotEquals(0, service.save(null, " ").getCode());
        assertEquals(0, service.save(null, " first ").getCode());
        assertNotEquals(0, service.save(null, "first").getCode());
        assertEquals(0, service.save(1L, "renamed").getCode());
        assertEquals(java.util.List.of(new DeviceCategoryService.Category(1L, "renamed")), service.list().getData());
        jdbc.update("INSERT INTO device_group VALUES (1,1,9),(2,0,3)");
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            assertTrue(service.lockForAssignment(1));
            assertEquals(0, service.delete(1L).getCode());
            assertFalse(service.lockForAssignment(1));
            assertTrue(service.lockForAssignment(0));
        });
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM device_group WHERE category_id=0", Integer.class));
        assertEquals(9, jdbc.queryForObject("SELECT single_tunnel_group_id FROM device_group WHERE id=1", Integer.class));
    }
}
