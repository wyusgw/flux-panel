package com.admin.controller;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.RequestDispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CustomErrorControllerTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"en-US", "zh-TW", "zh-CN"})
    void returnsEmptyNotFoundResponse(String language) {
        var request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 404);
        if (language != null) request.addHeader("Accept-Language", language);
        var response = new MockHttpServletResponse();

        new CustomErrorController().handleError(request, response);

        assertEquals(404, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length);
    }
}
