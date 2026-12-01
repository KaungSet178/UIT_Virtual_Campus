package com.kaung.uit_virtual_campus.controller;

import com.kaung.uit_virtual_campus.dto.SubjectCreateRequest;
import com.kaung.uit_virtual_campus.dto.SubjectResponse;
import com.kaung.uit_virtual_campus.service.SubjectService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** Lets admins add subjects, e.g. ones found by the timetable photo import. */
@RestController
@RequestMapping("/api/admin/subjects")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSubjectController {

    private final SubjectService subjectService;

    public AdminSubjectController(SubjectService subjectService) {
        this.subjectService = subjectService;
    }

    @PostMapping
    public ResponseEntity<SubjectResponse> createSubject(@Valid @RequestBody SubjectCreateRequest request) {
        SubjectResponse response = subjectService.createSubject(request);
        return ResponseEntity
                .created(URI.create("/api/subjects/" + response.subjectId()))
                .body(response);
    }
}
