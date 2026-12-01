package ca.joaoborges.finance.budget;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/budgets")
@RequiredArgsConstructor
public class BudgetController {

    private final BudgetService budgetService;
    private final BudgetPdfExporter budgetPdfExporter;

    @GetMapping("/{month}/summary")
    public BudgetSummary summary(@PathVariable final String month,
                                @RequestParam(defaultValue = "false") final boolean includeHidden) {
        return budgetService.summary(month, includeHidden);
    }

    /** Bulk-set planned amounts for the month; returns the recomputed summary. */
    @PutMapping("/{month}")
    public BudgetSummary setPlanned(@PathVariable final String month, @RequestBody final List<BudgetEntry> entries,
                                    @RequestParam(defaultValue = "false") final boolean includeHidden,
                                    @RequestParam(defaultValue = "false") final boolean unlocked) {
        return budgetService.setBudgets(month, entries, includeHidden, unlocked);
    }

    @DeleteMapping("/{month}")
    public BudgetSummary clear(@PathVariable final String month,
                              @RequestParam(defaultValue = "false") final boolean includeHidden,
                               @RequestParam(defaultValue = "false") final boolean unlocked) {
        return budgetService.clear(month, includeHidden, unlocked);
    }

    @PostMapping("/{month}/copy-previous")
    public BudgetSummary copyPrevious(@PathVariable final String month,
                                      @RequestParam(defaultValue = "false") final boolean includeHidden,
                                      @RequestParam(defaultValue = "false") final boolean unlocked) {
        return budgetService.copyFromPrevious(month, includeHidden, unlocked);
    }

    /** Replace this month's plan with the saved budget template. */
    @PostMapping("/{month}/copy-template")
    public BudgetSummary copyTemplate(@PathVariable final String month,
                                      @RequestParam(defaultValue = "false") final boolean includeHidden,
                                      @RequestParam(defaultValue = "false") final boolean unlocked) {
        return budgetService.copyFromTemplate(month, includeHidden, unlocked);
    }

    /** What the saved budget template holds (source month null when none). */
    @GetMapping("/template")
    public BudgetTemplateInfo template() {
        return budgetService.templateInfo();
    }

    /** Save this month's plan as the budget template, replacing the previous template. */
    @PostMapping("/{month}/save-template")
    public BudgetTemplateInfo saveTemplate(@PathVariable final String month) {
        return budgetService.saveAsTemplate(month);
    }

    /** A one-off budget line for this month only — name, group, and planned amount. */
    public record OneTimeCategoryRequest(String name, Long groupId, java.math.BigDecimal plannedAmount, String icon) {
    }

    /** Create a category that exists only for this month and give it a planned amount. */
    @PostMapping("/{month}/one-time-category")
    public BudgetSummary addOneTimeCategory(@PathVariable final String month,
                                            @RequestBody final OneTimeCategoryRequest request,
                                            @RequestParam(name = "includeHidden", defaultValue = "false") final boolean includeHidden,
                                            @RequestParam(defaultValue = "false") final boolean unlocked) {
        return budgetService.addOneTimeCategory(month, request, includeHidden, unlocked);
    }

    /** Carry the previous month's planned shortfall into this month as an adjustment line. */
    @PostMapping("/{month}/pull-previous-shortfall")
    public BudgetSummary pullPreviousShortfall(@PathVariable final String month,
                                               @RequestParam(name = "includeHidden", defaultValue = "false") final boolean includeHidden,
                                               @RequestParam(defaultValue = "false") final boolean unlocked) {
        return budgetService.pullPreviousShortfall(month, includeHidden, unlocked);
    }

    @GetMapping("/{month}/export")
    public ResponseEntity<byte[]> export(@PathVariable final String month) {
        final byte[] pdf = budgetPdfExporter.export(month);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("budget-" + month + ".pdf").build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf);
    }

}

