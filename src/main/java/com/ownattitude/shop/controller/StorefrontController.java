package com.ownattitude.shop.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class StorefrontController {
    @GetMapping({"/checkout/success", "/checkout/cancel"})
    public String checkoutReturn() {
        return "forward:/index.html";
    }
}
