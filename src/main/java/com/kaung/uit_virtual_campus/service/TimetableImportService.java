package com.kaung.uit_virtual_campus.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kaung.uit_virtual_campus.dto.TimetableImportResult;
import com.kaung.uit_virtual_campus.entity.Room;
import com.kaung.uit_virtual_campus.entity.Subject;
import com.kaung.uit_virtual_campus.exception.ServiceUnavailableException;
import com.kaung.uit_virtual_campus.repository.RoomRepository;
import com.kaung.uit_virtual_campus.repository.SubjectRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads a photo or PDF of a printed timetable with Google Gemini and returns
 * the classes it found. Read-only: the admin reviews the result in the week
 * grid and saves from there, so a misread can never change the timetable by itself.
 */
@Service
public class TimetableImportService {

    private static final Logger log = LoggerFactory.getLogger(TimetableImportService.class);

    private static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent";

    private static final Set<String> ACCEPTED_TYPES = Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif", "application/pdf");

    private static final String INSTRUCTIONS = """
            You read printed university class timetables (photos, scans or PDFs) for the
            University of Information Technology (UIT), Yangon, and list every class in them.

            UIT teaching periods:
              Period 1  08:30-09:30
              Period 2  09:40-10:40
              Period 3  10:50-11:50
              (lunch)
              Period 4  12:40-13:40
              Period 5  13:50-14:50
              Period 6  15:00-16:00
            Map each cell to the period whose time matches. Ignore lunch/break rows and empty cells.
            If a class spans two periods (merged cell), return one entry for each period.

            Subjects: copy the code exactly from the subject list below. Timetables often
            abbreviate or format codes differently (e.g. "CST 2101", "CST-2101", "C++"); pick the
            listed subject that clearly matches. If none clearly matches, return what is written
            and mark the entry uncertain.

            Rooms: UIT timetables usually print the room on its own line under the subject code,
            as "Room (321)". Return just the room number from the room list below ("321"), not
            "Room (321)". Other spellings mean the same: "Rm 2-31" or "R-231" is room 231 if
            that exists. If none matches or no room is shown, mark uncertain.

            Subject codes may carry a session-type suffix such as "(L)" or "(TDA)", e.g.
            "BIS-9322(L)". Return the code without it ("BIS-9322").

            Never invent classes. If part of the image is unreadable, skip it and say so in warnings.
            Mark an entry uncertain whenever you had to guess anything, and say what in `note`.
            """;

