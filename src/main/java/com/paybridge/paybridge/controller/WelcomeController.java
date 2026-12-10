
package com.paybridge.paybridge.controller;

import com.paybridge.paybridge.dto.WelcomeResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class WelcomeController {

    @GetMapping("/welcome")
    public WelcomeResponse getWelcome() {

        return new WelcomeResponse(
            "PayBridge",
            "1.0.0",
            "Welcome to PayBridge",
            "USD"
        );
    }
}
