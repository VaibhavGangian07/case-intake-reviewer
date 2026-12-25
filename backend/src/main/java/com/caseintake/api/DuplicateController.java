package com.caseintake.api;

import com.caseintake.api.ReviewViews.Duplicates;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The duplicate groups the pipeline found, with the comparison behind each. Read-only: there is no other method. */
@RestController
@RequestMapping("/api/duplicates")
public class DuplicateController {

    private final ReviewData data;

    public DuplicateController(ReviewData data) {
        this.data = data;
    }

    /** {@code out/duplicates.json} and how each pair of its documents compares; {@code missing} when there is none. */
    @GetMapping
    public Duplicates duplicates() {
        return data.duplicates();
    }
}
