package com.productiveanas.ledgercore.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    public static final String API_KEY_HEADER = "X-API-Key";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, LedgerProperties properties) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new ApiKeyAuthFilter(properties.security()), UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) -> writeJsonError(
                                res, HttpServletResponse.SC_UNAUTHORIZED, "UNAUTHORIZED", "Valid X-API-Key header required."))
                        .accessDeniedHandler((req, res, e) -> writeJsonError(
                                res, HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN", "Insufficient role for this ledger operation."))
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts", "/api/v1/transfers").hasRole("WRITER")
                        .requestMatchers(HttpMethod.GET, "/api/v1/accounts/**", "/api/v1/entries/**", "/api/v1/audit/**")
                        .hasAnyRole("WRITER", "AUDITOR")
                        .requestMatchers("/actuator/info", "/actuator/metrics", "/actuator/metrics/**")
                        .hasAnyRole("WRITER", "AUDITOR")
                        .anyRequest().authenticated()
                );
        return http.build();
    }

    private static void writeJsonError(HttpServletResponse res, int status, String code, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write("{\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }

    static final class ApiKeyAuthFilter extends OncePerRequestFilter {
        private final byte[] writerKeyBytes;
        private final byte[] auditorKeyBytes;

        ApiKeyAuthFilter(LedgerProperties.Security security) {
            this.writerKeyBytes = nonNullBytes(security.writerApiKey());
            this.auditorKeyBytes = nonNullBytes(security.auditorApiKey());
        }

        private static byte[] nonNullBytes(String key) {
            return key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request,
                HttpServletResponse response,
                FilterChain filterChain
        ) throws ServletException, IOException {
            String supplied = request.getHeader(API_KEY_HEADER);
            if (supplied != null && !supplied.isBlank()) {
                byte[] suppliedBytes = supplied.getBytes(StandardCharsets.UTF_8);
                if (writerKeyBytes.length > 0 && MessageDigest.isEqual(suppliedBytes, writerKeyBytes)) {
                    var auth = new UsernamePasswordAuthenticationToken(
                            "ledger-writer", null, List.of(new SimpleGrantedAuthority("ROLE_WRITER")));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                } else if (auditorKeyBytes.length > 0 && MessageDigest.isEqual(suppliedBytes, auditorKeyBytes)) {
                    var auth = new UsernamePasswordAuthenticationToken(
                            "ledger-auditor", null, List.of(new SimpleGrantedAuthority("ROLE_AUDITOR")));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            }
            filterChain.doFilter(request, response);
        }
    }
}
