import { Box, Typography } from "@mui/material";
import CheckCircleOutlinedIcon from "@mui/icons-material/CheckCircleOutlined";
import TrendingUpIcon from "@mui/icons-material/TrendingUp";
import WarningAmberIcon from "@mui/icons-material/WarningAmber";
import type { SpendingPace } from "../lib/api";
import { formatMoney } from "../lib/format";
import { dayLabel, glanceMoney, paceState, type PaceState } from "../lib/spendingPace";
import shared from "../styles/shared.module.css";
import styles from "./SpendingPaceHeadline.module.css";

interface Props {
    pace: SpendingPace;
}

const ICONS = {
    "over-budget": WarningAmberIcon,
    over: TrendingUpIcon,
    under: CheckCircleOutlinedIcon,
    on: CheckCircleOutlinedIcon,
};

const ICON_CLASSES: Record<PaceState, string> = {
    "over-budget": styles.overBudget,
    over: styles.over,
    under: styles.good,
    on: styles.good,
};

function headline(pace: SpendingPace, state: PaceState): string {
    switch (state) {
        case "over-budget":
            return `${glanceMoney(pace.actual - pace.planned)} over budget`;
        case "over":
            return `${glanceMoney(pace.difference)} over pace`;
        case "under":
            return `${glanceMoney(Math.abs(pace.difference))} under pace`;
        case "on":
            return "On pace";
    }
}

function whatIsLeft(pace: SpendingPace): string {
    const monthEnd = dayLabel(pace.month, pace.daysInMonth);
    if (pace.leftPerDay <= 0) {
        return `Nothing left of ${glanceMoney(pace.planned)} through ${monthEnd}`;
    }
    // Whole dollars round down, so following the number never overspends.
    const perDay = pace.leftPerDay < 1 ? formatMoney(pace.leftPerDay) : glanceMoney(Math.floor(pace.leftPerDay));
    return pace.today === pace.daysInMonth ? `${perDay} left for today` : `${perDay} a day left through ${monthEnd}`;
}

export default function SpendingPaceHeadline({ pace }: Props) {
    const state = paceState(pace);
    const Icon = ICONS[state];

    return (
        <Box className={styles.root}>
            <Box className={styles.status}>
                <Icon className={ICON_CLASSES[state]} />
                <Typography variant="h5" component="p">
                    {headline(pace, state)}
                </Typography>
            </Box>
            <Typography className={shared.secondary}>{whatIsLeft(pace)}</Typography>
        </Box>
    );
}
