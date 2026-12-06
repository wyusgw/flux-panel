package com.admin.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForwardMapperTest {
    @Test
    void forwardListsRenderExecutingTaskFilterForImmutableLists() throws Exception {
        Configuration config = new Configuration();
        String resource = "mapper/ForwardMapper.xml";
        try (InputStream xml = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(xml, config, resource, config.getSqlFragments()).parse();
        }
        Map<String, Object> params = new HashMap<>();
        params.put("userId", 1);
        params.put("retryLimit", 3);
        for (String name : List.of("selectAllForwardsWithTunnel", "selectForwardsWithTunnelByUserId")) {
            var query = config.getMappedStatement(ForwardMapper.class.getName() + "." + name);
            params.put("executingIds", null);
            assertFalse(query.getBoundSql(params).getSql().contains("WHEN q.id IN"));
            params.put("executingIds", List.of());
            assertFalse(query.getBoundSql(params).getSql().contains("WHEN q.id IN"));
            params.put("executingIds", List.of(7L, 11L));
            String sql = query.getBoundSql(params).getSql().replaceAll("\\s+", "");
            assertTrue(sql.contains("WHENq.idIN(?,?)THEN4"));
        }
    }
}
