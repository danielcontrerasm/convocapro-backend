package com.convocapro.exam;

import com.convocapro.user.AppUser;
import com.convocapro.user.Plan;
import com.convocapro.user.ProfileType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;

final class BankAccess {
    private static final List<ProfileType> PROFILES = List.of(
            ProfileType.PROFESIONAL, ProfileType.TECNICO, ProfileType.ASISTENCIAL);

    private BankAccess() {}

    // El perfil de una pregunta individual no determina el banco. Por ejemplo,
    // TERRITORIAL_12 general contiene preguntas de los tres perfiles.
    static ProfileType profileOf(String examType) {
        if (examType == null) return null;
        List<String> parts = Arrays.asList(examType.split("_"));
        return PROFILES.stream().filter(p -> parts.contains(p.name())).findFirst().orElse(null);
    }

    static void requireBank(AppUser user, String type) {
        // La demo siempre se califica sin userId y no consume intentos.
        if ("DEMO".equals(type) || user.getPlan() == Plan.GRATIS) deny();
        if (user.getPlan() == Plan.PRO) {
            ProfileType required = profileOf(type);
            if (required != null && required != user.getProfile()) deny();
        }
        // PREMIUM y las cuentas heredadas sin plan conservan todos los bancos.
    }

    static int requireAttempt(AppUser user) {
        if (user.getPlan() == Plan.GRATIS) deny();
        int used = user.getRetriesUsed() == null ? 0 : user.getRetriesUsed();
        int limit = user.getRetryLimit() == null ? 3 : user.getRetryLimit();
        if (used >= limit) throw new IllegalArgumentException("Retry limit reached");
        return used;
    }

    private static void deny() {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
