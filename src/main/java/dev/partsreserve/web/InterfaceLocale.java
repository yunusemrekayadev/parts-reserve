package dev.partsreserve.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AbstractLocaleResolver;

@Configuration
public class InterfaceLocale {
    @Bean
    LocaleResolver localeResolver() {
        return new AbstractLocaleResolver() {
            @Override
            public Locale resolveLocale(HttpServletRequest request) {
                var original = request.getAttribute("jakarta.servlet.error.request_uri");
                var path = original instanceof String previous ? previous : request.getRequestURI();
                return Locale.forLanguageTag(WorkspaceSecurity.requestLanguage(path));
            }

            @Override
            public void setLocale(HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, Locale locale) {
                throw new UnsupportedOperationException("The URL determines the locale.");
            }
        };
    }

    public static String timestamp(Instant instant, String language) {
        return DateTimeFormatter.ofPattern("dd MMM · HH:mm", Locale.forLanguageTag(language))
                .withZone(ZoneId.of("Europe/Istanbul")).format(instant);
    }
}
