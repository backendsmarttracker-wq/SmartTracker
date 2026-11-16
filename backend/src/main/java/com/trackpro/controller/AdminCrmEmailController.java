package com.trackpro.controller;

import com.trackpro.dto.admin.CrmEmailDtos.ComposeRequest;
import com.trackpro.dto.admin.CrmEmailDtos.ReplyRequest;
import com.trackpro.dto.admin.CrmEmailDtos.ThreadDto;
import com.trackpro.dto.admin.CrmEmailDtos.ThreadSummaryDto;
import com.trackpro.service.CrmEmailService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/crm/emails")
public class AdminCrmEmailController {
    private final CrmEmailService service;

    public AdminCrmEmailController(CrmEmailService service) { this.service = service; }

    @GetMapping
    public Page<ThreadSummaryDto> list(@RequestParam(defaultValue = "") String query,
            @PageableDefault(size = 50, sort = "latestMessageAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.list(query, pageable);
    }

    @GetMapping("/{id}")
    public ThreadDto get(@PathVariable UUID id) { return service.get(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ThreadDto compose(@Valid @RequestBody ComposeRequest request) { return service.compose(request); }

    @PostMapping("/{id}/reply")
    public ThreadDto reply(@PathVariable UUID id, @Valid @RequestBody ReplyRequest request) {
        return service.reply(id, request);
    }
}
