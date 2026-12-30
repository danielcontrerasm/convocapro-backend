package com.convocapro.exam;

import com.convocapro.auth.AuthService;
import com.convocapro.history.HistoryService;
import com.convocapro.user.*;
import jakarta.transaction.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@Service
public class ExamService {
    private static final int MAX_FULL_QUESTIONS = 200;
    private final QuestionRepository questions;
    private final AuthService auth;
    private final QuestionClassifier classifier;
    private final FeedbackService feedbackService;
    private final HistoryService history;

    public ExamService(
            QuestionRepository questions,
            AuthService auth,
            QuestionClassifier classifier,
            FeedbackService feedbackService,
            HistoryService history
    ) {
        this.questions = questions;
        this.auth = auth;
        this.classifier = classifier;
        this.feedbackService = feedbackService;
        this.history = history;
    }

    public List<QuestionResponse> demo(int count) {
        // El banco de Railway identifica la demo por tipo de examen. Los datos
        // de ejemplo anteriores solo la identifican por perfil.
        List<Question> list = questions.findByExamType("DEMO");
        if (list.isEmpty()) list = questions.findByProfile(ProfileType.DEMO);
        Collections.shuffle(list);
        return list.stream().limit(Math.max(1, count)).map(QuestionResponse::from).toList();
    }

    public List<ExamDto> findAvailableExams() {
        return questions.findExamTypeSummaries().stream()
                .map(summary -> {
                    String examType = summary.getExamType();
                    String title = titleFromExamType(examType);
                    return new ExamDto(
                            title,
                            examType,
                            badgeFromExamType(examType),
                            descriptionFromExamType(examType),
                            Math.toIntExact(summary.getQuestions()),
                            true,
                            BankAccess.profileOf(examType)
                    );
                })
                .toList();
    }

    public List<QuestionResponse> full(Long userId, String examType, String authorization) {
        AppUser user = auth.requireExamOwner(authorization, userId, false);
        ProfileType profile = user.getProfile();

        if (profile == ProfileType.FULL) profile = ProfileType.TECNICO;
        if (profile == ProfileType.DEMO) profile = ProfileType.TECNICO;

        String type = (examType == null || examType.isBlank()) ? "GENERIC" : examType.trim().toUpperCase(Locale.ROOT);
        BankAccess.requireBank(user, type);
        BankAccess.requireAttempt(user);
        List<Question> list = questions.findByExamType(type);

        // Backward compatibility: old questions may have NULL examType. If GENERIC returns empty, use old profile query.
        if (list.isEmpty() && "GENERIC".equals(type)) {
            list = new ArrayList<>(questions.findByProfile(profile).stream()
                    .filter(q -> q.getExamType() == null || q.getExamType().isBlank()).toList());
        }

        Collections.shuffle(list);
        return list.stream().limit(MAX_FULL_QUESTIONS).map(QuestionResponse::from).toList();
    }

    @Transactional
    public ExamResultResponse submit(SubmitExamRequest req, String authorization) {
        AppUser user = null;
        int used = 0;
        boolean demo = req.userId() == null;
        if (!demo) {
            // Lock the session row until grading and the attempt counter commit together.
            user = auth.requireExamOwner(authorization, req.userId(), true);
            used = BankAccess.requireAttempt(user);
            if (req.expectedRetriesUsed() != null && req.expectedRetriesUsed() != used) {
                throw new IllegalStateException("El contador de intentos cambió. Vuelve a Simulacros para consultarlo.");
            }
        } else if (authorization != null && !authorization.isBlank()) {
            user = auth.currentUserForUpdate(authorization);
        }
        if (req.answers() == null || req.answers().isEmpty()) {
            throw new IllegalArgumentException("No hay respuestas para calificar");
        }
        if (!demo && req.answers().size() > MAX_FULL_QUESTIONS) {
            throw new IllegalArgumentException("El simulacro admite hasta " + MAX_FULL_QUESTIONS + " preguntas.");
        }

        int score = 0;
        Map<String, Integer> totalByCat = new LinkedHashMap<>();
        Map<String, Integer> correctByCat = new LinkedHashMap<>();
        List<ExamResultResponse.QuestionReview> review = new ArrayList<>();

        // Cargar el banco en bloque. El orden de la consulta no determina
        // el orden de la revisión ni el del historial.
        Set<Long> answeredQuestions = new HashSet<>();
        for (AnswerRequest answer : req.answers()) {
            if (answer == null || answer.questionId() == null || answer.selectedOption() == null
                    || !answer.selectedOption().matches("[A-Da-d]")) {
                throw new IllegalArgumentException("Respuesta inválida");
            }
            if (!answeredQuestions.add(answer.questionId())) {
                throw new IllegalArgumentException("Cada pregunta debe tener una sola respuesta.");
            }
        }
        Map<Long, Question> byId = new HashMap<>();
        questions.findAllById(answeredQuestions).forEach(q -> byId.put(q.getId(), q));
        boolean useDemoBank = demo && questions.existsByExamType("DEMO");
        Set<String> examTypes = new HashSet<>();
        for (AnswerRequest answer : req.answers()) {
            Question q = byId.get(answer.questionId());
            if (q == null) throw new IllegalArgumentException("Pregunta inválida");
            if (!demo) {
                BankAccess.requireBank(user, q.getExamType());
                String type = q.getExamType();
                examTypes.add(type == null || type.isBlank() ? "GENERIC" : type);
            } else if (!(useDemoBank
                    ? "DEMO".equals(q.getExamType()) : q.getProfile() == ProfileType.DEMO)) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            }
            ClassificationResult classification = classifier.classify(q.getQuestionText());
            String category = classification.category();

            totalByCat.put(category, totalByCat.getOrDefault(category, 0) + 1);
            boolean ok = q.getCorrectAnswer().equalsIgnoreCase(answer.selectedOption());

            if (ok) {
                score++;
                correctByCat.put(category, correctByCat.getOrDefault(category, 0) + 1);
            }

            review.add(new ExamResultResponse.QuestionReview(
                    q.getId(),
                    answer.selectedOption(),
                    q.getCorrectAnswer(),
                    ok,
                    classification.axis(),
                    classification.category(),
                    classification.subcategory()
            ));
        }

