import { useEffect, useState } from "react";
import { Box, Card, CardContent, Typography } from "@mui/material";
import { Link } from "react-router-dom";
import SpendingPaceChart from "./SpendingPaceChart";
import SpendingPaceHeadline from "./SpendingPaceHeadline";
import { dashboardApi, type SpendingPace } from "../lib/api";
import { errorText, formatMoney } from "../lib/format";
import { latestText } from "../lib/spendingPace";
import shared from "../styles/shared.module.css";
import styles from "./SpendingPaceCard.module.css";

// Loads its own data, so a failure here leaves the rest of the home page alone.
export default function SpendingPaceCard() {
    const [pace, setPace] = useState<SpendingPace | null>(null);
    const [error, setError] = useState<string | null>(null);

    useEffect(() => {
        dashboardApi.spendingPace().then(setPace).catch((failure: unknown) => setError(errorText(failure)));
    }, []);

    const body = () => {
        if (error) {
            return <Typography className={shared.secondary}>{`Could not load the spending pace: ${error}`}</Typography>;
        }
        if (!pace) {
            return <Box className={styles.loading} />;
        }
        if (pace.trackedCategories === 0) {
            return (
                <Typography className={shared.secondary}>
                    See whether this month's day-to-day spending is ahead of its budget. Turn on the chart icon for
                    categories such as groceries or dining on the{" "}
                    <Link to="/categories" className={styles.link}>
                        Categories page
                    </Link>
                    , and leave out fixed bills such as rent.
                </Typography>
            );
        }
        if (pace.planned <= 0) {
            return (
                <Typography className={shared.secondary}>
                    {`Nothing is planned this month for the ${pace.trackedCategories === 1 ? "category" : "categories"} you track`}
                    {pace.actual > 0 ? `, and ${formatMoney(pace.actual)} is already spent. ` : ". "}
                    <Link to="/budget" className={styles.link}>
                        Set a budget
                    </Link>{" "}
                    to see the pace.
                </Typography>
            );
        }
        return (
            <>
                <SpendingPaceHeadline pace={pace} />
                <SpendingPaceChart pace={pace} />
                <Typography variant="body2" className={`${shared.secondary} ${styles.caption}`}>
                    {latestText(pace)}
                    {pace.uncategorizedCount > 0 &&
                        ` ${formatMoney(pace.uncategorizedAmount)} in ${pace.uncategorizedCount} uncategorized ${
                            pace.uncategorizedCount === 1 ? "transaction" : "transactions"
                        } isn't counted.`}
                </Typography>
            </>
        );
    };

    return (
        <Card variant="outlined" className={styles.card}>
            <CardContent>
                <Typography variant="h6">Spending pace</Typography>
                {body()}
            </CardContent>
        </Card>
    );
}
