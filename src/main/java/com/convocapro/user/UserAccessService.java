package com.convocapro.user;

import com.convocapro.auth.AuthService;
import com.convocapro.history.HistoryService;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Objects;

@Service
@Transactional
public class UserAccessService {
    private final AppUserRepository users;
    private final AuthService auth;
    private final PasswordEncoder encoder;
    private final EntityManager entities;
    private final Validator validator;
    private final HistoryService history;

    public UserAccessService(AppUserRepository users, AuthService auth, PasswordEncoder encoder,
                             EntityManager entities, Validator validator, HistoryService history) {
        this.users = users;
        this.auth = auth;
        this.encoder = encoder;
        this.entities = entities;
        this.validator = validator;
        this.history = history;
    }

    private record Mail(@Email String address) {}
    private record Details(String fullName, String username, String email, String phone) {
        void applyTo(AppUser user) {
            user.setFullName(fullName);
            user.setUsername(username);
            user.setEmail(email);
            user.setPhone(phone);
        }
    }

    private Details details(UserInput input) {
        String email = input.text("email", "correo");
        if (!validator.validate(new Mail(email)).isEmpty()) {
            throw new IllegalArgumentException("Escribe un correo electrónico válido.");
        }
        return new Details(input.text("fullName", "nombre"), input.text("username", "usuario"), email, input.phone());
    }

    private void checkUnique(Details details, AppUser user) {
        if (!details.username().equalsIgnoreCase(user.getUsername()) && users.existsByUsernameIgnoreCase(details.username())) {
            throw new IllegalStateException("El nombre de usuario ya está en uso.");
        }
        if (!details.email().equalsIgnoreCase(user.getEmail()) && users.existsByEmailIgnoreCase(details.email())) {
            throw new IllegalStateException("El correo ya está en uso.");
        }
    }

    public AppUser create(String authorization, JsonNode body) {
        auth.requireAdmin(authorization);
        UserInput input = new UserInput(body, "fullName", "username", "email", "phone",
                "password", "profile", "plan", "retryLimit");
        Details details = details(input);
        Plan plan = input.selection("plan", Plan.class);
        ProfileType profile = input.selection("profile", ProfileType.class);
        if (plan == null) throw new IllegalArgumentException("Selecciona un plan.");
        requireStudentProfile(profile);
        String password = input.password();
        AppUser user = new AppUser();
        checkUnique(details, user);
        details.applyTo(user);
        user.setRole(UserRole.STUDENT);
        user.setProfile(profile);
        user.setPlan(plan);
        user.setRetryLimit(input.count("retryLimit"));
        user.setPasswordHash(encoder.encode(password));
        // Esta alta no debe generar una sesión a nombre del estudiante.
        return users.saveAndFlush(user);
    }

    public AppUser changeDetails(String authorization, Long id, JsonNode body) {
        AppUser user = editableAccount(authorization, id, body);
        UserInput input = new UserInput(body, "fullName", "username", "email", "phone", "currentPassword", "expectedRevision");
        checkRevision(user, input);
        if (!body.has("phone")) throw new IllegalArgumentException("Incluye el teléfono o déjalo en blanco.");
        Details details = details(input);
        boolean renamed = !details.username().equals(user.getUsername());
        if (!renamed && details.fullName().equals(user.getFullName()) && details.email().equals(user.getEmail())
                && Objects.equals(details.phone(), user.getPhone())) {
            return user;
        }
        if (renamed) verifyOwnPassword(user, body);
        checkUnique(details, user);
        details.applyTo(user);
        if (renamed) history.closeSession(user.getId(), HistoryService.EndReason.USERNAME_CHANGED);
        user.recordAccountChange(renamed);
        // El índice único también protege dos ediciones concurrentes de cuentas distintas.
        users.flush();
        return user;
    }

    public AppUser changePassword(String authorization, Long id, JsonNode body) {
        AppUser user = editableAccount(authorization, id, body);
        UserInput input = new UserInput(body, "password", "currentPassword", "expectedRevision");
        checkRevision(user, input);
        verifyOwnPassword(user, body);
        String password = input.password();
        if (encoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException("Elige una contraseña distinta de la actual.");
        }
        user.setPasswordHash(encoder.encode(password));
        history.closeSession(user.getId(), HistoryService.EndReason.PASSWORD_CHANGED);
        user.recordAccountChange(true);
        return user;
    }

