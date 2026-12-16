package com.villagebooker.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

// Limits the public routes that can be abused without an account (guessing passwords, mass registration, flooding
// someone's inbox): at most LIMITS requests per minute from one IP address, then 429 TOO_MANY_REQUESTS with
// Retry-After. The IP is request.getRemoteAddr(): behind a proxy on deploy it must be the client's address (forwarded
// headers from that proxy only), or every user shares the proxy's limit.
// Off in tests (app.rate-limit.enabled=false), which register many users from one address.
// Not a @Component on purpose: it is added only to the security filter chain (SecurityConfig).
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Map<String, Integer> LIMITS = Map.of(
            "/api/auth/login", 10,
            "/api/auth/register", 5,
            "/api/auth/forgot-password", 5,
            "/api/auth/reset-password", 10,
            "/api/auth/verify-email", 20);

    private final RateLimiter limiter;
    private final SecurityProblemHandler problemHandler;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Integer limit = "POST".equals(request.getMethod()) ? LIMITS.get(request.getRequestURI()) : null;
        if (limit != null) {
            long retryAfter = limiter.tryAcquire(request.getRequestURI() + "|" + request.getRemoteAddr(), limit);
            if (retryAfter > 0) {
                problemHandler.tooManyRequests(request, response, retryAfter);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }
}