        Map<String, ExamResultResponse.CategoryScore> categories = new LinkedHashMap<>();
        Map<String, AxisResult> feedbackResults = new LinkedHashMap<>();
        for (String category : feedbackService.getAllCategories()) {
            int correct = correctByCat.getOrDefault(category, 0);
            int total = totalByCat.getOrDefault(category, 0);
            AxisResult result = new AxisResult(category, correct, total);
            feedbackResults.put(category, result);
            categories.put(category, new ExamResultResponse.CategoryScore(
                    correct,
                    total,
                    result.getPercentage(),
                    total == 0
                            ? "No hubo preguntas clasificadas en esta categoría durante este simulacro."
                            : feedbackService.getSpecificFeedback(category, result.getPercentage())
            ));
        }

        double percentage = req.answers().isEmpty() ? 0.0 : Math.round(score * 10000.0 / req.answers().size()) / 100.0;
        String feedback = feedbackService.generateGeneralFeedback(feedbackResults);
        ExamResultResponse result = new ExamResultResponse(score, req.answers().size(), percentage, categories, feedback, review);
        if (user != null) {
            if (!demo) user.setRetriesUsed(used + 1);
            String type = demo ? "DEMO" : examTypes.size() == 1 ? examTypes.iterator().next() : "MIXED";
            history.recordAttempt(user.getId(), type, result, byId);
        }
        return result;
    }

    private String titleFromExamType(String examType) {
        List<String> parts = Arrays.stream(examType.split("_"))
                .filter(part -> !part.isBlank())
                .map(this::capitalize)
                .toList();

        if (parts.isEmpty()) {
            return "Examen";
        }

        String badge = badgeFromExamType(examType);
        List<String> titleParts = new ArrayList<>(parts);

        if (!badge.isBlank()) {
            titleParts.removeIf(part -> part.equalsIgnoreCase(badge));
            titleParts.add(0, badge);
        }

        if (titleParts.size() > 1 && isNumeric(titleParts.get(titleParts.size() - 1))) {
            String last = titleParts.remove(titleParts.size() - 1);
            return String.join(" ", titleParts) + " - " + last;
        }

        return String.join(" ", titleParts);
    }

    private String badgeFromExamType(String examType) {
        List<String> badges = List.of("PROFESIONAL", "TECNICO", "ASISTENCIAL", "TERRITORIAL", "GENERIC");
        Set<String> parts = new HashSet<>(Arrays.asList(examType.split("_")));
        return badges.stream()
                .filter(parts::contains)
                .findFirst()
                .map(this::capitalize)
                .orElse("");
    }

    private String descriptionFromExamType(String examType) {
        if (examType.contains("TERRITORIAL")) {
            return "Banco técnico ampliado.";
        }
        return "Banco de preguntas disponible.";
    }

    private String capitalize(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.substring(0, 1).toUpperCase(Locale.ROOT) + lower.substring(1);
    }

    private boolean isNumeric(String value) {
        return value.chars().allMatch(Character::isDigit);
    }
}