    public AppUser changeStatus(String authorization, Long id, JsonNode body) {
        AppUser user = editableAccount(authorization, id, body);
        UserInput input = new UserInput(body, "active", "expectedRevision");
        boolean active = input.active();
        if (!active && user.getRole() == UserRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        checkRevision(user, input);
        if (!Objects.equals(active, user.getActive())) {
            user.setActive(active);
            if (!active) history.closeSession(user.getId(), HistoryService.EndReason.DEACTIVATED);
            user.recordAccountChange(true);
        }
        return user;
    }

    private AppUser editableAccount(String authorization, Long id, JsonNode body) {
        AppUser caller = auth.requireAdmin(authorization);
        AppUser user = lock(id);
        if (caller.getId().equals(id)) {
            // La sesión propia pudo cerrarse mientras se esperaba el bloqueo.
            auth.requireAdmin(authorization);
        } else {
            if (user.getRole() == UserRole.ADMIN) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if (body.has("currentPassword")) {
                throw new IllegalArgumentException("La contraseña actual solo corresponde a tu propia cuenta.");
            }
        }
        return user;
    }

    private static void checkRevision(AppUser user, UserInput input) {
        if (user.getAccountRevision() != input.expectedRevision()) {
            throw new IllegalStateException("La cuenta cambió. Actualiza la lista antes de guardar.");
        }
    }

    private void verifyOwnPassword(AppUser user, JsonNode body) {
        if (user.getRole() != UserRole.ADMIN) return;
        String current = body.path("currentPassword").textValue();
        if (current == null || !encoder.matches(current, user.getPasswordHash())) {
            throw new IllegalArgumentException("Verifica tu contraseña actual.");
        }
    }

    public AppUser changeAccess(String authorization, Long id, JsonNode body) {
        AppUser user = editableAccount(authorization, id, body);
        UserInput input = new UserInput(body, "plan", "profile", "retryLimit", "retriesUsed", "expected");
        UserInput expected = new UserInput(body.path("expected"), "plan", "profile", "retryLimit", "retriesUsed");
        if (expected.selection("plan", Plan.class) != user.getPlan() ||
                expected.selection("profile", ProfileType.class) != user.getProfile() ||
                expected.count("retryLimit") != limit(user) || expected.count("retriesUsed") != used(user)) {
            throw new IllegalStateException("El acceso o los intentos cambiaron. Actualiza la lista antes de guardar.");
        }
        Plan plan = input.selection("plan", Plan.class);
        ProfileType profile = input.selection("profile", ProfileType.class);
        if (user.getRole() == UserRole.ADMIN) {
            if (profile != user.getProfile() || plan != user.getPlan()) {
                throw new IllegalArgumentException("En una cuenta de administrador solo se pueden editar los intentos.");
            }
        } else {
            if (plan == null && user.getPlan() != null) throw new IllegalArgumentException("Selecciona un plan.");
            // Un alta pública sin perfil tiene GRATIS y DEMO. El administrador
            // puede ajustar sus contadores sin asignarle todavía un cargo.
            boolean keepProfile = profile == user.getProfile() && plan == user.getPlan()
                    && (plan == null || (plan == Plan.GRATIS && profile == ProfileType.DEMO));
            if (!keepProfile) requireStudentProfile(profile);
        }
        setCounts(user, input.count("retryLimit"), input.count("retriesUsed"));
        user.setPlan(plan);
        user.setProfile(profile);
        return user;
    }

    // La interfaz anterior solo envía el campo que desea modificar.
    public AppUser changeRetries(String authorization, Long id, JsonNode body) {
        AppUser user = editableAccount(authorization, id, body);
        UserInput input = new UserInput(body, "retryLimit", "retriesUsed");
        if (body.isEmpty()) throw new IllegalArgumentException("Indica los intentos que deseas modificar.");
        setCounts(user, body.has("retryLimit") ? input.count("retryLimit") : limit(user),
                body.has("retriesUsed") ? input.count("retriesUsed") : used(user));
        return user;
    }

    private AppUser lock(Long id) {
        AppUser user = users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        // Si el administrador se edita a sí mismo, su fila ya podría estar en la caché
        // de la transacción. Recargar bajo el mismo bloqueo que utiliza la calificación.
        entities.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        return user;
    }

    private static void requireStudentProfile(ProfileType profile) {
        if (profile == null || profile == ProfileType.FULL || profile == ProfileType.DEMO) {
            throw new IllegalArgumentException("Selecciona un perfil profesional, técnico o asistencial.");
        }
    }

    private static void setCounts(AppUser user, int limit, int used) {
        if (used > limit) throw new IllegalArgumentException("Los intentos usados no pueden superar el límite.");
        user.setRetryLimit(limit);
        user.setRetriesUsed(used);
    }

    static int limit(AppUser user) { return user.getRetryLimit() == null ? 3 : user.getRetryLimit(); }
    static int used(AppUser user) { return user.getRetriesUsed() == null ? 0 : user.getRetriesUsed(); }
}
