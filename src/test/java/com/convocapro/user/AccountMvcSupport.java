package com.convocapro.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:user_access;MODE=PostgreSQL",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=true",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
        "app.jwt.expiration-minutes=30"
})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
abstract class AccountMvcSupport {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired AppUserRepository users;
    @Autowired ObjectMapper mapper;
    @Autowired PasswordEncoder encoder;
    final String password = UUID.randomUUID().toString();
    String authorization;
    Long adminId;

    @DynamicPropertySource
    static void disposableSecret(DynamicPropertyRegistry registry) {
        String key = UUID.randomUUID().toString() + UUID.randomUUID();
        registry.add("app.jwt.secret", () -> key);
    }

    @BeforeEach
    void setup() throws Exception {
        db.update("delete from exam_attempt_details");
        db.update("delete from exam_attempts");
        db.update("delete from user_sessions");
        users.deleteAll();
        AppUser admin = new AppUser();
        admin.setFullName("Prueba");
        admin.setUsername("admin1");
        admin.setEmail("admin1@example.invalid");
        admin.setPasswordHash(encoder.encode(password));
        admin.setProfile(ProfileType.FULL);
        admin.setRole(UserRole.ADMIN);
        adminId = users.saveAndFlush(admin).getId();
        authorization = login("admin1");
    }

    ObjectNode request(MockHttpServletRequestBuilder builder, String token, ObjectNode data, int status) throws Exception {
        if (token != null) builder.header("Authorization", token);
        if (data != null) builder.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(data));
        var response = mvc.perform(builder).andReturn().getResponse();
        assertEquals(status, response.getStatus());
        String raw = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(raw.contains(password) || raw.contains("passwordHash") || raw.contains("activeSessionId"));
        if (data != null && data.path("password").isTextual()) assertFalse(raw.contains(data.get("password").textValue()));
        return raw.isBlank() || raw.startsWith("[") ? mapper.createObjectNode() : (ObjectNode) mapper.readTree(raw);
    }

    String login(String name) throws Exception {
        var body = mapper.createObjectNode().put("username", name).put("password", password);
        return "Bearer " + request(post("/api/auth/login"), null, body, 200).get("token").asText();
    }

    ObjectNode student() {
        return mapper.createObjectNode().put("username","Alumno").put("password", password)
                .put("fullName","  Estudiante QA  ").put("email","alumno@example.invalid")
                .put("profile","TECNICO").put("plan","PRO").put("retryLimit",3);
    }

    ObjectNode access() {
        var body = mapper.createObjectNode().put("profile","TECNICO").put("plan","PRO")
                .put("retryLimit",3).put("retriesUsed",0);
        body.set("expected", body.deepCopy());
        return body;
    }

    String addStudent() throws Exception {
        var created = request(post("/api/users"), authorization, student(), 201);
        assertEquals(0, created.get("accountRevision").longValue());
        return "/api/users/" + created.get("id").longValue();
    }

    ObjectNode details(long revision) {
        return mapper.createObjectNode().put("fullName","  Estudiante QA  ").put("username"," Alumno ")
                .put("email","alumno@example.invalid").putNull("phone").put("expectedRevision",revision);
    }

    ObjectNode status(long revision, boolean active) {
        return mapper.createObjectNode().put("active",active).put("expectedRevision",revision);
    }

    ObjectNode newPassword(long revision) {
        return mapper.createObjectNode().put("password", UUID.randomUUID().toString()).put("expectedRevision",revision);
    }
}
