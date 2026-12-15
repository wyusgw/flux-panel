package com.admin.controller;

import com.admin.common.annotation.RequireRole;
import com.admin.common.aop.LogAnnotation;
import com.admin.common.lang.R;
import com.admin.service.DeviceCategoryService;
import com.admin.service.DeviceCategoryService.Category;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/deviceCategory")
@CrossOrigin
public class DeviceCategoryController extends BaseController {
    private final DeviceCategoryService service;

    public DeviceCategoryController(DeviceCategoryService service) {
        this.service = service;
    }

    @RequireRole
    @PostMapping("/list")
    public R list() {
        return service.list();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/create")
    public R create(@RequestBody Category category) {
        return service.save(null, category.name());
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/update")
    public R update(@RequestBody Category category) {
        if (category.id() == null) return R.err("请选择分组");
        return service.save(category.id(), category.name());
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/delete")
    public R delete(@RequestBody Category category) {
        return service.delete(category.id());
    }
}
