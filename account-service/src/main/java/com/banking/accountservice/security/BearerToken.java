package com.banking.accountservice.security;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Returns the Authorization header of the request currently being handled. */
public final class BearerToken {

    private BearerToken() {}

    public static String current() {
        var attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        String header = attrs != null ? attrs.getRequest().getHeader("Authorization") : null;
        if (header == null || !header.startsWith("Bearer ")) {
            throw new IllegalStateException("Missing bearer token");
        }
        return header;
    }
}