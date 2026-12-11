package dev.partsreserve.web;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class WorkspaceSecurity {
    private static final Set<String> LANGUAGES = Set.of("en", "tr");

    @Bean
    SecurityFilterChain workspace(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers("/", "/en/login", "/tr/login", "/auth/sign-in", "/assets/**", "/healthz", "/error").permitAll()
                        .requestMatchers("/*/catalog/new", "/*/catalog", "/*/parts/*/restock", "/*/reservations/*/issue").hasRole("STOCKROOM")
                        .anyRequest().authenticated())
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form
                        .loginProcessingUrl("/auth/sign-in")
                        .loginPage("/en/login")
                        .successHandler((request, response, authentication) ->
                                response.sendRedirect("/" + language(request.getParameter("language"))))
                        .failureHandler((request, response, exception) ->
                                response.sendRedirect("/" + language(request.getParameter("language")) + "/login?error")))
                .logout(logout -> logout.logoutUrl("/auth/sign-out")
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.sendRedirect("/" + language(request.getParameter("language")) + "/login")))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                response.sendRedirect("/" + requestLanguage(request.getRequestURI()) + "/login")))
                .build();
    }

    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    InMemoryUserDetailsManager users(BCryptPasswordEncoder encoder,
                                    @Value("${parts.planner-password}") String plannerPassword,
                                    @Value("${parts.stockroom-password}") String stockroomPassword) {
        if (!validPassword(plannerPassword) || !validPassword(stockroomPassword) || plannerPassword.equals(stockroomPassword)) {
            throw new IllegalStateException("Set distinct planner and stockroom passwords, each 14–72 UTF-8 bytes.");
        }
        return new InMemoryUserDetailsManager(
                User.withUsername("planner").password(encoder.encode(plannerPassword)).roles("PLANNER").build(),
                User.withUsername("stockroom").password(encoder.encode(stockroomPassword)).roles("STOCKROOM").build());
    }

    static String requestLanguage(String path) {
        return path.equals("/tr") || path.startsWith("/tr/") ? "tr" : "en";
    }

    static String language(String candidate) {
        return candidate != null && LANGUAGES.contains(candidate) ? candidate : "en";
    }

    private static boolean validPassword(String password) {
        int length = password.getBytes(StandardCharsets.UTF_8).length;
        return length >= 14 && length <= 72;
    }
}
