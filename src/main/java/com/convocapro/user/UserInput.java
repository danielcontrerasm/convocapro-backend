package com.convocapro.user;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.Set;

// No aceptar las conversiones implícitas de Jackson de decimales a enteros
// ni de números a posiciones de un enum.
final class UserInput {
    private final JsonNode body;

    UserInput(JsonNode body, String... fields) {
        if (!body.isObject()) throw new IllegalArgumentException("Faltan datos de la cuenta.");
        Set<String> allowed = Set.of(fields);
        body.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw new IllegalArgumentException("La solicitud incluye campos no permitidos.");
        });
        this.body = body;
    }

    String text(String field, String label) {
        String value = body.path(field).textValue();
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Completa el campo " + label + ".");
        value = value.strip();
        if (value.length() > 255 || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Revisa el campo " + label + ". Admite hasta 255 caracteres.");
        }
        return value;
    }

    String phone() {
        JsonNode value = body.path("phone");
        if (!body.hasNonNull("phone") || (value.isTextual() && value.textValue().isBlank())) return null;
        return text("phone", "teléfono");
    }

    String password() {
        String value = body.path("password").textValue();
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) < 8 ||
                value.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("La contraseña debe tener al menos 8 caracteres y como máximo 72 bytes.");
        }
        return value;
    }

    long expectedRevision() {
        JsonNode value = body.path("expectedRevision");
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw new IllegalArgumentException("Indica una revisión válida de la cuenta.");
        }
        return value.longValue();
    }

    boolean active() {
        JsonNode value = body.path("active");
        if (!value.isBoolean()) throw new IllegalArgumentException("Indica si la cuenta debe quedar activa.");
        return value.booleanValue();
    }

    int count(String field) {
        JsonNode value = body.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw new IllegalArgumentException("Los intentos deben ser números enteros entre 0 y 2147483647.");
        }
        return value.intValue();
    }

    <T extends Enum<T>> T selection(String field, Class<T> type) {
        JsonNode value = body.path(field);
        if (value.isNull()) return null;
        for (T choice : type.getEnumConstants()) {
            if (choice.name().equals(value.textValue())) return choice;
        }
        throw new IllegalArgumentException("Revisa el plan y el perfil seleccionados.");
    }
}
