package com.convocapro.history;

import com.convocapro.auth.AuthService;
import com.convocapro.user.AppUserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/users/{id}/history")
public class HistoryController {
    private final AppUserRepository users;
    private final AuthService auth;
    private final HistoryService history;

    public HistoryController(AppUserRepository users, AuthService auth, HistoryService history) {
        this.users = users;
        this.auth = auth;
        this.history = history;
    }

    @GetMapping("/attempts")
    public HistoryPage<HistoryService.Attempt> attempts(@PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return new HistoryPage<>(history.attempts(id, checkedPage(authorization, id, page)));
    }

    @GetMapping("/attempts/{attemptId}")
    public ResponseEntity<HistoryService.Detail> detail(@PathVariable Long id, @PathVariable Long attemptId,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        auth.requireAdmin(authorization);
        var detail = history.detail(id, attemptId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(detail);
    }

    @GetMapping("/sessions")
    public HistoryPage<HistoryService.Session> sessions(@PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        return new HistoryPage<>(history.sessions(id, checkedPage(authorization, id, page)));
    }

    private PageRequest checkedPage(String authorization, Long id, int page) {
        auth.requireAdmin(authorization);
        PageRequest request = HistoryPage.request(page);
        if (!users.existsById(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return request;
    }
}
