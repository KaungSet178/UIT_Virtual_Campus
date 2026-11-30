package com.kaung.uit_virtual_campus.controller;

import com.kaung.uit_virtual_campus.dto.TimetableImportResult;
import com.kaung.uit_virtual_campus.service.TimetableImportService;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Reads a timetable photo/PDF and returns the classes found. Does not save anything. */
@RestController
@RequestMapping("/api/admin/timetable-import")
@PreAuthorize("hasRole('ADMIN')")
public class AdminTimetableImportController {

    private final TimetableImportService timetableImportService;

    public AdminTimetableImportController(TimetableImportService timetableImportService) {
        this.timetableImportService = timetableImportService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TimetableImportResult read(@RequestParam("file") MultipartFile file) {
        return timetableImportService.readTimetable(file);
    }
}
