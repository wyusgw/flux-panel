package com.admin.service;

import com.admin.common.lang.R;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceCategoryService {
    private final JdbcTemplate jdbc;

    public DeviceCategoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Category(Long id, String name) {}

    public R list() {
        return R.ok(jdbc.query("SELECT id, name FROM device_category ORDER BY id",
                (rs, row) -> new Category(rs.getLong("id"), rs.getString("name"))));
    }

    public R save(Long id, String value) {
        String name = value == null ? "" : value.strip();
        if (name.isEmpty() || name.length() > 100) return R.err("分组名称须为 1 到 100 个字符");
        try {
            if (id == null) {
                jdbc.update("INSERT INTO device_category (name) VALUES (?)", name);
            } else if (jdbc.update("UPDATE device_category SET name = ? WHERE id = ?", name, id) == 0) {
                return R.err("分组不存在");
            }
            return R.ok();
        } catch (DuplicateKeyException e) {
            return R.err("分组名称已存在");
        }
    }

    // 设备保存与删除分组按同一顺序加锁，避免保存时分组已被删除。
    public boolean lockForAssignment(long id) {
        return id == 0 || !jdbc.queryForList("SELECT id FROM device_category WHERE id = ? FOR UPDATE", Long.class, id).isEmpty();
    }

    @Transactional
    public R delete(Long id) {
        if (id == null || id <= 0 || !lockForAssignment(id)) return R.err("分组不存在");
        jdbc.update("UPDATE device_group SET category_id = 0 WHERE category_id = ?", id);
        jdbc.update("DELETE FROM device_category WHERE id = ?", id);
        return R.ok();
    }
}
