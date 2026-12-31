package com.admin.controller;

import com.admin.common.aop.LogAnnotation;
import com.admin.common.annotation.RequireRole;
import com.admin.common.lang.R;
import com.admin.service.TaskQueueService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/taskQueue")
@CrossOrigin
public class TaskQueueController extends BaseController {

    @Autowired
    private TaskQueueService taskQueueService;

    @LogAnnotation
    @RequireRole
    @PostMapping("/health")
    public R health() {
        return taskQueueService.getHealth();
    }
}
