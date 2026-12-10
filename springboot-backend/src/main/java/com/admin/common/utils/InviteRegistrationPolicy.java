package com.admin.common.utils;

public final class InviteRegistrationPolicy {
    private InviteRegistrationPolicy() {}

    public static String resolve(String policy, String enabled) {
        if ("required".equals(policy)) return "required";
        if ("false".equals(enabled)) return "disabled";
        return "true".equals(enabled) || "optional".equals(policy) ? "optional" : "disabled";
    }
}
