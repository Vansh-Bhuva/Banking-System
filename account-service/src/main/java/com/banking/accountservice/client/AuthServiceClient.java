package com.banking.accountservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.Map;

@FeignClient(name = "auth-service", url = "${auth.service.url}")
public interface AuthServiceClient {

    /** The caller's own profile (includes kycStatus), authenticated with the caller's token. */
    @GetMapping("/api/auth/profile")
    Map<String, Object> getMyProfile(@RequestHeader("Authorization") String bearerToken);

    /** Admin view of any user (includes kycStatus), authenticated with the admin's token. */
    @GetMapping("/api/v1/admin/users/{id}")
    Map<String, Object> getUserAsAdmin(@PathVariable("id") Long id,
                                       @RequestHeader("Authorization") String bearerToken);
}