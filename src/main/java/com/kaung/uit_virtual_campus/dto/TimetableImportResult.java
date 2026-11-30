package com.kaung.uit_virtual_campus.dto;

import java.util.List;

/**
 * What the AI reader found in a timetable photo. Nothing here is saved: the
 * admin reviews it in the week grid first. The schema the reader must follow
 * (with a description of each field) is in TimetableImportService.
 */
public record TimetableImportResult(
        String groupLabel,
        List<ImportedClass> classes,
        List<String> warnings
) {

    public TimetableImportResult {
        classes = classes == null ? List.of() : classes;
        warnings = warnings == null ? List.of() : warnings;
    }

    public record ImportedClass(
            int dayOfWeek,
            int period,
            String subjectCode,
            String roomNumber,
            String rawText,
            boolean uncertain,
            String note
    ) {
    }
}
