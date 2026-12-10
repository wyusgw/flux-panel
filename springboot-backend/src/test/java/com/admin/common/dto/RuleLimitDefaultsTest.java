package com.admin.common.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RuleLimitDefaultsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @CsvSource({"'{}', 99999", "'{\"num\":null}', 99999", "'{\"num\":0}', 0", "'{\"num\":12}', 12"})
    void accountLimit(String json, int expected) throws Exception {
        assertEquals(expected, mapper.readValue(json, UserDto.class).getNum().intValue());
        assertEquals(expected, mapper.readValue(json, UserUpdateDto.class).getNum().intValue());
    }

    @ParameterizedTest
    @CsvSource({"'{}', 0", "'{\"maxRules\":null}', 0", "'{\"maxRules\":0}', 0", "'{\"maxRules\":12}', 12"})
    void packageLimit(String json, int expected) throws Exception {
        assertEquals(expected, mapper.readValue(json, PackagePlanDto.class).getMaxRules().intValue());
        assertEquals(expected, mapper.readValue(json, PackagePlanUpdateDto.class).getMaxRules().intValue());
    }
}
