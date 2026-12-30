package com.convocapro.history;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "user_sessions")
class UserSession {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(nullable = false)
    Long userId;
    // La sesión puede ser anterior a la instalación del historial.
    Instant startedAt;
    @Column(nullable = false)
    Instant expiresAt;
    Instant endedAt;
    @Column(length = 32)
    String endReason;

    protected UserSession() {}

    UserSession(Long userId, Instant startedAt, Instant expiresAt) {
        this.userId = userId;
        this.startedAt = startedAt;
        this.expiresAt = expiresAt;
    }
}
