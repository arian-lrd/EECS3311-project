package ca.yorku.eecs3311.huntassist.presentation.web;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.memory.MemoryInterpreter;
import ca.yorku.eecs3311.huntassist.memory.MemoryLearningService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Controller
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MemoryController {
    private final MemoryService memory;
    private final MemoryInterpreter interpreter;
    private final MemoryLearningService learning;
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    MemoryController(MemoryService memory, MemoryInterpreter interpreter, MemoryLearningService learning) {
        this.memory = memory;
        this.interpreter = interpreter;
        this.learning = learning;
    }

    @ModelAttribute("csrfToken")
    String csrfToken(HttpServletRequest request) {
        return (String) request.getAttribute("csrfToken");
    }

    @GetMapping("/memory")
    String index(Model model) {
        model.addAttribute("libraries", memory.list());
        model.addAttribute("memoryLocation", memory.rootLocation());
        model.addAttribute("learningStatus", learning.status());
        return "memory";
    }

    @GetMapping("/memory/{bugType}")
    String show(@PathVariable String bugType,
                @RequestParam(defaultValue = "") String q,
                @RequestParam(defaultValue = "") String source,
                Model model) {
        index(model);
        var state = memory.read(bugType);
        model.addAttribute("memoryState", state);
        model.addAttribute("q", q);
        model.addAttribute("sourceLinks", sourceLinks(state.sources()));
        model.addAttribute("staleMethodKeys", staleMethods(state));
        if (!q.isBlank()) {
            model.addAttribute("memoryContext", memory.context(bugType, q));
        }
        if (!source.isBlank()) {
            var selected = state.sources().stream().filter(item -> item.id().equals(source))
                    .findFirst().orElseThrow(() -> AppException.notFound("The source was not found in this memory library."));
            model.addAttribute("selectedSource", selected);
            model.addAttribute("sourceContent", memory.sourceContent(bugType, source));
        }
        return "memory";
    }

    @PostMapping("/memory/import")
    String importBundle(@RequestParam MultipartFile file, RedirectAttributes redirect) {
        if (file.isEmpty()) {
            throw AppException.invalid("Select a non-empty memory bundle.");
        }
        try (var input = file.getInputStream()) {
            var state = memory.importBundle(input);
            redirect.addFlashAttribute("notice", "Memory bundle imported. Original sources and revision history are preserved.");
            return route(state.bugType());
        } catch (IOException failure) {
            throw AppException.invalid("The memory bundle could not be read.");
        }
    }

    @PostMapping("/memory/{bugType}/teach")
    String teach(@PathVariable String bugType, @RequestParam String title,
                 @RequestParam String text,
                 @RequestParam(defaultValue = "") String sourceResultId,
                 RedirectAttributes redirect) {
        memory.teach(bugType, title, text, sourceResultId);
        redirect.addFlashAttribute("notice", "Lesson saved. Review and accept it to include it in future memory context.");
        return route(bugType);
    }

    @PostMapping("/memory/teach")
    String teachCategory(@RequestParam String bugType, @RequestParam String title,
                         @RequestParam String text, RedirectAttributes redirect) {
        memory.teach(bugType, title, text, "");
        redirect.addFlashAttribute("notice", "Lesson saved. Open the library and review it to include it in future memory context.");
        return route(memory.read(bugType).bugType());
    }

    @PostMapping("/memory/{bugType}/lessons/{lessonId}/decision")
    String decide(@PathVariable String bugType, @PathVariable String lessonId,
                  @RequestParam String decision, RedirectAttributes redirect) {
        memory.decideLesson(bugType, lessonId, decision);
        redirect.addFlashAttribute("notice", "Lesson decision saved in memory history.");
        return route(bugType);
    }

    @PostMapping("/memory/{bugType}/interpret")
    String interpret(@PathVariable String bugType, @RequestParam(defaultValue = "0") int fromChunk,
                     @RequestParam(defaultValue = "false") boolean savePartial, RedirectAttributes redirect) {
        List<MemoryService.Source> sourceSnapshot;
        List<MemoryService.SourceInput> inputs;
        synchronized (memory) {
            sourceSnapshot = memory.read(bugType).sources();
            inputs = memory.sourceInputs(bugType);
        }
        var result = interpreter.interpret(bugType, inputs, fromChunk);
        boolean save = "INTERPRETED".equals(result.status()) || (savePartial && "PARTIAL".equals(result.status()));
        if (save && !result.methods().isEmpty()) {
            var bundle = new MemoryService.Bundle(1, bugType, List.of(), result.methods());
            synchronized (memory) {
                if (!sourceSnapshot.equals(memory.read(bugType).sources())) {
                    throw AppException.conflict("The original sources changed during interpretation. Run it again so methods reference the current source text.");
                }
                memory.importBundle(new ByteArrayInputStream(json.writeValueAsString(bundle)
                        .getBytes(StandardCharsets.UTF_8)));
            }
            redirect.addFlashAttribute("notice", "PARTIAL".equals(result.status())
                    ? "Methods from successful chunks were saved. This interpretation is incomplete; review the coverage below before continuing."
                    : "The local model’s structured interpretation was saved with source references.");
        }
        redirect.addFlashAttribute("interpretation", result);
        return route(bugType);
    }

    @ExceptionHandler(AppException.class)
    String error(AppException exception, HttpServletResponse response, Model model) {
        response.setStatus(switch (exception.code()) {
            case INVALID -> 400;
            case NOT_FOUND -> 404;
            case REFUSED -> 403;
            case UNAVAILABLE -> 503;
            case CONFLICT, CANCELLED -> 409;
            case FAILED, INTERNAL -> 500;
        });
        model.addAttribute("problem", exception.getMessage());
        return "problem";
    }

    private static String route(String bugType) {
        return "redirect:/memory/" + bugType;
    }

    private static Map<String, String> sourceLinks(List<MemoryService.Source> sources) {
        Map<String, String> links = new HashMap<>();
        for (var source : sources) {
            try {
                URI uri = URI.create(source.url());
                if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                        && uri.getHost() != null && uri.getUserInfo() == null) {
                    links.put(source.id(), uri.toString());
                }
            } catch (IllegalArgumentException | NullPointerException ignored) {
                // Keep unrecognized source references as text instead of clickable links.
            }
        }
        return links;
    }

    private static Set<String> staleMethods(MemoryService.State state) {
        Map<String, String> current = new HashMap<>();
        state.sources().forEach(source -> current.put(source.id(), source.sha256()));
        Set<String> stale = new HashSet<>();
        for (var method : state.methods()) {
            if (method.sourceHashes().entrySet().stream()
                    .anyMatch(entry -> !entry.getValue().equals(current.get(entry.getKey())))) {
                stale.add(method.key());
            }
        }
        return stale;
    }
}
