package com.kaung.uit_virtual_campus.dto;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * What Claude read from a timetable photo. Also used as the structured-output
 * schema sent to Claude, so the descriptions below are instructions to it.
 * Nothing here is saved: the admin reviews it in the week grid first.
 */
public record TimetableImportResult(
        @JsonPropertyDescription("The class/section the timetable is for, exactly as written (e.g. 'First Year Section A'), or empty if not shown.")
        String groupLabel,
        @JsonPropertyDescription("One entry per class per period. A class spanning two periods is two entries.")
        List<ImportedClass> classes,
        @JsonPropertyDescription("Anything the admin should know: unreadable areas, cells that don't fit a period, a second timetable in the photo, etc. Empty if none.")
        List<String> warnings
) {

    public record ImportedClass(
            @JsonPropertyDescription("ISO weekday: 1=Monday, 2=Tuesday, 3=Wednesday, 4=Thursday, 5=Friday, 6=Saturday.")
            int dayOfWeek,
            @JsonPropertyDescription("UIT period number 1-6 (see the period table in the instructions).")
            int period,
            @JsonPropertyDescription("Subject code copied exactly from the provided subject list, or what is written if nothing in the list matches.")
            String subjectCode,
            @JsonPropertyDescription("Room number copied exactly from the provided room list, or what is written if nothing matches. Empty if no room is shown.")
            String roomNumber,
            @JsonPropertyDescription("The cell's text exactly as it appears in the image.")
            String rawText,
            @JsonPropertyDescription("True if any part of this entry is a guess: blurry text, a subject or room not in the lists, or an unclear day/period.")
            boolean uncertain,
            @JsonPropertyDescription("When uncertain, a short reason for the admin, e.g. \"Read 'Rm 2-31', assumed room 231\". Empty otherwise.")
            String note
    ) {
    }
}
