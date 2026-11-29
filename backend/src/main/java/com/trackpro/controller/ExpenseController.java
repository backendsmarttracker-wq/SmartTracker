package com.trackpro.controller;

import com.trackpro.model.Expense;
import com.trackpro.service.FleetService;
import com.trackpro.service.FleetService.ExpenseRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/expenses")
public class ExpenseController {

    private final FleetService fleetService;

    public ExpenseController(FleetService fleetService) {
        this.fleetService = fleetService;
    }

    @GetMapping
    public Page<Expense> list(@PageableDefault(size = 50) Pageable pageable,
            @RequestParam(required = false) java.util.List<UUID> organisationId,
            @RequestParam(defaultValue = "") String search) {
        return fleetService.listExpenses(pageable, organisationId, search.length() > 120 ? search.substring(0, 120) : search);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Expense create(@Valid @RequestBody ExpenseRequest req) {
        return fleetService.createExpense(req);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        fleetService.deleteExpense(id);
    }
    @PutMapping("/{id}")
    public Expense update(@PathVariable UUID id,@Valid @RequestBody ExpenseRequest request) { return fleetService.updateExpense(id,request); }
}
