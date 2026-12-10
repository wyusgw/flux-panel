package com.admin.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InviteVerificationMigrationTest {
    @ParameterizedTest
    @CsvSource({
            "false,true,,,false", "false,true,false,configured,false", "false,true,true,'   ',false",
            "false,true,true,configured,true", "false,false,true,configured,false",
            "true,true,false,,true", "true,true,true,configured,true"
    })
    void onlyRepairsAnUnusableLegacySwitch(boolean previouslyInstalled, String required, String enabled,
                                            String token, String expected) throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE `config` (`name` varchar PRIMARY KEY, `value` varchar, `time` bigint)");
        jdbc.update("INSERT INTO `config` VALUES ('invite_require_telegram',?,0)", required);
        jdbc.update("INSERT INTO `config` VALUES ('invite_register_policy','required',0)");
        if (enabled != null) jdbc.update("INSERT INTO `config` VALUES ('telegram_enabled',?,0)", enabled);
        if (token != null) jdbc.update("INSERT INTO `config` VALUES ('telegram_bot_token',?,0)", token);
        if (previouslyInstalled) jdbc.execute("CREATE TABLE invite_telegram_verification(chat_id varchar PRIMARY KEY)");

        String script = Files.readString(Path.of("..", "database", "update.sql"));
        int start = script.indexOf("SET @legacy_invite_verification");
        int update = script.indexOf("UPDATE `config`", start);
        String repair = script.substring(start, script.indexOf(';', update) + 1);
        // H2's MySQL mode uses Java regex, case-sensitive varchar and a separate current schema.
        repair = repair.replace("DATABASE()", "SCHEMA()").replace("BINARY `value`", "`value`")
                .replace("[^[:space:]]", "[^\\s]");
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            for (String sql : repair.split(";")) {
                if (!sql.isBlank()) statement.execute(sql);
            }
        }
        assertEquals(expected, jdbc.queryForObject("SELECT `value` FROM `config` WHERE `name`='invite_require_telegram'", String.class));
        assertEquals("required", jdbc.queryForObject("SELECT `value` FROM `config` WHERE `name`='invite_register_policy'", String.class));
    }
}
