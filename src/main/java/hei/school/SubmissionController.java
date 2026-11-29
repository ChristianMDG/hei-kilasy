package hei.school;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SubmissionController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JavaMailSender mailSender;

    @Autowired
    private SmsSender smsSender;

    @PostMapping("/exercises/{id}/submissions")
    public ResponseEntity<?> submit(@PathVariable long id, @RequestBody Map<String, Object> body) {
        if (body.get("studentId") == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "studentId est obligatoire"));
        }
        long studentId = ((Number) body.get("studentId")).longValue();
        String content = (String) body.get("content");
        String repoUrl = (String) body.get("repoUrl");
        if ((content == null || content.isBlank()) && (repoUrl == null || repoUrl.isBlank())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Il faut du code ou un lien vers un dépôt GitHub"));
        }
        if (repoUrl != null && !repoUrl.isBlank() && !repoUrl.startsWith("https://github.com/")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Le lien doit pointer vers GitHub"));
        }

        List<Map<String, Object>> exercises = jdbcTemplate.queryForList("SELECT * FROM exercise WHERE id = ?", id);
        if (exercises.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Exercice introuvable"));
        }
        List<Map<String, Object>> students = jdbcTemplate.queryForList("SELECT * FROM student WHERE id = ?", studentId);
        if (students.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Étudiant introuvable"));
        }
        Integer already = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM submission WHERE exercise_id = ? AND student_id = ?", Integer.class, id, studentId);
        if (already != null && already > 0) {
            return ResponseEntity.status(409).body(Map.of("error", "Cet étudiant a déjà soumis cet exercice"));
        }

        java.sql.Date deadlineDate = (java.sql.Date) exercises.get(0).get("deadline");
        LocalDate deadline = deadlineDate == null ? null : deadlineDate.toLocalDate();
        Integer durationMinutes = (Integer) exercises.get(0).get("duration_minutes");
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime startedAt = null;
        LocalDateTime endsAt = null;
        if (durationMinutes != null) {
            List<Timestamp> starts = jdbcTemplate.queryForList(
                    "SELECT started_at FROM exercise_start WHERE exercise_id = ? AND student_id = ?",
                    Timestamp.class, id, studentId);
            if (starts.isEmpty()) {
                return ResponseEntity.unprocessableEntity()
                        .body(Map.of("error", "L'exercice doit être ouvert avant de soumettre"));
            }
            startedAt = starts.get(0).toLocalDateTime();
            endsAt = startedAt.plusMinutes(durationMinutes);
            if (!now.isBefore(endsAt)) {
                return ResponseEntity.unprocessableEntity()
                        .body(Map.of("error", "Le délai de " + durationMinutes
                                + (durationMinutes > 1 ? " minutes est écoulé" : " minute est écoulé")));
            }
        }
        boolean late = deadline != null && now.toLocalDate().isAfter(deadline);

        jdbcTemplate.update(
                "INSERT INTO submission (exercise_id, student_id, content, repo_url, submitted_at) VALUES (?, ?, ?, ?, ?)",
                id, studentId, content, repoUrl, Timestamp.valueOf(now));
        Long submissionId = jdbcTemplate.queryForObject("SELECT max(id) FROM submission", Long.class);

        Map<String, Object> result = new HashMap<>();
        result.put("id", submissionId);
        result.put("submittedAt", now);
        result.put("late", late);
        if (startedAt != null) {
            result.put("timeUsedMinutes", java.time.Duration.between(startedAt, now).toMinutes());
            result.put("endsAt", endsAt);
        }
        result.put("message", late ? "Soumission enregistrée, mais en retard" : "Soumission enregistrée");
        return ResponseEntity.status(201).body(result);
    }

    @GetMapping("/submissions/{id}")
    public ResponseEntity<?> get(@PathVariable long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT s.*, e.title, e.deadline, e.max_points FROM submission s JOIN exercise e ON e.id = s.exercise_id WHERE s.id = ?",
                id);
        if (rows.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Soumission introuvable"));
        }
        Map<String, Object> row = rows.get(0);
        java.sql.Date deadlineDate = (java.sql.Date) row.get("deadline");
        LocalDate deadline = deadlineDate == null ? null : deadlineDate.toLocalDate();
        LocalDateTime submittedAt = ((Timestamp) row.get("submitted_at")).toLocalDateTime();

        Map<String, Object> result = new HashMap<>();
        result.put("id", row.get("id"));
        result.put("exercise", row.get("title"));
        result.put("studentId", row.get("student_id"));
        result.put("content", row.get("content"));
        result.put("repoUrl", row.get("repo_url"));
        result.put("submittedAt", submittedAt);
        result.put("late", deadline != null && submittedAt.toLocalDate().isAfter(deadline));
        if (row.get("raw_points") != null) {
            BigDecimal rawPoints = (BigDecimal) row.get("raw_points");
            BigDecimal maxPoints = (BigDecimal) row.get("max_points");
            // late penalty: -10% per started day late, capped at -50% (deadline = end of that day).
            // Keep in sync with the 3 other places that compute the grade.
            long daysLate = deadline == null ? 0
                    : java.time.temporal.ChronoUnit.DAYS.between(deadline, submittedAt.toLocalDate());
            BigDecimal penaltyPercent = BigDecimal.valueOf(Math.min(Math.max(daysLate, 0) * 10, 50));
            BigDecimal grade = rawPoints.multiply(new BigDecimal("20"))
                    .multiply(BigDecimal.valueOf(100).subtract(penaltyPercent))
                    .divide(maxPoints.multiply(BigDecimal.valueOf(100)), java.math.MathContext.DECIMAL64)
                    .setScale(1, java.math.RoundingMode.HALF_UP);
            result.put("rawPoints", rawPoints.doubleValue());
            result.put("grade", grade);
            result.put("feedback", row.get("feedback"));
        }
        return ResponseEntity.ok(result);
    }

    @PutMapping("/submissions/{id}/grade")
    public ResponseEntity<?> grade(@PathVariable long id, @RequestBody Map<String, Object> body) {
        if (body.get("points") == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "points est obligatoire"));
        }
        double points = ((Number) body.get("points")).doubleValue();
        BigDecimal rawPoints = BigDecimal.valueOf(points).setScale(2, java.math.RoundingMode.HALF_UP);
        String feedback = (String) body.get("feedback");

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT s.*, e.title, e.deadline, e.max_points, st.full_name, st.email, st.phone "
                        + "FROM submission s JOIN exercise e ON e.id = s.exercise_id JOIN student st ON st.id = s.student_id "
                        + "WHERE s.id = ?",
                id);
        if (rows.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Soumission introuvable"));
        }
        Map<String, Object> row = rows.get(0);
        double max = ((BigDecimal) row.get("max_points")).doubleValue();
        BigDecimal maxPoints = BigDecimal.valueOf(max);
        if (rawPoints.signum() < 0 || rawPoints.compareTo(maxPoints) > 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Les points doivent être entre 0 et " + max));
        }

        jdbcTemplate.update("UPDATE submission SET raw_points = ?, feedback = ?, graded_at = now() WHERE id = ?",
                rawPoints, feedback, id);

        java.sql.Date deadlineDate = (java.sql.Date) row.get("deadline");
        LocalDate deadline = deadlineDate == null ? null : deadlineDate.toLocalDate();
        LocalDateTime submittedAt = ((Timestamp) row.get("submitted_at")).toLocalDateTime();
        boolean late = deadline != null && submittedAt.toLocalDate().isAfter(deadline);

        // late penalty: -10% per started day late, capped at -50% (deadline = end of that day).
        // Keep in sync with the 3 other places that compute the grade.
        long daysLate = deadline == null ? 0
                : java.time.temporal.ChronoUnit.DAYS.between(deadline, submittedAt.toLocalDate());
        BigDecimal penaltyPercent = BigDecimal.valueOf(Math.min(Math.max(daysLate, 0) * 10, 50));
        BigDecimal grade = rawPoints.multiply(new BigDecimal("20"))
                .multiply(BigDecimal.valueOf(100).subtract(penaltyPercent))
                .divide(maxPoints.multiply(BigDecimal.valueOf(100)), java.math.MathContext.DECIMAL64)
                .setScale(1, java.math.RoundingMode.HALF_UP);

        // notify the student by email
        String fullName = (String) row.get("full_name");
        String firstName = fullName.split(" ")[0];
        String title = (String) row.get("title");
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom("notes@kilasy.test");
        message.setTo((String) row.get("email"));
        message.setSubject("Kilasy : nouvelle note pour " + title);
        String text = "Bonjour " + firstName + ",\n\n"
                + "Ta note pour « " + title + " » est disponible : " + grade + "/20.\n";
        if (feedback != null && !feedback.isBlank()) {
            text += "\nCommentaire de l'enseignant : " + feedback + "\n";
        }
        text += "\nL'équipe Kilasy";
        message.setText(text);
        mailSender.send(message);
        System.out.println("Email de note envoyé à " + row.get("email"));

        // notify the student by SMS (simulated provider); a failure must not undo the published grade
        String phone = (String) row.get("phone");
        if (phone != null && !phone.isBlank()) {
            String smsText = "Votre note pour « " + title + " » est disponible : "
                    + grade.toPlainString().replace('.', ',') + "/20.";
            try {
                smsSender.send(phone, smsText);
            } catch (RuntimeException ex) {
                System.out.println("SMS non envoyé à " + phone + " : " + ex.getMessage());
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("id", id);
        result.put("rawPoints", rawPoints.doubleValue());
        result.put("maxPoints", max);
        result.put("grade", grade);
        result.put("late", late);
        result.put("feedback", feedback);
        return ResponseEntity.ok(result);
    }
}
