package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.application.AppException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the same private, bounded session file for advanced commands and conversational scans. */
final class SessionHeaderFile {
    private SessionHeaderFile() {}

    static Map<String,String> read(Path file) {
        if (file == null) return Map.of();
        if (!Files.isRegularFile(file)) throw AppException.invalid("Choose an existing session header file.");
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(32_769);
            if (bytes.length > 32_768) throw AppException.invalid("The session header file may contain up to 32 KiB.");
            var json = JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
            var node = json.readTree(bytes);
            if (node == null || !node.isObject()) {
                throw AppException.invalid("Use a JSON object with Cookie and/or Authorization strings.");
            }
            Map<String,String> headers = new LinkedHashMap<>();
            for (var entry : node.properties()) {
                String name = entry.getKey();
                if (!(name.equalsIgnoreCase("Cookie") || name.equalsIgnoreCase("Authorization"))
                        || !entry.getValue().isString()) {
                    throw AppException.invalid("Only Cookie and Authorization strings are supported for session headers.");
                }
                String normalized = name.equalsIgnoreCase("Cookie") ? "Cookie" : "Authorization";
                if (headers.putIfAbsent(normalized, entry.getValue().asString()) != null) {
                    throw AppException.invalid("Provide each session header only once.");
                }
            }
            return Map.copyOf(headers);
        } catch (IOException | tools.jackson.core.JacksonException failure) {
            throw AppException.invalid("The session header file could not be read as JSON.");
        }
    }
}
