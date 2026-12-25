package com.caseintake.api;

import com.caseintake.api.ReviewViews.DocumentDetail;
import com.caseintake.api.ReviewViews.DocumentSummary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The documents and their committed extraction outputs. Read-only: there is no other method. */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final ReviewData data;

    public DocumentController(ReviewData data) {
        this.data = data;
    }

    /** Every document: id, title, number of cases, flags, and the state of its output and recording. */
    @GetMapping
    public List<DocumentSummary> list() {
        return data.list();
    }

    /** The document text, its output as committed, and what is known about that output. 404 if no such document. */
    @GetMapping("/{id}")
    public DocumentDetail document(@PathVariable String id) {
        return data.document(id);
    }
}
