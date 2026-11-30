package com.kaung.uit_virtual_campus.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.Base64PdfSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.DocumentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import com.anthropic.models.messages.TextBlockParam;
import com.kaung.uit_virtual_campus.dto.TimetableImportResult;
import com.kaung.uit_virtual_campus.entity.Room;
import com.kaung.uit_virtual_campus.entity.Subject;
import com.kaung.uit_virtual_campus.exception.ServiceUnavailableException;
import com.kaung.uit_virtual_campus.repository.RoomRepository;
import com.kaung.uit_virtual_campus.repository.SubjectRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Reads a photo or PDF of a printed timetable with Claude and returns the
 * classes it found. Read-only: the admin reviews the result in the week grid
 * and saves from there, so a misread can never change the timetable by itself.
 */
@Service
public class TimetableImportService {

    private static final Logger log = LoggerFactory.getLogger(TimetableImportService.class);

    private static final Map<String, Base64ImageSource.MediaType> IMAGE_TYPES = Map.of(
            "image/jpeg", Base64ImageSource.MediaType.IMAGE_JPEG,
            "image/png", Base64ImageSource.MediaType.IMAGE_PNG,
            "image/webp", Base64ImageSource.MediaType.IMAGE_WEBP,
            "image/gif", Base64ImageSource.MediaType.IMAGE_GIF
    );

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

            Rooms: copy the number exactly from the room list below (e.g. "Rm 2-31" or "R-231"
            means room 231 if that exists). If none matches or no room is shown, mark uncertain.

            Never invent classes. If part of the image is unreadable, skip it and say so in warnings.
            Mark an entry uncertain whenever you had to guess anything, and say what in `note`.
            """;

    private final SubjectRepository subjectRepository;
    private final RoomRepository roomRepository;
    private final String model;
    private volatile AnthropicClient client;

    public TimetableImportService(
            SubjectRepository subjectRepository,
            RoomRepository roomRepository,
            @Value("${app.ai.timetable-import.model}") String model
    ) {
        this.subjectRepository = subjectRepository;
        this.roomRepository = roomRepository;
        this.model = model;
    }

    @Transactional(readOnly = true)
    public TimetableImportResult readTimetable(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose a photo or PDF of the timetable.");
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        boolean isPdf = contentType.equals("application/pdf");
        if (!isPdf && !IMAGE_TYPES.containsKey(contentType)) {
            throw new IllegalArgumentException("Upload a JPG, PNG, WebP or GIF image, or a PDF.");
        }

        String data;
        try {
            data = Base64.getEncoder().encodeToString(file.getBytes());
        } catch (IOException e) {
            throw new IllegalArgumentException("The uploaded file could not be read.");
        }

        ContentBlockParam source = isPdf
                ? ContentBlockParam.ofDocument(DocumentBlockParam.builder()
                        .source(Base64PdfSource.builder().data(data).build())
                        .build())
                : ContentBlockParam.ofImage(ImageBlockParam.builder()
                        .source(Base64ImageSource.builder()
                                .data(data)
                                .mediaType(IMAGE_TYPES.get(contentType))
                                .build())
                        .build());

        StructuredMessageCreateParams<TimetableImportResult> params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(INSTRUCTIONS + "\n" + referenceLists())
                .outputConfig(TimetableImportResult.class)
                .addUserMessageOfContentBlockParams(List.of(
                        source,
                        ContentBlockParam.ofText(TextBlockParam.builder()
                                .text("List every class in this timetable.")
                                .build())))
                // If the model declines (rare for timetables), retry once on a fallback model
                // chosen by the API instead of failing the import.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build();

        StructuredMessage<TimetableImportResult> response;
        try {
            response = client().messages().create(params);
        } catch (AnthropicServiceException e) {
            log.warn("Timetable import call failed: status={} type={}", e.statusCode(), e.errorType().orElse(null));
            throw new ServiceUnavailableException("The timetable reader is unavailable right now. Try again in a minute.");
        }

        if (response.stopReason().map(StopReason.REFUSAL::equals).orElse(false)) {
            throw new IllegalArgumentException("This file couldn't be read as a timetable. Try a clearer photo.");
        }
        if (response.stopReason().map(StopReason.MAX_TOKENS::equals).orElse(false)) {
            throw new IllegalArgumentException("That timetable is too large to read at once. Upload one section's timetable at a time.");
        }

        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(typed -> typed.text())
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No classes could be read from that file."));
    }

    /** Real subject codes and room numbers so Claude can match the photo's abbreviations. */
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

    /** Created on first use so the app still starts (and everything else works) without a key. */
    private AnthropicClient client() {
        AnthropicClient current = client;
        if (current != null) {
            return current;
        }
        String key = System.getenv("ANTHROPIC_API_KEY");
        if (key == null || key.isBlank()) {
            throw new ServiceUnavailableException(
                    "Timetable photo import isn't set up yet: the server has no ANTHROPIC_API_KEY.");
        }
        synchronized (this) {
            if (client == null) {
                client = AnthropicOkHttpClient.fromEnv();
            }
            return client;
        }
    }
}
