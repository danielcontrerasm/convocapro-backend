package com.convocapro.user;

import com.convocapro.auth.AuthService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/users")
public class UserController {
    private final AppUserRepository users;
    private final AuthService auth;
    private final UserAccessService access;

    public UserController(AppUserRepository users, AuthService auth, UserAccessService access) {
        this.users = users;
        this.auth = auth;
        this.access = access;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@RequestBody JsonNode body,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return toMap(access.create(authorization, body));
    }

    @GetMapping
    public List<Map<String, Object>> all(
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        auth.requireAdmin(authorization);
        return users.findAll().stream().map(this::toMap).toList();
    }

    @GetMapping("/{id}")
    public Map<String, Object> one(@PathVariable Long id,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        auth.requireProfileAccess(authorization, id);
        return toMap(users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        List<AppUser> all = users.findAll();
        int totalAccesses = all.stream().mapToInt(u -> u.getTotalAccesses() == null ? 0 : u.getTotalAccesses()).sum();

        return Map.of(
                "totalUsers", all.size(),
                "activeUsers", all.stream().filter(u -> Boolean.TRUE.equals(u.getActive())).count(),
                "totalAccesses", totalAccesses
        );
    }

    @PutMapping("/{id}/access")
    public Map<String, Object> updateAccess(@PathVariable Long id, @RequestBody JsonNode body,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return toMap(access.changeAccess(authorization, id, body));
    }

    @PutMapping("/{id}/details")
    public Map<String, Object> updateDetails(@PathVariable Long id, @RequestBody JsonNode body,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return toMap(access.changeDetails(authorization, id, body));
    }

    @PutMapping("/{id}/password")
    public Map<String, Object> updatePassword(@PathVariable Long id, @RequestBody JsonNode body,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return toMap(access.changePassword(authorization, id, body));
    }

    @PutMapping("/{id}/status")
    public Map<String, Object> updateStatus(@PathVariable Long id, @RequestBody JsonNode body,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return toMap(access.changeStatus(authorization, id, body));
    }

    @PutMapping("/{id}/retries")
    public Map<String, Object> updateRetries(@PathVariable Long id, @RequestBody JsonNode body,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return toMap(access.changeRetries(authorization, id, body));
    }

    private Map<String, Object> toMap(AppUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("accountRevision", u.getAccountRevision());
        m.put("fullName", u.getFullName());
        m.put("username", u.getUsername());
        m.put("email", u.getEmail());
        m.put("phone", u.getPhone());
        m.put("role", u.getRole());
        m.put("profile", u.getProfile());
        m.put("plan", u.getPlan());
        m.put("retryLimit", UserAccessService.limit(u));
        m.put("retriesUsed", UserAccessService.used(u));
        m.put("totalAccesses", u.getTotalAccesses());
        m.put("active", u.getActive());
        m.put("hasActiveSession", hasActiveSession(u));
        m.put("activeSessionExpiresAt", u.getActiveSessionExpiresAt());
        return m;
    }

    private boolean hasActiveSession(AppUser u) {
        return u.getActiveSessionId() != null
                && u.getActiveSessionExpiresAt() != null
                && u.getActiveSessionExpiresAt().isAfter(LocalDateTime.now());
    }
}
