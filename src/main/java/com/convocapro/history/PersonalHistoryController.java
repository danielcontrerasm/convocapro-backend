package com.convocapro.history;

import com.convocapro.auth.AuthService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me/history/attempts")
public class PersonalHistoryController {
    private final AuthService auth;
    private final HistoryService history;

    public PersonalHistoryController(AuthService auth, HistoryService history) {
        this.auth = auth;
        this.history = history;
    }

    @GetMapping
    public ResponseEntity<HistoryPage<HistoryService.Attempt>> attempts(
            @RequestParam(defaultValue = "0") int page,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        Long userId = auth.currentUser(authorization).getId();
        var attempts = history.attempts(userId, HistoryPage.request(page));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new HistoryPage<>(attempts));
    }

    @GetMapping("/{attemptId}")
    public ResponseEntity<HistoryService.Detail> detail(@PathVariable Long attemptId,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        Long userId = auth.currentUser(authorization).getId();
        var detail = history.detail(userId, attemptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(detail);
    }
}
