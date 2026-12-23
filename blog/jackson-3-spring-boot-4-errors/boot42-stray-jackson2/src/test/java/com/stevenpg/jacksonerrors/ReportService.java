package com.stevenpg.jacksonerrors;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

@Service
class ReportService {

    private final ObjectMapper objectMapper;

    ReportService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }
}
