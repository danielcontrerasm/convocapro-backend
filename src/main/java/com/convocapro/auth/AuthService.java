package com.convocapro.auth;

import com.convocapro.history.HistoryService;
import com.convocapro.user.*;
import io.jsonwebtoken.JwtException;
import jakarta.transaction.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Service
public class AuthService {
    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final HistoryService history;

    public AuthService(AppUserRepository users, PasswordEncoder encoder, JwtService jwt, HistoryService history) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.history = history;
    }

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        if (req.profile() == ProfileType.FULL) {
            throw new IllegalArgumentException("Este perfil no está disponible para el registro.");
        }
        if (users.existsByUsernameIgnoreCase(req.username())) {
            throw new IllegalStateException("El nombre de usuario ya está en uso.");
        }
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw new IllegalStateException("El correo ya está en uso.");
        }

        AppUser user = new AppUser();
        user.setPlan(Plan.GRATIS);
        user.setRole(UserRole.STUDENT);
        user.setFullName(req.fullName());
        user.setUsername(req.username());
        user.setEmail(req.email());
        user.setPhone(req.phone());
        user.setPasswordHash(encoder.encode(req.password()));
        user.setProfile(req.profile() == null ? ProfileType.DEMO : req.profile());
        return startSession(user);
    }

    @Transactional
    public AuthResponse login(LoginRequest req) {
        AppUser user = users.findByUsernameForUpdate(req.username())
                .orElseThrow(() -> new IllegalArgumentException("Invalid credentials"));

        if (!encoder.matches(req.password(), user.getPasswordHash()) || !Boolean.TRUE.equals(user.getActive())) {
            throw new IllegalArgumentException("Invalid credentials");
        }

        if (hasActiveSession(user)) {
            throw new IllegalStateException("El usuario ya tiene una sesion activa");
        }

        user.setTotalAccesses((user.getTotalAccesses() == null ? 0 : user.getTotalAccesses()) + 1);
        return startSession(user);
    }

    @Transactional
    public void logout(String authorizationHeader) {
        String token = bearerToken(authorizationHeader);
        JwtService.TokenDetails details;

        try {
            details = jwt.parse(token);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid token");
        }

        AppUser user = users.findByUsernameForUpdate(details.username())
                .orElseThrow(() -> new IllegalArgumentException("Invalid token"));

        if (details.sessionId() != null && details.sessionId().equals(user.getActiveSessionId())) {
            history.closeSession(user.getId(), HistoryService.EndReason.LOGOUT);
            user.setActiveSessionId(null);
            user.setActiveSessionExpiresAt(null);
            users.save(user);
        }
    }

    public AppUser currentUser(String authorization) {
        return requireSession(authorization, false);
    }

    public AppUser currentUserForUpdate(String authorization) {
        return requireSession(authorization, true);
    }

    public AppUser requireAdmin(String authorization) {
        AppUser caller = requireSession(authorization, false);
        if (caller.getRole() != UserRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    public void requireProfileAccess(String authorization, Long userId) {
        AppUser caller = requireSession(authorization, false);
        if (!caller.getId().equals(userId) && caller.getRole() != UserRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    public AppUser requireExamOwner(String authorization, Long userId, boolean forUpdate) {
        AppUser caller = requireSession(authorization, forUpdate);
        if (!caller.getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    private AppUser requireSession(String authorization, boolean forUpdate) {
        JwtService.TokenDetails details;
        try {
            details = jwt.parse(bearerToken(authorization));
        } catch (JwtException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (details.username() == null || details.sessionId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var user = forUpdate ? users.findByUsernameForUpdate(details.username())
                             : users.findByUsername(details.username());
        return user.filter(u -> Boolean.TRUE.equals(u.getActive()))
                .filter(this::hasActiveSession)
                .filter(u -> details.sessionId().equals(u.getActiveSessionId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private AuthResponse response(AppUser user) {
        return new AuthResponse(
                jwt.token(user.getUsername(), user.getActiveSessionId()),
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getProfile(),
                user.getPlan(),
                user.getRole(),
                user.getRetryLimit(),
                user.getRetriesUsed(),
                user.getTotalAccesses()
        );
    }

    private AuthResponse startSession(AppUser user) {
        user.setActiveSessionId(UUID.randomUUID().toString());
        user.setActiveSessionExpiresAt(jwt.expirationDate());
        user = users.save(user);
        history.openSession(user.getId(), user.getActiveSessionExpiresAt().atZone(ZoneId.systemDefault()).toInstant());
        return response(user);
    }

    private boolean hasActiveSession(AppUser user) {
        return user.getActiveSessionId() != null
                && user.getActiveSessionExpiresAt() != null
                && user.getActiveSessionExpiresAt().isAfter(LocalDateTime.now());
    }

    private String bearerToken(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw new IllegalArgumentException("Authorization header must use Bearer token");
        }
        return authorizationHeader.substring("Bearer ".length()).trim();
    }
}
