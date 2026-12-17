import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import SpendingPaceTooltip from "./SpendingPaceTooltip";
import type { SpendingPace } from "../lib/api";
import { formatMoney } from "../lib/format";
import { chartGeometry, dayLabel, dayTicks, differenceText, expectedOn, glanceMoney, tickText } from "../lib/spendingPace";
import styles from "./SpendingPaceChart.module.css";

interface Props {
    pace: SpendingPace;
}

// Room the "Actual CA$1,234" label needs, and how far apart two labels must sit.
const ACTUAL_LABEL_WIDTH = 105;
const LABEL_CLEARANCE = 36;
const TODAY_LABEL_HALF_WIDTH = 18;

// Month-to-date spending against the straight line the budget allows. Drawn in
// real pixels (not a scaled viewBox) so text stays readable on a phone.
export default function SpendingPaceChart({ pace }: Props) {
    const containerRef = useRef<HTMLDivElement | null>(null);
    const [width, setWidth] = useState(0);
    const [activeDay, setActiveDay] = useState<number | null>(null);

    useEffect(() => {
        const element = containerRef.current;
        if (element === null) {
            return;
        }
        const observer = new ResizeObserver((entries) => {
            setWidth(Math.floor(entries[0].contentRect.width));
        });
        observer.observe(element);
        return () => observer.disconnect();
    }, []);

    if (width === 0) {
        return <div ref={containerRef} className={styles.container} />;
    }

    const geometry = chartGeometry(pace, width);
    const { plotLeft, plotRight, plotTop, plotBottom, x, y } = geometry;
    const todayX = x(pace.today);
    const actualY = y(pace.actual);
    const plannedY = y(pace.planned);
    const actualPoints = [0, ...pace.cumulativeActual].map((amount, day) => `${x(day)},${y(amount)}`).join(" ");

    // The label sits clear of both lines: above them when it runs back to the left,
    // otherwise on the side of the dot the expected line is not.
    const over = pace.difference > 0;
    const anchorEnd = over
        ? todayX - ACTUAL_LABEL_WIDTH >= plotLeft - 8
        : todayX + ACTUAL_LABEL_WIDTH > (actualY - plannedY >= LABEL_CLEARANCE ? width : plotRight);
    // Where it only just fits, it moves over the dot to keep off the axis figures.
    const endOffset = todayX - ACTUAL_LABEL_WIDTH < plotLeft ? -1 : -8;
    const labelOffset = anchorEnd ? endOffset : 8;
    const below = !over && actualY + LABEL_CLEARANCE / 2 < plotBottom;
    const besideY = below ? actualY + 18 : actualY - 8;
    const labelY = anchorEnd ? Math.min(actualY, y(pace.expected)) - 8 : besideY;

    const moveTo = (event: PointerEvent<SVGSVGElement>) => {
        const offset = event.clientX - event.currentTarget.getBoundingClientRect().left;
        const day = Math.round(((offset - plotLeft) / (plotRight - plotLeft)) * pace.daysInMonth);
        setActiveDay(Math.min(Math.max(day, 1), pace.daysInMonth));
    };

    // A touch has no hover, so its readout stays after the finger lifts.
    const onPointerLeave = (event: PointerEvent<SVGSVGElement>) => {
        if (event.pointerType !== "touch") {
            setActiveDay(null);
        }
    };

    const onKeyDown = (event: KeyboardEvent<SVGSVGElement>) => {
        const step = { ArrowLeft: -1, ArrowRight: 1 }[event.key];
        if (step !== undefined) {
            event.preventDefault();
            setActiveDay((current) => Math.min(Math.max((current ?? pace.today) + step, 1), pace.daysInMonth));
        } else if (event.key === "Escape") {
            setActiveDay(null);
        }
    };

    const summary =
        `Spending through ${dayLabel(pace.month, pace.today)}: ${formatMoney(pace.actual)} actual, ` +
        `${formatMoney(pace.expected)} expected, ${differenceText(pace.difference)}. ` +
        `Budget for the month: ${formatMoney(pace.planned)}.`;

    return (
        <div ref={containerRef} className={styles.container}>
            <svg
                className={styles.chart}
                width={width}
                height={geometry.height}
                role="img"
                aria-label={summary}
                tabIndex={0}
                onPointerDown={moveTo}
                onPointerMove={moveTo}
                onPointerLeave={onPointerLeave}
                onFocus={() => setActiveDay((current) => current ?? pace.today)}
                onBlur={() => setActiveDay(null)}
                onKeyDown={onKeyDown}
            >
                {geometry.ticks.map((amount) => {
                    return (
                        <g key={amount}>
                            <line className={styles.grid} x1={plotLeft} x2={plotRight} y1={y(amount)} y2={y(amount)} />
                            <text className={styles.amountTick} x={plotLeft - 8} y={y(amount) + 4}>
                                {tickText(amount, geometry.ticks)}
                            </text>
                        </g>
                    );
                })}
                {dayTicks(pace.daysInMonth).map((day) => {
                    const edge = day === 1 || day === pace.daysInMonth;
                    return (
                        <text key={day} className={styles.dayTick} x={x(day)} y={plotBottom + 16}>
                            {edge ? dayLabel(pace.month, day) : day}
                        </text>
                    );
                })}

                <line className={styles.today} x1={todayX} x2={todayX} y1={plotTop} y2={plotBottom + 4} />
                <text
                    className={styles.todayLabel}
                    x={Math.max(todayX, TODAY_LABEL_HALF_WIDTH)}
                    y={plotBottom + 34}
                >
                    Today
                </text>

                <line className={styles.expected} x1={x(0)} y1={y(0)} x2={plotRight} y2={y(expectedOn(pace, pace.daysInMonth))} />
                <polyline className={styles.actual} points={actualPoints} />
                <circle className={styles.actualEnd} cx={todayX} cy={actualY} r={5} />

                <text className={styles.expectedLabel} x={plotRight + 6} y={plannedY - 3}>
                    Expected
                    <tspan x={plotRight + 6} dy={14}>
                        {glanceMoney(pace.planned)}
                    </tspan>
                </text>
                <text
                    className={anchorEnd ? styles.actualLabelEnd : styles.actualLabel}
                    x={todayX + labelOffset}
                    y={labelY}
                >
                    {`Actual ${glanceMoney(pace.actual)}`}
                </text>

                {activeDay !== null && <SpendingPaceTooltip pace={pace} geometry={geometry} day={activeDay} />}
            </svg>
        </div>
    );
}
