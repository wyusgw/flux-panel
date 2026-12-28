package com.admin.controller;

import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

@Controller
public class CustomErrorController implements ErrorController {

    @RequestMapping("/error")
    public void handleError(HttpServletRequest request, HttpServletResponse response) {
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        response.setContentType("text/html; charset=UTF-8");
        if (String.valueOf(HttpStatus.NOT_FOUND.value()).equals(String.valueOf(status))) {
            response.setStatus(HttpStatus.NOT_FOUND.value());
            response.setContentLength(0);
        }
    }
}
