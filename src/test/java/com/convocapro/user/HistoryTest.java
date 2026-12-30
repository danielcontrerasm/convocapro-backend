package com.convocapro.user;

import com.convocapro.exam.Question;
import com.convocapro.exam.QuestionRepository;
import com.convocapro.history.ExplanationFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@Import(ExplanationFixtures.class)
class HistoryTest extends AccountMvcSupport {
    private static final String SESSIONS = "/history/sessions";
    private static final String ATTEMPTS = "/history/attempts";
    private static final String SUBMIT = "/api/exams/submit";
    private static final String MINE = "/api/me/history/attempts";

    @Autowired QuestionRepository questions;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManagerFactory entities;

    @BeforeEach
    void resetQuestions() {
        questions.deleteAll();
    }

    private Long question(String type, String text) {
        Question q = new Question();
        q.setQuestionText(text);
        q.setOptionA("Uno");
        q.setOptionB("Dos");
        q.setOptionC("Tres");
        q.setOptionD("Cuatro");
        q.setCorrectAnswer("A");
        q.setExamType(type);
        q.setProfile(ProfileType.TECNICO);
        return questions.saveAndFlush(q).getId();
    }

    private ObjectNode submission(Long userId, Long... ids) {
        ObjectNode body = mapper.createObjectNode();
        if (userId != null) body.put("userId", userId).put("expectedRetriesUsed",0);
        var answers = body.putArray("answers");
        for (long id : ids) {
            answers.addObject().put("questionId",id).put("selectedOption",answers.size() == 1 ? "A" : "B");
        }
        return body;
    }

    private ObjectNode history(String path) throws Exception {
        return request(get(path), authorization, null, 200);
    }

    private JsonNode lastSession(String account) throws Exception {
        return history(account + SESSIONS).get("items").get(0);
    }

    private JsonNode personal(String path, String token) throws Exception {
        var response = mvc.perform(get(path).header("Authorization",token)).andReturn().getResponse();
        assertEquals(200,response.getStatus());
        assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        return mapper.readTree(response.getContentAsByteArray());
    }

