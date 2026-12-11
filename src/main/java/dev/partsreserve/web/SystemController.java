package dev.partsreserve.web;

import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class SystemController {
    private final JdbcClient database;

    public SystemController(JdbcClient database) {
        this.database = database;
    }

    @GetMapping("/")
    String home() {
        return "redirect:/tr";
    }

    @GetMapping("/healthz")
    ResponseEntity<Map<String, String>> health() {
        try {
            database.sql("SELECT id FROM parts LIMIT 1").query(Long.class).list();
            return ResponseEntity.ok(Map.of("status", "ok"));
        } catch (DataAccessException unavailable) {
            return ResponseEntity.status(503).body(Map.of("status", "unavailable"));
        }
    }
}
