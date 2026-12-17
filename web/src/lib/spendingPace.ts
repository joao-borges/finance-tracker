// Wording and geometry for the spending pace card, kept out of the components.
import type { SpendingPace } from "./api";
import { formatMoney } from "./format";

export type PaceState = "over-budget" | "over" | "under" | "on";

export interface ChartGeometry {
    width: number;
    height: number;
    plotLeft: number;
    plotRight: number;
    plotTop: number;
    plotBottom: number;
    /** Day 0 is the start of the month, so day 1's spending already has a segment. */
    x: (day: number) => number;
    y: (amount: number) => number;
    ticks: number[];
}

const CHART_HEIGHT = 240;
const MARGIN = { top: 16, right: 68, bottom: 40, left: 46 };
const TARGET_TICKS = 4;

/** Whole dollars for reading at a glance; cents only where they are all there is. */
export function glanceMoney(value: number): string {
    return value !== 0 && Math.abs(value) < 1 ? formatMoney(value) : formatMoney(value, "CAD", 0);
}

export function paceState(pace: SpendingPace): PaceState {
    if (pace.actual > pace.planned) {
        return "over-budget";
    }
    // Under a dollar either way is noise, not a warning.
    if (Math.abs(pace.difference) < 1) {
        return "on";
    }
    return pace.difference > 0 ? "over" : "under";
}

export function differenceText(difference: number): string {
    if (Math.abs(difference) < 0.005) {
        return "on pace";
    }
    return `${formatMoney(Math.abs(difference))} ${difference > 0 ? "over" : "under"} pace`;
}

export function dayLabel(month: string, day: number): string {
    const [year, monthNumber] = month.split("-").map(Number);
    return new Date(year, monthNumber - 1, day).toLocaleDateString(undefined, { month: "short", day: "numeric" });
}

/** The straight line the budget allows by the end of the given day. */
export function expectedOn(pace: SpendingPace, day: number): number {
    return (pace.planned * day) / pace.daysInMonth;
}

export function dayTicks(daysInMonth: number): number[] {
    return [1, 8, 15, 22, daysInMonth];
}

export function tickText(amount: number, ticks: number[]): string {
    const compact = ticks[ticks.length - 1] >= 10000;
    return amount.toLocaleString(undefined, compact ? { notation: "compact" } : { maximumFractionDigits: 2 });
}

function niceStep(span: number): number {
    const rough = span / TARGET_TICKS;
    const magnitude = 10 ** Math.floor(Math.log10(rough));
    const multiple = [1, 2, 5, 10].find((candidate) => candidate * magnitude >= rough) ?? 10;
    return multiple * magnitude;
}

export function chartGeometry(pace: SpendingPace, width: number): ChartGeometry {
    const highest = Math.max(pace.planned, ...pace.cumulativeActual);
    const lowest = Math.min(0, ...pace.cumulativeActual);
    const step = niceStep(highest - lowest);
    const ticks: number[] = [];
    for (let index = Math.floor(lowest / step); index <= Math.ceil(highest / step); index += 1) {
        ticks.push(index * step);
    }
    const bottom = ticks[0];
    const top = ticks[ticks.length - 1];
    const plotLeft = MARGIN.left;
    const plotRight = width - MARGIN.right;
    const plotTop = MARGIN.top;
    const plotBottom = CHART_HEIGHT - MARGIN.bottom;
    return {
        width,
        height: CHART_HEIGHT,
        plotLeft,
        plotRight,
        plotTop,
        plotBottom,
        x: (day) => plotLeft + (day / pace.daysInMonth) * (plotRight - plotLeft),
        y: (amount) => plotBottom - ((amount - bottom) / (top - bottom)) * (plotBottom - plotTop),
        ticks,
    };
}

/** How current each account behind the chart is. Its dates are all in the chart's month. */
export function latestText(pace: SpendingPace): string {
    if (pace.latestTransactions.length === 0) {
        return "No tracked transactions yet this month.";
    }
    const accounts = pace.latestTransactions.map((latest) => {
        // Non-breaking spaces keep the date whole when the caption wraps.
        const date = dayLabel(pace.month, Number(latest.date.slice(8))).replace(/ /g, " ");
        return `${latest.accountName} ${date}`;
    });
    return `Latest transactions: ${accounts.join(", ")}.`;
}
