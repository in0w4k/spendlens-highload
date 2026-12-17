package com.spendlens.expense.controller;

import com.spendlens.expense.dto.CreateExpenseRequest;
import com.spendlens.expense.dto.EncodingBenchmarkResponse;
import com.spendlens.expense.dto.ExpenseAnalyticsResponse;
import com.spendlens.expense.dto.ExpenseResponse;
import com.spendlens.expense.dto.IdempotentExpenseResult;
import com.spendlens.expense.dto.OutboxStatusResponse;
import com.spendlens.expense.dto.SmartInputRequest;
import com.spendlens.expense.dto.SmartInputResponse;
import com.spendlens.expense.service.ExpenseAnalyticsService;
import com.spendlens.expense.service.ExpenseAppService;
import com.spendlens.expense.service.OutboxRelayService;
import com.spendlens.expense.service.SmartInputRouterService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1/expenses")
public class ExpenseController {

    private static final MediaType PROTOBUF_MEDIA_TYPE = MediaType.parseMediaType("application/x-protobuf");

    private final ExpenseAppService expenseAppService;
    private final SmartInputRouterService smartInputRouterService;
    private final ExpenseAnalyticsService analyticsService;
    private final OutboxRelayService outboxRelayService;

    public ExpenseController(
            ExpenseAppService expenseAppService,
            SmartInputRouterService smartInputRouterService,
            ExpenseAnalyticsService analyticsService,
            OutboxRelayService outboxRelayService
    ) {
        this.expenseAppService = expenseAppService;
        this.smartInputRouterService = smartInputRouterService;
        this.analyticsService = analyticsService;
        this.outboxRelayService = outboxRelayService;
    }

    @PostMapping
    public ResponseEntity<ExpenseResponse> create(
            @RequestBody CreateExpenseRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        IdempotentExpenseResult result = expenseAppService.recordExpenseIdempotent(request, idempotencyKey);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("X-Idempotency-Replayed", String.valueOf(result.replayed()))
                .body(result.response());
    }

    @PostMapping("/input")
    public SmartInputResponse smartInput(@RequestBody SmartInputRequest request) {
        return smartInputRouterService.handle(request.userId(), request.rawText());
    }

    @GetMapping
    public List<ExpenseResponse> getAll() {
        return expenseAppService.findAll();
    }

    @GetMapping("/{userId}")
    public List<ExpenseResponse> getByUser(@PathVariable String userId) {
        return expenseAppService.findByUserId(userId);
    }

    @GetMapping("/{userId}/analytics")
    public ExpenseAnalyticsResponse getAnalytics(
            @PathVariable String userId,
            @RequestParam(value = "month", required = false) String month,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to
    ) {
        return analyticsService.getAnalytics(userId, month, from, to);
    }

    @GetMapping("/{userId}/protobuf")
    public ResponseEntity<byte[]> getProtobuf(@PathVariable String userId) {
        byte[] payload = analyticsService.exportProtobuf(userId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, PROTOBUF_MEDIA_TYPE.toString())
                .body(payload);
    }

    @GetMapping("/{userId}/encoding-benchmark")
    public EncodingBenchmarkResponse getEncodingBenchmark(@PathVariable String userId) {
        return analyticsService.benchmarkEncoding(userId);
    }

    @GetMapping("/system/outbox")
    public OutboxStatusResponse getOutboxStatus() {
        return outboxRelayService.getStatus();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        if (!expenseAppService.deleteById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense not found: " + id);
        }
    }
}
