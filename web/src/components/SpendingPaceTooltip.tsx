import type { SpendingPace } from "../lib/api";
import { formatMoney } from "../lib/format";
import { dayLabel, differenceText, expectedOn, type ChartGeometry } from "../lib/spendingPace";
import styles from "./SpendingPaceTooltip.module.css";

interface Props {
    pace: SpendingPace;
    geometry: ChartGeometry;
    day: number;
}

const WIDTH = 172;
const PADDING = 10;
const LINE_HEIGHT = 18;
const OFFSET = 12;

// Crosshair plus readout for one day. Days after today only have an expected value.
export default function SpendingPaceTooltip({ pace, geometry, day }: Props) {
    const x = geometry.x(day);
    const expected = expectedOn(pace, day);
    const actual = day <= pace.today ? pace.cumulativeActual[day - 1] : null;

    const rows = [{ label: "Expected", value: formatMoney(expected) }];
    if (actual !== null) {
        rows.unshift({ label: "Actual", value: formatMoney(actual) });
        // Says what it is by itself ("CA$12.00 over pace"), so it needs no label.
        rows.push({ label: "", value: differenceText(actual - expected) });
    }

    // Beside the crosshair, flipping to whichever side has room.
    const fitsRight = x + OFFSET + WIDTH <= geometry.width;
    const left = fitsRight ? x + OFFSET : Math.max(0, x - OFFSET - WIDTH);
    const height = PADDING * 2 + LINE_HEIGHT * (rows.length + 1) - 4;

    return (
        <g className={styles.root}>
            <line className={styles.crosshair} x1={x} x2={x} y1={geometry.plotTop} y2={geometry.plotBottom} />
            <circle className={styles.expectedDot} cx={x} cy={geometry.y(expected)} r={4} />
            {actual !== null && <circle className={styles.actualDot} cx={x} cy={geometry.y(actual)} r={5} />}
            <g transform={`translate(${left} ${geometry.plotTop})`}>
                <rect className={styles.box} width={WIDTH} height={height} />
                <text className={styles.day} x={PADDING} y={PADDING + 11}>
                    {dayLabel(pace.month, day)}
                </text>
                {rows.map((row, index) => {
                    const y = PADDING + 11 + LINE_HEIGHT * (index + 1);
                    return (
                        <g key={row.label}>
                            <text className={styles.label} x={PADDING} y={y}>
                                {row.label}
                            </text>
                            <text className={styles.value} x={WIDTH - PADDING} y={y}>
                                {row.value}
                            </text>
                        </g>
                    );
                })}
            </g>
        </g>
    );
}
