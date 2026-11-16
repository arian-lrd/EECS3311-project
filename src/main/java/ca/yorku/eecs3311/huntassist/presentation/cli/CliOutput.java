package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.review.TemplateSourceReviewService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class CliOutput {
    enum Format { TABLE, JSON }

    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final PrintWriter out;
    private final PrintWriter err;

    CliOutput(PrintWriter out, PrintWriter err) {
        this.out = out;
        this.err = err;
    }

    void success(String command, Format format, Object data) {
        if (format == Format.JSON) {
            envelope(command, "ok", data, List.of());
        } else if (data instanceof TemplateSourceReviewService.Report report) {
            printSourceReview(report);
        } else if (data instanceof TestingService.Plan plan) {
            printTestPlan(plan);
        } else if (data instanceof TestingService.Run run) {
            printTestRun(run);
        } else {
            JsonNode value = json.valueToTree(data);
            if (value.isArray()) {
                printRows(value);
            } else if (value.isObject()) {
                value.properties().forEach(entry -> out.printf("%-18s %s%n", entry.getKey(), cell(entry.getValue())));
            } else {
                out.println(cell(value));
            }
        }
        out.flush();
    }

    private void printSourceReview(TemplateSourceReviewService.Report report) {
        String filename = printable(report.filename());
        out.println("Source review for " + filename);
        if (report.findings().isEmpty()) {
            out.println("No matching unescaped output patterns found.");
            return;
        }
        for (var finding : report.findings()) {
            out.printf("%n%s:%d:%d  %s [%s]%n", filename, finding.line(), finding.column(),
                    finding.title(), finding.ruleId());
            out.println(finding.detail());
            out.println("Suggested fix: " + finding.remediation());
        }
        if (report.omittedFindings() > 0) {
            out.printf("%nAdditional findings omitted: %d%n", report.omittedFindings());
        }
    }

    private void printTestPlan(TestingService.Plan plan) {
        out.println("Saved test plan " + plan.id());
        out.println("Target: " + printable(plan.url()));
        out.println("Input: " + printable(plan.location() + " " + plan.parameter()));
        out.println("Context: " + printable(plan.contextHint()));
        out.println("Memory: " + printable(plan.bugType()) + " revision " + plan.memoryRevision());
        out.println("Planner: " + printable(plan.plannerStatus()));
        out.println("Planner meaning: " + printable(plannerMeaning(plan.plannerStatus())));
        out.println("Request limit: " + plan.maxRequests());
        plan.warnings().forEach(warning -> out.println("Note: " + printable(warning)));
        for (var probe : plan.probes()) {
            out.printf("%n%s [%s] %s%n", printable(probe.id()), printable(probe.context()), printable(probe.title()));
            out.println("Origin: " + printable(probe.origin()));
            out.println("Why: " + printable(probe.rationale()));
            out.println("Template: " + printable(probe.payloadTemplate()));
            out.println("Memory references: " + printable(String.join(", ", probe.referenceIds())));
            out.println("Recipe fingerprint: " + printable(probe.recipeFingerprint()));
            out.println("Canonical recipe: " + printable(probe.recipeSpec()));
        }
        if (!plan.references().isEmpty()) out.println("\nMemory provenance:");
        for (var reference : plan.references()) {
            out.println(printable(reference.id()) + " [" + printable(reference.kind()) + "] " + printable(reference.title()));
            for (String source : reference.sourceIds()) {
                out.println("  Source: " + printable(source) + "  SHA-256: "
                        + printable(reference.sourceHashes().getOrDefault(source, "not recorded")));
            }
        }
        out.println("\nNo website requests have been sent by planning.");
        out.println("Run after reviewing: test run --project " + plan.projectId() + " --plan " + plan.id());
    }

    private static String plannerMeaning(String status) {
        return switch (status) {
            case "MODEL_COMPILED" -> "The local model proposed recipes from cited memory; Java validated and rendered every executable preview.";
            case "MODEL_PARTIAL" -> "Java retained valid model recipes and reported techniques or records that could not be used.";
            case "MEMORY_RULES_MODEL_DISABLED" -> "No local planning model was configured; Java used a limited memory-matched fallback set.";
            case "MEMORY_RULES_MODEL_UNAVAILABLE" -> "The configured local model could not be reached; Java used a limited fallback set.";
            case "MEMORY_RULES_MODEL_INVALID" -> "The local model response did not satisfy the recipe contract; Java used a limited fallback set.";
            default -> "Review the saved planner status and every exact preview before running.";
        };
    }

    private void printTestRun(TestingService.Run run) {
        out.println("Test run " + run.id() + " [" + printable(run.status()) + "]");
        out.println("Plan: " + run.planId());
        out.println("Started: " + run.startedAt() + "  Finished: " + run.finishedAt());
        for (var outcome : run.outcomes()) {
            out.printf("%n%s [%s]%n", printable(outcome.title()), printable(outcome.outcome()));
            out.println("Request: " + printable(outcome.requestUrl()));
            out.println("HTTP: " + outcome.httpStatus() + "  Reflection: " + outcome.reflected()
                    + "  Unique browser proof: " + outcome.executed());
            out.println("Requests attempted: " + outcome.requestCount() + "  Blocked: " + outcome.blockedRequests());
            if (!outcome.responseExcerpt().isEmpty()) out.println("Response: " + printable(outcome.responseExcerpt()));
            if (!outcome.domExcerpt().isEmpty()) out.println("DOM: " + printable(outcome.domExcerpt()));
            outcome.diagnostics().forEach(note -> out.println("Observation: " + printable(note)));
        }
        run.warnings().forEach(warning -> out.println("Note: " + printable(warning)));
        if (run.lessonId() != null && !run.lessonId().isEmpty()) out.println("Draft memory lesson: " + printable(run.lessonId()));
        out.println("A reflection alone is a lead. No observed execution does not establish that the page is safe.");
    }

    void error(String command, Format format, int code, String message) {
        if (format == Format.JSON) {
            envelope(command, "error", null, List.of(Map.of("code", code, "message", message)));
        }
        err.println(message);
        err.flush();
    }

    void progress(String message) {
        err.println(message);
        err.flush();
    }

    private void envelope(String command, String status, Object data, List<?> errors) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schemaVersion", 1);
        result.put("command", command);
        result.put("status", status);
        result.put("data", data);
        result.put("warnings", List.of());
        result.put("errors", errors);
        out.println(json.writeValueAsString(result));
        out.flush();
    }

    private void printRows(JsonNode rows) {
        if (rows.isEmpty()) {
            out.println("No records.");
            return;
        }
        JsonNode first = rows.get(0);
        if (!first.isObject()) {
            rows.forEach(row -> out.println(cell(row)));
            return;
        }
        List<String> columns = new ArrayList<>(first.propertyNames());
        List<List<String>> values = new ArrayList<>();
        for (JsonNode row : rows) {
            values.add(columns.stream().map(column -> cell(row.path(column))).toList());
        }
        int[] widths = columns.stream().mapToInt(String::length).toArray();
        for (List<String> row : values) {
            for (int i = 0; i < row.size(); i++) {
                widths[i] = Math.max(widths[i], Math.min(48, row.get(i).length()));
            }
        }
        printRow(columns, widths);
        values.forEach(row -> printRow(row, widths));
    }

    private void printRow(List<String> values, int[] widths) {
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            if (value.length() > widths[i]) {
                int end = Math.min(widths[i] - 1, value.length());
                if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) {
                    end--;
                }
                value = value.substring(0, end) + "…";
            }
            if (i > 0) {
                out.print("  ");
            }
            out.printf("%-" + widths[i] + "s", value);
        }
        out.println();
    }

    private static String cell(JsonNode node) {
        if (node.isNull() || node.isMissingNode()) {
            return "—";
        }
        return printable(node.isString() ? node.asString() : node.toString());
    }

    private static String printable(String text) {
        return text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ");
    }
}
