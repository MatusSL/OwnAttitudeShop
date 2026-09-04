package com.ownattitude.shop.controller;

import com.ownattitude.shop.response.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("${api.prefix}/demo")
public class DemoController {
    @GetMapping("/")
    public ResponseEntity<ApiResponse> index() {
        return ResponseEntity.ok(new ApiResponse(HttpStatus.OK, null, "success"));
    }
}
