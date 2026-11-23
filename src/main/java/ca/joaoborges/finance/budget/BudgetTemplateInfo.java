package ca.joaoborges.finance.budget;

import lombok.Builder;

/**
 * What the saved budget template holds: the month it was captured from
 * ({@code null} when no template has been saved) and how many categories it plans.
 */
@Builder
public record BudgetTemplateInfo(String sourceMonth, int categories) {}
