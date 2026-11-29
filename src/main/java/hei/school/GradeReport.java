package hei.school;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Grade transcript of a student.
 */
@Component
public class GradeReport {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    public Map<String, Object> build(long studentId) {
        List<Map<String, Object>> students = jdbcTemplate.queryForList("SELECT * FROM student WHERE id = ?", studentId);
        if (students.isEmpty()) {
            return null;
        }
        Map<String, Object> student = students.get(0);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT e.title, e.deadline, e.duration_minutes, e.max_points, s.id AS submission_id, s.submitted_at, "
                        + "s.raw_points, s.feedback, es.started_at "
                        + "FROM exercise e LEFT JOIN submission s ON s.exercise_id = e.id AND s.student_id = ? "
                        + "LEFT JOIN exercise_start es ON es.exercise_id = e.id AND es.student_id = ? "
                        + "ORDER BY e.deadline, e.id",
                studentId, studentId);

        List<Map<String, Object>> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        int graded = 0;
        for (Map<String, Object> row : rows) {
            Map<String, Object> line = new LinkedHashMap<>();
            Date deadlineDate = (Date) row.get("deadline");
            LocalDate deadline = deadlineDate == null ? null : deadlineDate.toLocalDate();
            Integer durationMinutes = (Integer) row.get("duration_minutes");
            line.put("exercise", row.get("title"));
            line.put("deadline", deadline);
            if (durationMinutes != null) {
                line.put("durationMinutes", durationMinutes);
            }

            if (row.get("submission_id") == null) {
                if (deadline != null && deadline.isBefore(LocalDate.now())) {
                    line.put("status", "NON RENDU");
                } else {
                    line.put("status", "À RENDRE");
                }
                if (durationMinutes != null) {
                    line.put("timeUsedMinutes", null);
                    line.put("timeUsed", null);
                }
                line.put("grade", null);
            } else {
                LocalDateTime submittedAt = ((Timestamp) row.get("submitted_at")).toLocalDateTime();
                line.put("submittedAt", submittedAt);
                line.put("late", deadline != null && submittedAt.toLocalDate().isAfter(deadline));
                if (durationMinutes != null) {
                    Timestamp started = (Timestamp) row.get("started_at");
                    if (started == null) {
                        line.put("timeUsedMinutes", null);
                        line.put("timeUsed", null);
                    } else {
                        Duration used = Duration.between(started.toLocalDateTime(), submittedAt);
                        line.put("timeUsedMinutes", used.toMinutes());
                        line.put("timeUsed", (used.getSeconds() / 60) + " min " + (used.getSeconds() % 60) + " s");
                    }
                }
                if (row.get("raw_points") == null) {
                    line.put("status", "EN ATTENTE DE CORRECTION");
                    line.put("grade", null);
                } else {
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
                    line.put("status", "CORRIGÉ");
                    line.put("grade", grade);
                    line.put("feedback", row.get("feedback"));
                    total = total.add(grade);
                    graded++;
                }
            }
            lines.add(line);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("reference", student.get("reference"));
        report.put("student", student.get("full_name"));
        report.put("email", student.get("email"));
        report.put("cohort", student.get("cohort"));
        report.put("exercises", lines);
        report.put("average", graded == 0 ? null : total.divide(new BigDecimal(graded), 2, RoundingMode.HALF_UP));
        return report;
    }
}
