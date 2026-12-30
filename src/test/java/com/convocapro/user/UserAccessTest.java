package com.convocapro.user;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class UserAccessTest extends AccountMvcSupport {
    @Test
    void profileChangesPreserveAccessAndSessionUntilRename() throws Exception {
        String account = addStudent();
        String studentSession = login("Alumno");
        var original = request(put(account+"/access"), authorization, access().put("retriesUsed",2),200);
        assertEquals(0, original.get("accountRevision").longValue());
        String url = account + "/details";
        var unchanged = request(put(url), authorization, details(0),200);
        assertEquals(0, unchanged.get("accountRevision").longValue());
        request(put(url), authorization, details(0).put("username"," ADMIN1 "),409);
        request(put(url), authorization, details(0).put("email"," ADMIN1@EXAMPLE.INVALID "),409);
        var edit = details(0).put("fullName","  Nuevo nombre ").put("email"," correo@example.invalid ").put("phone"," 123 ");
        var updated = request(put(url), authorization, edit,200);
        assertEquals(1, updated.get("accountRevision").longValue());
        assertEquals("Nuevo nombre", updated.get("fullName").textValue());
        assertEquals("correo@example.invalid", updated.get("email").textValue());
        assertEquals("123", updated.get("phone").textValue());
        assertTrue(request(get(account), studentSession, null,200).get("hasActiveSession").booleanValue());
        request(put(url), authorization, edit,409);
        request(put(account+"/status"), authorization, status(0,false),409);
        request(put(account+"/password"), authorization, newPassword(0),409);
        var renamed = request(put(url), authorization, details(1).put("username","Nuevo"),200);
        assertEquals(2, renamed.get("accountRevision").longValue());
        assertFalse(renamed.get("hasActiveSession").booleanValue());
        assertTrue(renamed.get("activeSessionExpiresAt").isNull());
        for (String field : List.of("role","plan","profile","retryLimit","retriesUsed","totalAccesses","active")) {
            assertEquals(original.get(field),renamed.get(field));
        }
        request(get(account),studentSession,null,401);
        request(get(account),login("Nuevo"),null,200);
        request(get("/api/users"),authorization,null,200);
    }

    @Test
    void adminCanResetPasswordWithoutKnowingStudentPassword() throws Exception {
        String account = addStudent();
        String studentSession = login("Alumno");
        String url = account+"/password";
        request(put(url), authorization, newPassword(0).put("password",password),400);
        request(put(url), authorization, newPassword(0).put("password","breve"),400);
        request(put(url), authorization, newPassword(0).put("password","á".repeat(37)),400);
        request(get(account),studentSession,null,200);
        var edit = newPassword(0);
        var updated = request(put(url), authorization, edit,200);
        assertEquals(1, updated.get("accountRevision").longValue());
        assertTrue(updated.get("activeSessionExpiresAt").isNull());
        request(put(url),authorization,edit,409);
        request(get(account),studentSession,null,401);
        var login = mapper.createObjectNode().put("username","Alumno").put("password",password);
        request(post("/api/auth/login"),null,login,400);
        request(post("/api/auth/login"),null,login.put("password",edit.get("password").textValue()),200);
        request(get("/api/users"),authorization,null,200);
    }

    @Test
    void statusChangesInvalidateOldSessionsAndDoNotResurrectThem() throws Exception {
        String account = addStudent();
        String studentSession = login("Alumno");
        String url = account+"/status";
        var unchanged = request(put(url),authorization,status(0,true),200);
        assertEquals(0,unchanged.get("accountRevision").longValue());
        assertTrue(unchanged.get("hasActiveSession").booleanValue());
        var disabled = request(put(url),authorization,status(0,false),200);
        assertEquals(1,disabled.get("accountRevision").longValue());
        assertFalse(disabled.get("active").booleanValue());
        assertTrue(disabled.get("activeSessionExpiresAt").isNull());
        request(get(account),studentSession,null,401);
        request(post("/api/auth/login"), null, mapper.createObjectNode().put("username","Alumno").put("password",password),400);
        var enabled = request(put(url),authorization,status(1,true),200);
        assertEquals(2,enabled.get("accountRevision").longValue());
        assertFalse(enabled.get("hasActiveSession").booleanValue());
        request(get(account),studentSession,null,401);
        request(get(account),login("Alumno"),null,200);
    }

    @Test
    void selfEditsRequirePasswordForChangingCredentialsAndPreventLockout() throws Exception {
        String account = "/api/users/" + adminId;
        request(put(account+"/status"),authorization,status(0,false),403);
        var edit = details(0).put("username","admin1").put("email","admin1@example.invalid");
        request(put(account+"/details"),authorization,edit,200);
        edit.put("username","NuevoAdmin").put("expectedRevision",1);
        request(put(account+"/details"),authorization,edit,400);
        request(put(account+"/details"),authorization,edit.put("currentPassword","incorrecta"),400);
        request(put(account+"/details"),authorization,edit.put("currentPassword",password),200);
        request(get("/api/users"),authorization,null,401);
        authorization = login("NuevoAdmin");
        var change = newPassword(2);
        request(put(account+"/password"),authorization,change,400);
        request(put(account+"/password"),authorization,change.put("currentPassword","incorrecta"),400);
        var updated = request(put(account+"/password"),authorization,change.put("currentPassword",password),200);
        assertEquals(3,updated.get("accountRevision").longValue());
        request(get("/api/users"),authorization,null,401);
        var login = mapper.createObjectNode().put("username","NuevoAdmin").put("password",change.get("password").textValue());
        String fresh = request(post("/api/auth/login"), null, login,200).get("token").textValue();
        request(get("/api/users"),"Bearer "+fresh,null,200);
    }

    @Test
    void changesRequireAdminAndRejectBadRevisionsOrAdditionalFields() throws Exception {
        String account = addStudent();
        String studentSession = login("Alumno");
        for (String path : List.of("/details","/password","/status")) {
            request(put(account+path),null,details(0),401);
            request(put(account+path),studentSession,details(0),403);
        }
        var missing = status(0,false);
        missing.remove("expectedRevision");
        for (var bad : List.of(missing,status(-1,false),status(0,false).put("expectedRevision",1.5),
                status(0,false).put("expectedRevision","0"),status(0,false).put("active",1),
                status(0,false).put("active","false"),status(0,false).putNull("active"))) {
            request(put(account+"/status"),authorization,bad,400);
        }
        request(put(account+"/details"),authorization,details(0).put("role","ADMIN"),400);
        request(put(account+"/details"),authorization,details(0).put("email","correo"),400);
        request(put(account+"/password"),authorization,newPassword(0).put("plan","PREMIUM"),400);
        request(put(account+"/status"),authorization,status(0,false).put("retryLimit",50),400);
        var other = users.findByUsername("Alumno").orElseThrow();
        other.setRole(UserRole.ADMIN);
        users.saveAndFlush(other);
        request(put(account+"/details"),authorization,details(0),403);
        request(put(account+"/password"),authorization,newPassword(0),403);
        request(put(account+"/status"),authorization,status(0,false),403);
        request(put(account+"/access"),authorization,access().put("retriesUsed",1),403);
        request(put(account+"/retries"),authorization,mapper.createObjectNode().put("retriesUsed",1),403);
        assertEquals(0,request(get(account),studentSession,null,200).get("accountRevision").longValue());
    }

    @Test
    void concurrentEditsOfOneRevisionCannotOverwriteEachOther() throws Exception {
        String account = addStudent();
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> update = () -> mvc.perform(put(account+"/details").header("Authorization",authorization)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(details(0).put("phone","123"))))
                    .andReturn().getResponse().getStatus();
            var edits = pool.invokeAll(List.of(update,update),10,TimeUnit.SECONDS);
            assertEquals(List.of(200,409), java.util.stream.Stream.of(edits.get(0).get(),edits.get(1).get()).sorted().toList());
            assertEquals(1,request(get(account),authorization,null,200).get("accountRevision").longValue());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void creationAndAccessEnforceAdminAndDoNotReplaceSession() throws Exception {
        request(post("/api/users"), null, student(), 401);
        var created = request(post("/api/users"), authorization, student(), 201);
        assertEquals("STUDENT", created.path("role").asText());
        assertEquals("PRO", created.path("plan").asText());
        assertEquals("Estudiante QA", created.path("fullName").asText());
        assertEquals(0, created.get("retriesUsed").intValue());
        assertFalse(created.get("hasActiveSession").booleanValue());
        assertFalse(created.has("token"));
        var stored = users.findByUsername("Alumno").orElseThrow();
        assertTrue(encoder.matches(password, stored.getPasswordHash()));
        String mine = "/api/users/" + created.get("id").longValue();
        String learner = login("Alumno");
        request(post("/api/users"), learner, student(), 403);
        request(put(mine + "/access"), learner, access(), 403);
        request(put(mine + "/retries"), learner, mapper.createObjectNode().put("retryLimit",5), 403);
        var edit = access().put("plan","PREMIUM").put("profile","ASISTENCIAL").put("retriesUsed",2);
        request(put(mine + "/access"), authorization, edit, 200);
        request(put(mine + "/access"), authorization, edit, 409);
        var updated = request(get(mine), learner, null, 200);
        assertEquals("PREMIUM", updated.get("plan").textValue());
        assertEquals(2, updated.get("retriesUsed").intValue());
        request(put(mine + "/retries"), authorization, mapper.createObjectNode().put("retriesUsed",0), 200);
        assertEquals(0, request(get(mine), learner, null, 200).get("retriesUsed").intValue());
    }

    @Test
    void inputValidationAndNoPrivilegeChanges() throws Exception {
        for (var bad : List.of(student().put("retryLimit",-1),student().put("retryLimit",2.2),
                student().put("retryLimit",2147483648L),student().put("retryLimit","2"), student().putNull("retryLimit"),
                student().put("email","correo"),student().put("password","á".repeat(37)),
                student().put("plan",1),student().put("role","ADMIN"),student().putNull("profile"),
                student().put("profile","FULL"),student().put("password","corta"))) {
            request(post("/api/users"), authorization, bad, 400);
        }
        assertEquals(1, users.count());
        var created = request(post("/api/users"), authorization, student(), 201);
        request(post("/api/users"), authorization, student().put("username","  alumno ").put("email","x@example.invalid"),409);
        request(post("/api/users"), authorization, student().put("email"," Alumno@EXAMPLE.invalid ").put("username","Otro"),409);
        var endpoint = "/api/users/" + created.get("id").longValue() + "/access";
        for (var bad : List.of(access().putNull("plan"),access().put("profile","FULL"),access().put("retryLimit",-1),
                access().put("retriesUsed",4),access().put("retriesUsed",1.5),access().putNull("expected"))) {
            request(put(endpoint), authorization, bad, 400);
        }
        var self = mapper.createObjectNode().put("profile","FULL").putNull("plan")
                .put("retryLimit",3).put("retriesUsed",0);
        self.set("expected", self.deepCopy());
        request(put("/api/users/" + adminId + "/access"), authorization, self.deepCopy().put("plan","PRO"),400);
        request(put("/api/users/" + adminId + "/access"), authorization, self.put("retryLimit",0),200);
        request(get("/api/users"), authorization, null, 200);
    }

    @Test
    void publicSignupCannotGrantPlansOrRoles() throws Exception {
        request(post("/api/auth/register"), null, student().put("profile","FULL"), 400);
        var created = request(post("/api/auth/register"), null, student().put("role","ADMIN"), 200);
        assertEquals("GRATIS", created.get("plan").textValue());
        assertEquals("STUDENT", created.get("role").textValue());
    }

    @Test
    void publicDemoCanKeepProfileForCounterChanges() throws Exception {
        var body = student();
        body.remove("profile");
        var user = request(post("/api/auth/register"), null, body, 200);
        String url = "/api/users/"+user.get("userId").longValue()+"/access";
        var edit = mapper.createObjectNode().put("plan","GRATIS").put("profile","DEMO")
                .put("retryLimit",3).put("retriesUsed",0);
        edit.set("expected",edit.deepCopy());
        request(put(url), authorization, edit.deepCopy().put("plan","PRO"), 400);
        request(put(url), authorization, edit.put("retryLimit",7), 200);
    }

    @Test
    void concurrentCreationAndUpdates() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> create = () -> mvc.perform(post("/api/users").header("Authorization",authorization)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(student())))
                    .andReturn().getResponse().getStatus();
            var creates = pool.invokeAll(List.of(create, create), 10, TimeUnit.SECONDS);
            assertEquals(List.of(201,409), java.util.stream.Stream.of(creates.get(0).get(), creates.get(1).get()).sorted().toList());
            assertEquals(2, users.count());
            long id = users.findByUsername("Alumno").orElseThrow().getId();
            Callable<Integer> update = () -> mvc.perform(put("/api/users/{id}/access",id).header("Authorization",authorization)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(access().put("retryLimit",9))))
                    .andReturn().getResponse().getStatus();
            var edits = pool.invokeAll(List.of(update, update), 10, TimeUnit.SECONDS);
            assertEquals(List.of(200,409), java.util.stream.Stream.of(edits.get(0).get(), edits.get(1).get()).sorted().toList());
        } finally {
            pool.shutdownNow();
        }
    }
}
