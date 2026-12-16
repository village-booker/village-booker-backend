package com.villagebooker.config;

import com.villagebooker.repo.user.UserRepo;
import com.villagebooker.security.JwtAuthFilter;
import com.villagebooker.security.JwtService;
import com.villagebooker.security.RateLimitFilter;
import com.villagebooker.security.RateLimiter;
import com.villagebooker.security.SecurityProblemHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtService jwtService,
                                                   UserRepo userRepo,
                                                   SecurityProblemHandler problemHandler,
                                                   Clock clock,
                                                   @Value("${app.rate-limit.enabled:true}") boolean rateLimitEnabled)
            throws Exception {
        http
                // stateless JWT API: no session, no cookies, so no CSRF, form login or basic auth
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login",
                                "/api/auth/forgot-password", "/api/auth/reset-password", "/api/auth/verify-email").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/features", "/api/listings", "/api/listings/*",
                                "/api/listings/*/availability", "/api/listings/*/reviews").permitAll()
                        .requestMatchers("/error").permitAll()
                        // fine-grained checks (roles, ownership) are done with @PreAuthorize and in services
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problemHandler)
                        .accessDeniedHandler(problemHandler))
                .addFilterBefore(new JwtAuthFilter(jwtService, userRepo, problemHandler), UsernamePasswordAuthenticationFilter.class);
        if (rateLimitEnabled) {
            http.addFilterBefore(new RateLimitFilter(new RateLimiter(clock, Duration.ofMinutes(1)), problemHandler),
                    JwtAuthFilter.class);
        }

        return http.build();
    }

    // OWNER (host) can do everything a USER can; ADMIN can do everything a USER can, but is not a host
    @Bean
    public static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("""
                ROLE_OWNER > ROLE_USER
                ROLE_ADMIN > ROLE_USER
                """);
    }

    // the cost is stored in each hash, so changing it keeps the old hashes valid; tests lower it (each hash ~100 ms at 10)
    @Bean
    public PasswordEncoder passwordEncoder(@Value("${app.security.bcrypt-strength:10}") int strength) {
        return new BCryptPasswordEncoder(strength);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins}") List<String> allowedOrigins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
