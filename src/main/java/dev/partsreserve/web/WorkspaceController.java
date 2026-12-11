package dev.partsreserve.web;

import static dev.partsreserve.domain.Inventory.*;

import dev.partsreserve.inventory.InventoryService;
import dev.partsreserve.inventory.InventoryStore;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/{language:en|tr}")
public class WorkspaceController {
    private final InventoryStore store;
    private final InventoryService inventory;
    private final boolean demo;

    public WorkspaceController(InventoryStore store, InventoryService inventory, @Value("${parts.demo}") boolean demo) {
        this.store = store;
        this.inventory = inventory;
        this.demo = demo;
    }

    @ModelAttribute
    void common(@PathVariable String language, HttpServletRequest request, Authentication authentication, Model model) {
        var suffix = request.getRequestURI().substring(language.length() + 1);
        if (request.getQueryString() != null) {
            suffix += "?" + request.getQueryString();
        }
        model.addAttribute("language", language);
        model.addAttribute("switchSuffix", suffix);
        model.addAttribute("categories", CATEGORIES);
        model.addAttribute("holdMinutes", HOLD_MINUTES);
        model.addAttribute("demo", demo);
        model.addAttribute("actor", authentication == null ? null : actor(authentication));
    }

    @GetMapping("/login")
    String login(@PathVariable String language, Authentication authentication) {
        return authentication == null ? "login" : "redirect:/" + language;
    }

    @GetMapping
    String board(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String category,
                 Authentication authentication, Model model) {
        var search = q.strip();
        if (search.length() > 80) {
            search = search.substring(0, 80);
        }
        var filter = CATEGORIES.contains(category) ? category : "";
        model.addAttribute("q", search);
        model.addAttribute("category", filter);
        model.addAttribute("parts", store.parts(filter.isEmpty() ? null : filter, search));
        model.addAttribute("metrics", store.metrics());
        model.addAttribute("recent", store.reservations(actor(authentication).scope(), null, 3));
        return "board";
    }

    @GetMapping("/parts/{id}")
    String part(@PathVariable long id, Model model) {
        model.addAttribute("part", store.part(id, false).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("history", store.history(id));
        model.addAttribute("requestId", UUID.randomUUID().toString());
        return "part";
    }

    @PostMapping("/parts/{id}/reserve")
    String reserve(@PathVariable String language, @PathVariable long id, @RequestParam String requestId,
                   @RequestParam String job, @RequestParam String quantity, @RequestParam String duration,
                   Authentication authentication, RedirectAttributes flash) {
        Outcome outcome;
        try {
            outcome = inventory.reserve(id, Request.parse(requestId, job, quantity, duration), actor(authentication));
        } catch (IllegalArgumentException invalid) {
            outcome = Outcome.INVALID;
        }
        var target = outcome == Outcome.RESERVED ? "/reservations" : "/parts/" + id;
        return finish(language, target, outcome, flash);
    }

    @GetMapping("/reservations")
    String reservations(@RequestParam(defaultValue = "") String state, Authentication authentication, Model model) {
        var filter = readState(state);
        model.addAttribute("states", State.values());
        model.addAttribute("selectedState", filter == null ? "" : filter.name());
        model.addAttribute("reservations", store.reservations(actor(authentication).scope(), filter, 100));
        return "reservations";
    }

    @PostMapping("/reservations/{id}/release")
    String release(@PathVariable String language, @PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        return finish(language, "/reservations", inventory.resolve(id, State.RELEASED, actor(authentication)), flash);
    }

    @PostMapping("/reservations/{id}/issue")
    String issue(@PathVariable String language, @PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        return finish(language, "/reservations", inventory.resolve(id, State.ISSUED, actor(authentication)), flash);
    }

    @PostMapping("/parts/{id}/restock")
    String restock(@PathVariable String language, @PathVariable long id, @RequestParam String count,
                   Authentication authentication, RedirectAttributes flash) {
        Outcome outcome;
        try {
            outcome = inventory.restock(id, Integer.parseInt(count), actor(authentication));
        } catch (NumberFormatException invalid) {
            outcome = Outcome.INVALID;
        }
        return finish(language, "/parts/" + id, outcome, flash);
    }

    @GetMapping("/catalog/new")
    String newCatalogPart() {
        return "new-part";
    }

    @PostMapping("/catalog")
    String createCatalogPart(@PathVariable String language, @RequestParam Map<String, String> fields,
                             Authentication authentication, RedirectAttributes flash) {
        Outcome outcome;
        try {
            outcome = inventory.addPart(fields.getOrDefault("sku", ""), fields.getOrDefault("english", ""),
                    fields.getOrDefault("turkish", ""), fields.getOrDefault("category", ""), fields.getOrDefault("bin", ""),
                    Integer.parseInt(fields.getOrDefault("reorderLevel", "")), Integer.parseInt(fields.getOrDefault("initialStock", "")),
                    actor(authentication));
        } catch (NumberFormatException invalid) {
            outcome = Outcome.INVALID;
        }
        if (outcome == Outcome.RESTOCKED) {
            flash.addFlashAttribute("notice", "catalog.created");
            return "redirect:/" + language;
        }
        fields.remove("_csrf");
        flash.addFlashAttribute("draft", fields);
        return finish(language, "/catalog/new", outcome, flash);
    }

    private static String finish(String language, String path, Outcome outcome, RedirectAttributes flash) {
        switch (outcome) {
            case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case RESERVED, RELEASED, ISSUED, RESTOCKED -> flash.addFlashAttribute("notice", "outcome." + outcome.name());
            default -> flash.addFlashAttribute("problem", "outcome." + outcome.name());
        }
        return "redirect:/" + language + path;
    }

    private static State readState(String value) {
        try {
            return State.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static Actor actor(Authentication authentication) {
        boolean stockroom = authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_STOCKROOM"));
        return new Actor(authentication.getName(), stockroom);
    }
}
