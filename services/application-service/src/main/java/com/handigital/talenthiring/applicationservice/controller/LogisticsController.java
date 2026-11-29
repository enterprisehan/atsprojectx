package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.LogisticsResponse;
import com.handigital.talenthiring.applicationservice.dto.LogisticsSubmitRequest;
import com.handigital.talenthiring.applicationservice.dto.PublicActionResponse;
import com.handigital.talenthiring.applicationservice.service.ApplicationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/application-logistics")
public class LogisticsController {

    private final ApplicationService applicationService;

    public LogisticsController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping("/{token}")
    public LogisticsResponse getLogistics(
            @PathVariable String token
    ) {
        return applicationService.getLogistics(token);
    }

    @PostMapping("/{token}")
    public PublicActionResponse submit(
            @PathVariable String token,
            @Valid @RequestBody LogisticsSubmitRequest request
    ) {
        return applicationService.submitLogistics(
                token,
                request
        );
    }
}