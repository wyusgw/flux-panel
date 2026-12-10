package com.admin.common.utils;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InviteRegistrationPolicyTest {
    @ParameterizedTest
    @CsvSource({
            ",,disabled", "disabled,,disabled", "optional,,optional", "required,,required",
            "disabled,true,optional", "disabled,false,disabled", "optional,false,disabled",
            "optional,true,optional", "required,false,required", "required,true,required"
    })
    void resolvesLegacySettingsAndExplicitSwitch(String policy, String enabled, String expected) {
        assertEquals(expected, InviteRegistrationPolicy.resolve(policy, enabled));
    }
}
