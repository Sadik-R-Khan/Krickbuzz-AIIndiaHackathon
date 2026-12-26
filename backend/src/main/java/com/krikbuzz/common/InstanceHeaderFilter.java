package com.krikbuzz.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Stamps every /api/** response with the handling replica ID so Nginx load balancing
 * across api-1 / api-2 is observable directly from HTTP headers.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InstanceHeaderFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-Krikbuzz-Instance";

    private final String instanceId;

    public InstanceHeaderFilter(@Value("${app.instance-id:local}") String instanceId) {
        this.instanceId = (instanceId == null || instanceId.isBlank()) ? "local" : instanceId.trim();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || (!uri.equals("/api") && !uri.startsWith("/api/"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        response.setHeader(HEADER_NAME, instanceId);
        filterChain.doFilter(request, response);
    }
}