    @Test
    void personalHistoryIsScopedToTheCurrentSessionAndNeverExposesSessions() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        assertEquals(0,personal(MINE,learner).get("total").intValue());
        request(post(SUBMIT),learner,submission(id,question("GENERIC","MIPG")),200);
        long attemptId = personal(MINE,learner).at("/items/0/id").longValue();
        String detail = MINE + "/" + attemptId;
        for (String path : List.of(MINE,detail)) {
            request(get(path),null,null,401);
            request(get(path),"Bearer invalid",null,401);
        }
        request(get("/api/me/history/sessions"),learner,null,404);
        request(get(account + SESSIONS),learner,null,403);
        request(get(account + ATTEMPTS),learner,null,403);
        request(get(account + ATTEMPTS + "/" + attemptId),learner,null,403);
        request(get(MINE + "/999999"),learner,null,404);
        assertEquals(0,personal(MINE + "?userId=" + id,authorization).get("total").intValue());
        request(get(detail + "?userId=" + id),authorization,null,404);
        var second = request(post("/api/auth/register"),null,student().put("username","Otra")
                .put("email","otra@example.invalid"),200);
        String other = "Bearer " + second.get("token").asText();
        assertTrue(personal(MINE + "?id=" + id,other).get("items").isEmpty());
        request(get(detail),other,null,404);
        request(put(account + "/status"),authorization,status(0,false),200);
        for (String path : List.of(MINE,detail)) request(get(path),learner,null,401);
    }

    @Test
    void personalHistoryWorksForFreeAccountsWithoutAvailableAttemptsAndPaginates() throws Exception {
        var signup = request(post("/api/auth/register"),null,student(),200);
        String learner = "Bearer " + signup.get("token").asText();
        assertEquals("GRATIS",signup.get("plan").asText());
        String account = "/api/users/" + signup.get("userId").asLong();
        request(put(account + "/retries"),authorization,mapper.createObjectNode().put("retryLimit",0),200);
        var demo = submission(null,question("DEMO",ExplanationFixtures.QUESTION));
        for (int i=0; i<11; i++) request(post(SUBMIT),learner,demo,200);
        var first = personal(MINE,learner);
        var second = personal(MINE + "?page=1",learner);
        assertEquals(0,first.get("page").intValue());
        assertEquals(10,first.get("items").size());
        assertEquals(1,second.get("items").size());
        assertEquals(11,second.get("total").intValue());
        assertEquals(history(account + ATTEMPTS),first);
        assertEquals(history(account + ATTEMPTS + "?page=1"),second);
        assertTrue(personal(MINE + "?page=2",learner).get("items").isEmpty());
        request(get(MINE + "?page=-1"),learner,null,400);
        request(get(MINE + "?page=0.5"),learner,null,400);
        var detail = personal(MINE + "/" + second.at("/items/0/id").longValue(),learner);
        assertEquals(ExplanationFixtures.EXPLANATION,detail.at("/answers/0/explanation").asText());
        assertEquals(0,history(account).get("retriesUsed").intValue());
        assertEquals(0,history(account).get("retryLimit").intValue());
    }

    @Test
    void oversizedSubmissionDoesNotSpendAnAttemptOrCreateAReview() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        Long[] ids = new Long[201];
        for (int i = 0; i < ids.length; i++) ids[i] = question("GENERIC", "Prueba " + i);
        request(post(SUBMIT), learner, submission(id, ids), 400);
        assertEquals(0, personal(MINE, learner).get("total").intValue());
        assertEquals(0, history(account).get("retriesUsed").intValue());
    }

    @Test
    void personalReviewPreservesTheExplanationAtSubmissionAndNeverChargesForReview() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        request(put(account + "/retries"),authorization,mapper.createObjectNode().put("retryLimit",1),200);
        var body = submission(id,question("GENERIC",ExplanationFixtures.QUESTION),question("GENERIC","Sin texto"));
        ((ObjectNode)body.at("/answers/1")).put("explanation","Texto propuesto por el estudiante");
        var result = request(post(SUBMIT),learner,body,200);
        assertFalse(result.at("/review/0").has("explanation"));
        questions.deleteAll();
        var summary = personal(MINE,learner);
        long attemptId = summary.at("/items/0/id").longValue();
        String path = MINE + "/" + attemptId;
        var detail = personal(path,learner);
        assertEquals(ExplanationFixtures.EXPLANATION,detail.at("/answers/0/explanation").asText());
        assertFalse(detail.at("/answers/1").has("explanation"));
        assertEquals(history(account + ATTEMPTS + "/" + attemptId),detail);
        assertEquals(detail,personal(path,learner));
        assertEquals(summary,personal(MINE,learner));
        assertEquals(1,history(account).get("retriesUsed").intValue());
        assertEquals(1,summary.get("total").intValue());

        // Un intento anterior puede tener preguntas sin explicación o solo el resumen.
        ((ObjectNode)detail.at("/answers/0")).remove("explanation");
        db.update("update exam_attempt_details set answers_json=? where attempt_id=?",
                mapper.writeValueAsString(detail.get("answers")),attemptId);
        assertEquals(detail,personal(path,learner));
        db.update("delete from exam_attempt_details where attempt_id=?",attemptId);
        assertTrue(personal(path,learner).get("answers").isEmpty());
        assertEquals(summary,personal(MINE,learner));
        assertEquals(1,history(account).get("retriesUsed").intValue());
    }

    @Test
    void onlyAdminCanReadExistingAccountsAndCreationDoesNotStartSession() throws Exception {
        String account = addStudent();
        for (String path : List.of(SESSIONS, ATTEMPTS)) {
            var empty = history(account + path);
            assertEquals(0, empty.get("page").intValue());
            assertEquals(10, empty.get("size").intValue());
            assertEquals(0, empty.get("total").intValue());
            assertTrue(empty.get("items").isEmpty());
        }
        String learner = login("Alumno");
        for (String path : List.of(SESSIONS, ATTEMPTS)) {
            request(get(account + path), null, null, 401);
            request(get(account + path), learner, null, 403);
            request(get("/api/users/" + adminId + path), learner, null, 403);
            request(get("/api/users/999999" + path), authorization, null, 404);
            request(get(account + path + "?page=-1"), authorization, null, 400);
            request(get(account + path + "?page=1.2"), authorization, null, 400);
        }
        JsonNode active = lastSession(account);
        assertEquals(5, active.size());
        assertEquals("ACTIVE", active.get("status").asText());
        assertTrue(active.get("endedAt").isNull());
        assertTrue(active.get("startedAt").asText().endsWith("Z"));
        assertTrue(active.get("expiresAt").asText().endsWith("Z"));
        assertTrue(Instant.parse(active.get("startedAt").asText()).isBefore(Instant.parse(active.get("expiresAt").asText())));
        assertFalse(active.toString().contains(users.findByUsername("Alumno").orElseThrow().getActiveSessionId()));
        var duplicate = mapper.createObjectNode().put("username","Alumno").put("password",password);
        request(post("/api/auth/login"), null, duplicate, 409);
        assertEquals(1, history(account + SESSIONS).get("total").intValue());
    }

    @Test
    void forcedClosuresAndLogoutApplyOnlyToTheCurrentSessionAcrossRenames() throws Exception {
        String account = addStudent();
        String first = login("Alumno");
        request(post("/api/auth/logout"),first,null,200);
        assertEquals("LOGOUT", lastSession(account).get("status").asText());
        login("Alumno");
        request(post("/api/auth/logout"),first,null,200);
        request(put(account+"/details"),authorization,details(0).put("phone","123"),200);
        assertEquals("ACTIVE", lastSession(account).get("status").asText());
        request(put(account+"/details"),authorization,details(1).put("username","Nuevo"),200);
        assertEquals("USERNAME_CHANGED", lastSession(account).get("status").asText());
        login("Nuevo");
        request(put(account+"/status"),authorization,status(2,false),200);
        request(put(account+"/status"),authorization,status(3,true),200);
        assertEquals("DEACTIVATED", lastSession(account).get("status").asText());
        login("Nuevo");
        request(put(account+"/password"),authorization,newPassword(4),200);
        var sessions = history(account + SESSIONS).get("items");
        assertEquals(4, sessions.size());
        assertEquals("PASSWORD_CHANGED", sessions.get(0).get("status").asText());
        for (JsonNode session : sessions) {
            assertTrue(session.get("endedAt").asText().endsWith("Z"));
            assertTrue(Instant.parse(session.get("endedAt").asText()).isBefore(Instant.parse(session.get("expiresAt").asText())));
        }
    }

    @Test
    void expirationIsVisibleBeforeLoginAndStoredWhenNewSessionStarts() throws Exception {
        String account = addStudent();
        login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        db.update("update users set active_session_expires_at = timestamp '2020-01-01 00:00:00' where id = ?",id);
        db.update("update user_sessions set started_at=null, expires_at=timestamp with time zone '2020-01-01 00:00:00+00' where user_id=?",id);
        var expired = lastSession(account);
        assertEquals("EXPIRED", expired.get("status").asText());
        assertTrue(expired.get("startedAt").isNull());
        assertEquals(expired.get("expiresAt"), expired.get("endedAt"));
        assertNull(db.queryForObject("select end_reason from user_sessions where user_id=?",String.class,id));
        login("Alumno");
        var items = history(account + SESSIONS).get("items");
        assertEquals("ACTIVE", items.get(0).get("status").asText());
        assertEquals(expired, items.get(1));
        assertEquals(1, db.queryForObject("select count(*) from user_sessions where user_id=? and ended_at is null",Integer.class,id));
        assertEquals(1, db.queryForObject("select count(*) from user_sessions where user_id=? and end_reason='EXPIRED' and ended_at=expires_at",Integer.class,id));
    }

    @Test
    void demoRecordsOnlyAuthenticatedSubmissionsAndNeverConsumesRetries() throws Exception {
        var registered = request(post("/api/auth/register"), null, student(), 200);
        String learner = "Bearer " + registered.get("token").asText();
        long id = registered.get("userId").longValue();
        String account = "/api/users/" + id;
        assertEquals("ACTIVE",lastSession(account).get("status").asText());
        Long full = question("GENERIC","Pregunta general");
        ObjectNode body = submission(null,question("DEMO","MIPG"));
        var duplicate = body.deepCopy();
        duplicate.withArray("answers").add(body.at("/answers/0"));
        request(post(SUBMIT), learner, duplicate,400);
        var anonymous = request(post(SUBMIT), null, body, 200);
        assertEquals(0, db.queryForObject("select count(*) from exam_attempts",Integer.class));
        assertEquals(0, db.queryForObject("select count(*) from exam_attempt_details",Integer.class));
        request(post(SUBMIT), "Bearer invalid", body,401);
        request(post(SUBMIT), learner, submission(null,full),401);
        request(post(SUBMIT), learner, submission(id,full),403);
        assertEquals(anonymous,request(post(SUBMIT),learner,body,200));
        var attempts = history(account + ATTEMPTS);
        assertEquals(1,attempts.get("total").intValue());
        assertEquals("DEMO",attempts.at("/items/0/examType").asText());
        var detail = history(account + ATTEMPTS + "/" + attempts.at("/items/0/id").longValue());
        assertEquals("MIPG",detail.at("/answers/0/question").asText());
        assertTrue(detail.at("/answers/0/correct").booleanValue());
        assertEquals(0,history(account).get("retriesUsed").intValue());
        assertEquals(0,history("/api/users/" + adminId + ATTEMPTS).get("total").intValue());
    }

    @Test
    void scoreAndActualCategoriesPersistAcrossResetsAndMixedBanks() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        Long first = question("TECNICO_12","MIPG");
        Long second = question("GENERIC","Control interno");
        request(post(SUBMIT), learner,submission(id,first,first),400);
        request(post(SUBMIT), learner,submission(id,first,-1L),400);
        request(post(SUBMIT), learner,submission(adminId,first),403);
        request(post(SUBMIT), learner,submission(id,first,question("PROFESIONAL","Planeación")),403);
        request(post(SUBMIT), learner,submission(id,question("DEMO","Pregunta de prueba")),403);
        assertEquals(0,history(account + ATTEMPTS).get("total").intValue());
        var result = request(post(SUBMIT),learner,submission(id,first,second),200);
        var row = history(account + ATTEMPTS).at("/items/0");
        assertEquals(7,row.size());
        assertEquals("MIXED",row.get("examType").asText());
        assertTrue(row.get("submittedAt").asText().endsWith("Z"));
        assertEquals(1,row.get("score").intValue());
        assertEquals(2,row.get("total").intValue());
        assertEquals(50.0,row.get("percentage").doubleValue());
        assertEquals(2,row.get("categories").size());
        for (JsonNode category : row.get("categories")) {
            var original = result.get("categories").get(category.get("category").asText());
            assertEquals(3,category.size());
            assertEquals(1,category.get("total").intValue());
            assertEquals(original.get("correct"),category.get("correct"));
        }
        request(put(account+"/retries"),authorization,mapper.createObjectNode().put("retriesUsed",0),200);
        request(post(SUBMIT),learner,submission(id,first),200);
        request(put(account+"/details"),authorization,details(0).put("username","Nuevo"),200);
        var attempts = history(account + ATTEMPTS);
        assertEquals(2,attempts.get("total").intValue());
        assertEquals("TECNICO_12",attempts.at("/items/0/examType").asText());
        assertEquals(row,attempts.at("/items/1"));
        assertEquals(1,history(account).get("retriesUsed").intValue());
    }

    @Test
    void simultaneousSubmissionsCommitOnlyOneAttemptAndOneCounterChange() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        var body = submission(id,question("GENERIC","MIPG"));
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> submit = () -> mvc.perform(post(SUBMIT).header("Authorization",learner)
                            .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                    .andReturn().getResponse().getStatus();
            var responses = pool.invokeAll(List.of(submit,submit),10,TimeUnit.SECONDS);
            assertEquals(List.of(200,409),Stream.of(responses.get(0).get(),responses.get(1).get()).sorted().toList());
            request(post(SUBMIT),learner,body,409);
            assertEquals(1,history(account + ATTEMPTS).get("total").intValue());
            assertEquals(1,history(account).get("retriesUsed").intValue());
            assertEquals(1,db.queryForObject("select count(*) from exam_attempt_details",Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rollbackDiscardsGradeAndCounterTogether() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        var body = submission(id,question("GENERIC","MIPG"));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertDoesNotThrow(() -> request(post(SUBMIT),learner,body,200));
            users.flush();
            assertEquals(1,db.queryForObject("select count(*) from exam_attempts where user_id=?",Integer.class,id));
            assertEquals(1,db.queryForObject("select count(*) from exam_attempt_details",Integer.class));
            status.setRollbackOnly();
        });
        assertEquals(0,history(account + ATTEMPTS).get("total").intValue());
        assertEquals(0,history(account).get("retriesUsed").intValue());
        assertEquals(0,db.queryForObject("select count(*) from exam_attempt_details",Integer.class));
    }

    @Test
    void detailRequiresAdminAndTheRightAccountAndDoesNotReconstructOldAttempts() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        request(post(SUBMIT),learner,submission(id,question("GENERIC","MIPG")),200);
        var summary = history(account + ATTEMPTS);
        long attemptId = summary.at("/items/0/id").longValue();
        String path = account + ATTEMPTS + "/" + attemptId;
        request(get(path),null,null,401);
        request(get(path),learner,null,403);
        request(get(account + ATTEMPTS + "/999999"),learner,null,403);
        request(get(account + ATTEMPTS + "/999999"),authorization,null,404);
        request(get("/api/users/" + adminId + ATTEMPTS + "/" + attemptId),authorization,null,404);
        request(get("/api/users/999999" + ATTEMPTS + "/" + attemptId),authorization,null,404);
        var response = mvc.perform(get(path).header("Authorization",authorization)).andReturn().getResponse();
        assertEquals(200,response.getStatus());
        assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        db.update("delete from exam_attempt_details where attempt_id=?",attemptId);
        var old = history(path);
        assertEquals(attemptId,old.get("id").longValue());
        assertTrue(old.get("answers").isArray() && old.get("answers").isEmpty());
        assertEquals(summary,history(account + ATTEMPTS));
    }

    @Test
    void detailRetainsServerTextAndSubmittedOrderWhenQuestionsChangeOrDisappear() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        Long firstId = question("TECNICO","Pregunta primera");
        Long secondId = question("GENERIC","¿Cuál es la opción correcta?\nSegunda línea");
        Question second = questions.findById(secondId).orElseThrow();
        second.setOptionB("Texto con \"comillas\" y ñ");
        second.setCorrectAnswer("c");
        questions.saveAndFlush(second);
        var body = submission(id,secondId,firstId);
        ((ObjectNode)body.at("/answers/0")).put("selectedOption","c").put("question","Texto del cliente")
                .put("correctAnswer","d").put("correct",false).putArray("options").add("Otra opción");
        var result = request(post(SUBMIT),learner,body,200);
        assertEquals(1,result.get("score").intValue());
        assertEquals("c",result.at("/review/0/selectedOption").asText());
        assertFalse(result.at("/review/0").has("options"));
        var summary = history(account + ATTEMPTS).at("/items/0");
        assertEquals(7,summary.size());
        Long attemptId = summary.get("id").longValue();
        second.setQuestionText("Enunciado diferente");
        second.setOptionB("Distinto");
        second.setCorrectAnswer("D");
        questions.saveAndFlush(second);
        questions.deleteById(firstId);
        var detail = history(account + ATTEMPTS + "/" + attemptId);
        assertEquals(2,detail.size());
        assertEquals(attemptId,detail.get("id").longValue());
        var answers = detail.get("answers");
        assertEquals(2,answers.size());
        assertEquals(secondId,answers.get(0).get("questionId").longValue());
        assertEquals(firstId,answers.get(1).get("questionId").longValue());
        assertEquals("¿Cuál es la opción correcta?\nSegunda línea",answers.get(0).get("question").asText());
        assertEquals("Pregunta primera",answers.get(1).get("question").asText());
        assertEquals(List.of("Uno","Texto con \"comillas\" y ñ","Tres","Cuatro"),
                mapper.convertValue(answers.get(0).get("options"),List.class));
        assertEquals("C",answers.get(0).get("selectedOption").asText());
        assertEquals("C",answers.get(0).get("correctAnswer").asText());
        assertEquals("B",answers.get(1).get("selectedOption").asText());
        assertEquals("A",answers.get(1).get("correctAnswer").asText());
        int score = 0;
        for (int i=0; i<answers.size(); i++) {
            assertEquals(6,answers.get(i).size());
            assertEquals(result.get("review").get(i).get("correct"),answers.get(i).get("correct"));
            if (answers.get(i).get("correct").booleanValue()) score++;
        }
        assertEquals(summary.get("score").intValue(),score);
        assertEquals(summary.get("total").intValue(),answers.size());
    }

    @Test
    void queryCountDoesNotGrowWithTheNumberOfQuestions() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        Long id = users.findByUsername("Alumno").orElseThrow().getId();
        Long[] ids = new Long[20];
        for (int i=0; i<ids.length; i++) ids[i] = question("GENERIC","MIPG " + i);
        var stats = entities.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = stats.isStatisticsEnabled();
        try {
            stats.setStatisticsEnabled(true);
            stats.clear();
            request(post(SUBMIT),learner,submission(id,ids[0]),200);
            long one = stats.getPrepareStatementCount();
            assertTrue(one > 0);
            stats.clear();
            request(post(SUBMIT),learner,submission(id,ids).put("expectedRetriesUsed",1),200);
            assertEquals(one,stats.getPrepareStatementCount());
            long attemptId = history(account + ATTEMPTS).at("/items/0/id").longValue();
            stats.clear();
            assertEquals(ids.length,history(account + ATTEMPTS + "/" + attemptId).get("answers").size());
            // La consulta de la sesión de administración y la del detalle.
            assertEquals(2,stats.getPrepareStatementCount());
        } finally {
            stats.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void paginationUsesNewestFirstAndDescendingIdsToBreakTies() throws Exception {
        String account = addStudent();
        String learner = login("Alumno");
        var demo = submission(null,question("DEMO","Ofimática"));
        for (int i=0; i<11; i++) request(post(SUBMIT),learner,demo,200);
        db.update("update exam_attempts set submitted_at=current_timestamp");
        var first = history(account + ATTEMPTS);
        var next = history(account + ATTEMPTS + "?page=1");
        assertEquals(11,first.get("total").intValue());
        assertEquals(10,first.get("items").size());
        assertEquals(1,next.get("page").intValue());
        assertEquals(11,next.get("total").intValue());
        assertEquals(1,next.get("items").size());
        long previous = Long.MAX_VALUE;
        for (JsonNode item : first.get("items")) {
            assertTrue(previous > item.get("id").longValue());
            previous = item.get("id").longValue();
        }
        assertTrue(previous > next.at("/items/0/id").longValue());
        var empty = history(account + ATTEMPTS + "?page=2");
        assertTrue(empty.get("items").isEmpty());
        assertEquals(11,empty.get("total").intValue());
    }
}