    /** Gemini response schema (OpenAPI subset). The descriptions are instructions to the model. */
    private static final Map<String, Object> RESPONSE_SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of(
                    "groupLabel", field("STRING", "The class/section the timetable is for, exactly as written (e.g. 'First Year Section A'), or empty if not shown."),
                    "classes", Map.of(
                            "type", "ARRAY",
                            "description", "One entry per class per period. A class spanning two periods is two entries.",
                            "items", Map.of(
                                    "type", "OBJECT",
                                    "properties", Map.of(
                                            "dayOfWeek", field("INTEGER", "ISO weekday: 1=Monday, 2=Tuesday, 3=Wednesday, 4=Thursday, 5=Friday, 6=Saturday."),
                                            "period", field("INTEGER", "UIT period number 1-6 (see the period table in the instructions)."),
                                            "subjectCode", field("STRING", "Subject code copied exactly from the provided subject list, or what is written if nothing in the list matches."),
                                            "roomNumber", field("STRING", "Room number copied exactly from the provided room list, or what is written if nothing matches. Empty if no room is shown."),
                                            "rawText", field("STRING", "The cell's text exactly as it appears in the image."),
                                            "uncertain", field("BOOLEAN", "True if any part of this entry is a guess: blurry text, a subject or room not in the lists, or an unclear day/period."),
                                            "note", field("STRING", "When uncertain, a short reason for the admin, e.g. \"Read 'Rm 2-31', assumed room 231\". Empty otherwise.")
                                    ),
                                    "required", List.of("dayOfWeek", "period", "subjectCode", "roomNumber", "rawText", "uncertain", "note"),
                                    "propertyOrdering", List.of("dayOfWeek", "period", "subjectCode", "roomNumber", "rawText", "uncertain", "note")
                            )
                    ),
                    "warnings", Map.of(
                            "type", "ARRAY",
                            "description", "Anything the admin should know: unreadable areas, cells that don't fit a period, a second timetable in the photo, etc. Empty if none.",
                            "items", Map.of("type", "STRING")
                    )
            ),
            "required", List.of("groupLabel", "classes", "warnings"),
            "propertyOrdering", List.of("groupLabel", "classes", "warnings")
    );

    private final SubjectRepository subjectRepository;
    private final RoomRepository roomRepository;
    private final ObjectMapper objectMapper;
    private final String model;
    private final List<String> fallbackModels;
    private final RestClient http;

    public TimetableImportService(
            SubjectRepository subjectRepository,
            RoomRepository roomRepository,
            ObjectMapper objectMapper,
            @Value("${app.ai.timetable-import.model}") String model,
            @Value("${app.ai.timetable-import.fallback-models:gemini-flash-lite-latest,gemini-2.5-flash}") String fallbackModels
    ) {
        this.subjectRepository = subjectRepository;
        this.roomRepository = roomRepository;
        this.objectMapper = objectMapper;
        this.model = model;
        this.fallbackModels = fallbackModels == null ? List.of() : java.util.Arrays.stream(fallbackModels.split(","))
                .map(String::trim)
                .filter(m -> !m.isEmpty() && !m.equals(model))
                .distinct()
                .toList();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(15));
        requestFactory.setReadTimeout(Duration.ofSeconds(150));
        this.http = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Transactional(readOnly = true)
    public TimetableImportResult readTimetable(MultipartFile file) {
        String apiKey = System.getenv("GEMINI_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            throw new ServiceUnavailableException(
                    "Timetable photo import isn't set up yet: the server has no GEMINI_API_KEY.");
        }
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose a photo or PDF of the timetable.");
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (!ACCEPTED_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("Upload a JPG, PNG, WebP or GIF image, or a PDF.");
        }

        String data;
        try {
            data = Base64.getEncoder().encodeToString(file.getBytes());
        } catch (IOException e) {
            throw new IllegalArgumentException("The uploaded file could not be read.");
        }

        Map<String, Object> request = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTIONS + "\n" + referenceLists()))),
                "contents", List.of(Map.of(
                        "role", "user",
                        "parts", List.of(
                                Map.of("inlineData", Map.of("mimeType", contentType, "data", data)),
                                Map.of("text", "List every class in this timetable.")))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseSchema", RESPONSE_SCHEMA,
                        "temperature", 0,
                        "maxOutputTokens", 16000)
        );

        // Try the configured model, retrying once if Gemini is overloaded (503/500).
        // Different models have separate capacity and free-tier quotas, so a busy
        // or rate-limited model is followed by lighter ones instead of failing.
        List<String> models = new java.util.ArrayList<>(List.of(model, model));
        models.addAll(fallbackModels);
        JsonNode response = null;
        String usedModel = model;
        boolean sawBusy = false;
        for (int attempt = 0; attempt < models.size(); attempt++) {
            usedModel = models.get(attempt);
            try {
                // Read as text and parse ourselves: Gemini sometimes labels its JSON reply
                // application/octet-stream, which Spring won't convert to JSON directly.
                String body = http.post()
                        .uri(GEMINI_URL, usedModel)
                        .header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(String.class);
                response = parseGeminiResponse(body);
                break;
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                log.warn("Timetable import call failed: model={} status={} body={}", usedModel, status,
                        abbreviate(e.getResponseBodyAsString()));
                boolean overloaded = status == 503 || status == 500;
                sawBusy |= overloaded || status == 429;
                boolean hasNext = attempt < models.size() - 1;
                // A fallback that doesn't exist (404) or a used-up quota (429) just moves on.
                boolean tryNext = overloaded || status == 429 || (status == 404 && attempt >= 2);
                if (tryNext && hasNext) {
                    if (status == 429 && attempt == 0 && models.size() > 2) {
                        attempt++; // retrying the same rate-limited model won't help
                    }
                    pause(attempt == 0 ? 2000 : 500);
                    continue;
                }
                if (status == 429 || (status == 404 && attempt >= 2 && sawBusy)) {
                    if (status == 404) {
                        throw new ServiceUnavailableException(
                                "Gemini is overloaded right now (it's on Google's side). Try again in a few minutes.");
                    }
                    throw new ServiceUnavailableException(
                            "The timetable reader is busy (free-tier limit reached). Try again in a minute.");
                }
                if (overloaded) {
                    throw new ServiceUnavailableException(
                            "Gemini is overloaded right now (it's on Google's side). Try again in a few minutes.");
                }
                // Admin-only endpoint: show Gemini's own reason (bad model name, invalid key,
                // API not enabled...) so it can be fixed without digging through server logs.
                throw new ServiceUnavailableException("The timetable reader returned an error (" + status
                        + " from Gemini, model \"" + usedModel + "\"): " + geminiErrorMessage(e.getResponseBodyAsString()));
            } catch (RestClientException e) {
                log.warn("Timetable import call failed: {}", e.getMessage());
                throw new ServiceUnavailableException("Couldn't reach the timetable reader (" + abbreviate(e.getMessage())
                        + "). Try again in a minute.");
            }
        }

        if (response == null) {
            throw new IllegalArgumentException("No classes could be read from that file.");
        }
        if (response.path("promptFeedback").hasNonNull("blockReason")) {
            throw new IllegalArgumentException("This file couldn't be read as a timetable. Try a clearer photo.");
        }
        JsonNode candidate = response.path("candidates").path(0);
        String finishReason = candidate.path("finishReason").asText("");
        if (finishReason.equals("MAX_TOKENS")) {
            throw new IllegalArgumentException("That timetable is too large to read at once. Upload one section's timetable at a time.");
        }
        if (!finishReason.isEmpty() && !finishReason.equals("STOP")) {
            log.warn("Timetable import stopped early: finishReason={}", finishReason);
            throw new IllegalArgumentException("This file couldn't be read as a timetable. Try a clearer photo.");
        }

        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            // Skip the model's thinking summary if one is returned; keep only the answer.
            if (!part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asText(""));
            }
        }
        if (text.isEmpty()) {
            throw new IllegalArgumentException("No classes could be read from that file.");
        }
        try {
            TimetableImportResult result = objectMapper.readValue(text.toString(), TimetableImportResult.class);
            if (usedModel.equals(model)) {
                return result;
            }
            List<String> warnings = new java.util.ArrayList<>(result.warnings());
            warnings.add("Read with " + usedModel + " because " + model + " was overloaded.");
            return new TimetableImportResult(result.groupLabel(), result.classes(), warnings);
        } catch (JsonProcessingException e) {
            log.warn("Timetable import returned unreadable JSON: {}", abbreviate(text.toString()));
            throw new IllegalArgumentException("The timetable couldn't be read. Try again or use a clearer photo.");
        }
    }

    /** Real subject codes and room numbers so the model can match the photo's abbreviations. */
    private String referenceLists() {
        List<Subject> subjects = subjectRepository.findAllByOrderBySubjectCodeAsc();
        List<Room> rooms = roomRepository.findAllWithHierarchy();
        String subjectList = subjects.stream()
                .map(s -> s.getSubjectCode() + " - " + s.getSubjectName())
                .collect(Collectors.joining("\n"));
        String roomList = rooms.stream()
                .map(r -> r.getRoomName() == null || r.getRoomName().isBlank()
                        ? r.getRoomNumber()
                        : r.getRoomNumber() + " (" + r.getRoomName() + ")")
                .sorted()
                .collect(Collectors.joining("\n"));
        return "Subject list:\n" + subjectList + "\n\nRoom list:\n" + roomList;
    }

    private static Map<String, Object> field(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    /** Gemini errors look like {"error": {"code": 404, "message": "...", "status": "NOT_FOUND"}}. */
    private String geminiErrorMessage(String body) {
        try {
            String message = objectMapper.readTree(body).path("error").path("message").asText("");
            if (!message.isBlank()) {
                return message.length() <= 300 ? message : message.substring(0, 300) + "…";
            }
        } catch (JsonProcessingException | IllegalArgumentException ignored) {
            // fall through to the raw body
        }
        String raw = body == null || body.isBlank() ? "no details" : body;
        return raw.length() <= 300 ? raw : raw.substring(0, 300) + "…";
    }

    private JsonNode parseGeminiResponse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            log.warn("Timetable import got a non-JSON reply: {}", abbreviate(body));
            throw new ServiceUnavailableException("The timetable reader sent back an unreadable reply. Try again in a minute.");
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String abbreviate(String value) {
        return value == null || value.length() <= 500 ? value : value.substring(0, 500) + "…";
    }
}
