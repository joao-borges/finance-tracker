import { useCallback, useEffect, useRef, useState } from "react";
import { Box, IconButton, Tooltip, Typography } from "@mui/material";
import ChevronLeftIcon from "@mui/icons-material/ChevronLeft";
import ChevronRightIcon from "@mui/icons-material/ChevronRight";
import PictureAsPdfIcon from "@mui/icons-material/PictureAsPdf";
import BookmarkAddIcon from "@mui/icons-material/BookmarkAdd";
import TrendingDownIcon from "@mui/icons-material/TrendingDown";
import PlaylistAddIcon from "@mui/icons-material/PlaylistAdd";
import OneTimeCategoryModal from "../components/OneTimeCategoryModal";
import DeleteSweepIcon from "@mui/icons-material/DeleteSweep";
import { App as AntApp } from "antd";
import dayjs from "dayjs";
import BudgetSection from "../components/BudgetSection";
import BudgetCopyMenu from "../components/BudgetCopyMenu";
import BudgetCategoryModal from "../components/BudgetCategoryModal";
import {
    budgetsApi,
    categoriesApi,
    categoryGroupsApi,
    type CategoryGroup,
    merchantsApi,
    type BudgetLine,
    type BudgetSummary,
    type BudgetTemplateInfo,
    type Category,
    type Merchant,
} from "../lib/api";
import { errorText, formatMoney } from "../lib/format";
import styles from "./BudgetPage.module.css";

const SAVE_DEBOUNCE_MS = 600;

function collectPlanned(summary: BudgetSummary): Record<number, number | null> {
    const planned: Record<number, number | null> = {};
    [...summary.income, ...summary.groups.flatMap((group) => group.categories)].forEach((line) => {
        planned[line.categoryId] = line.planned;
    });
    return planned;
}

function sectionSubtitle(planned: number, actual: number) {
    return (
        <Typography variant="body2" color="text.secondary">
            planned {formatMoney(planned)} · actual {formatMoney(actual)}
        </Typography>
    );
}

export default function BudgetPage() {
    const { message } = AntApp.useApp();
    const [month, setMonth] = useState(() => dayjs().format("YYYY-MM"));
    const [summary, setSummary] = useState<BudgetSummary | null>(null);
    const [planned, setPlanned] = useState<Record<number, number | null>>({});
    const [categories, setCategories] = useState<Category[]>([]);
    const [merchants, setMerchants] = useState<Merchant[]>([]);
    const [drillLine, setDrillLine] = useState<BudgetLine | null>(null);
    const [oneTimeOpen, setOneTimeOpen] = useState(false);
    const [groups, setGroups] = useState<CategoryGroup[]>([]);
    const [template, setTemplate] = useState<BudgetTemplateInfo | null>(null);
    const [shownHidden, setShownHidden] = useState<Record<string, boolean>>({});
    const dirty = useRef<Map<number, number | null>>(new Map());

    const toggleHidden = (key: string) => setShownHidden((current) => ({ ...current, [key]: !current[key] }));
    const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
    const isPast = dayjs(`${month}-01`).isBefore(dayjs().startOf("month"));

    const cancelPending = () => {
        if (timer.current) {
            clearTimeout(timer.current);
            timer.current = null;
        }
        dirty.current.clear();
    };

    const load = useCallback(() => {
        // Always load hidden categories; visibility is toggled per group in the UI.
        budgetsApi
            .summary(month, true)
            .then((result) => {
                setSummary(result);
                setPlanned(collectPlanned(result));
            })
            .catch((error: unknown) => message.error(errorText(error)));
    }, [month, message]);

    useEffect(() => {
        cancelPending();
        load();
    }, [load]);

    useEffect(() => {
        categoriesApi.list().then(setCategories).catch(() => setCategories([]));
        categoryGroupsApi.list().then(setGroups).catch(() => setGroups([]));
        merchantsApi.list().then(setMerchants).catch(() => setMerchants([]));
        budgetsApi.template().then(setTemplate).catch(() => setTemplate(null));
    }, []);

    useEffect(() => {
        return () => cancelPending();
    }, []);

    const flush = useCallback(() => {
        if (dirty.current.size === 0) {
            return;
        }
        const entries = Array.from(dirty.current.entries()).map(([categoryId, plannedAmount]) => ({
            categoryId,
            plannedAmount,
        }));
        dirty.current.clear();
        budgetsApi
            .setPlanned(month, entries, true)
            .then(setSummary)
            .catch((error: unknown) => message.error(errorText(error)));
    }, [month, message]);

    const setOne = (categoryId: number, value: number | null) => {
        if (isPast) {
            return;
        }
        setPlanned((current) => ({ ...current, [categoryId]: value }));
        dirty.current.set(categoryId, value);
        if (timer.current) {
            clearTimeout(timer.current);
        }
        timer.current = setTimeout(flush, SAVE_DEBOUNCE_MS);
    };

    const runAction = async (action: () => Promise<BudgetSummary>) => {
        cancelPending();
        try {
            const result = await action();
            setSummary(result);
            setPlanned(collectPlanned(result));
        } catch (error: unknown) {
            message.error(errorText(error));
        }
    };

    const saveTemplate = async () => {
        try {
            setTemplate(await budgetsApi.saveTemplate(month));
            message.success(`Saved ${dayjs(`${month}-01`).format("MMMM YYYY")} as the budget template`);
        } catch (error: unknown) {
            message.error(errorText(error));
        }
    };

    const shiftMonth = (delta: number) => setMonth(dayjs(`${month}-01`).add(delta, "month").format("YYYY-MM"));

    // Persist the group's collapsed state server-side so it loads the same everywhere.
    const toggleGroup = (groupId: number, collapsed: boolean) => {
        setSummary((current) =>
            current
                ? { ...current, groups: current.groups.map((g) => (g.groupId === groupId ? { ...g, collapsed } : g)) }
                : current,
        );
        categoryGroupsApi.update(groupId, { collapsed }).catch((error: unknown) => message.error(errorText(error)));
    };

    if (!summary) {
        return <Typography color="text.secondary">Loading…</Typography>;
    }

    return (
        <Box>
            <Box className={styles.nav}>
                <span />
                <Box className={styles.navCenter}>
                    <IconButton onClick={() => shiftMonth(-1)} aria-label="previous month">
                        <ChevronLeftIcon />
                    </IconButton>
                    <Typography variant="h6" className={styles.monthLabel}>
                        {dayjs(`${month}-01`).format("MMMM YYYY")}
                    </Typography>
                    <IconButton onClick={() => shiftMonth(1)} aria-label="next month">
                        <ChevronRightIcon />
                    </IconButton>
                </Box>
                <Box className={styles.navActions}>
                    <Tooltip title="Export PDF">
                        <IconButton component="a" href={`/api/budgets/${month}/export`} aria-label="export pdf">
                            <PictureAsPdfIcon />
                        </IconButton>
                    </Tooltip>
                    <Tooltip title="Save this month as the budget template">
                        <IconButton onClick={saveTemplate} aria-label="save as budget template">
                            <BookmarkAddIcon />
                        </IconButton>
                    </Tooltip>
                    {!isPast && (
                        <>
                            <BudgetCopyMenu
                                template={template}
                                onCopyPrevious={() => runAction(() => budgetsApi.copyPrevious(month, true))}
                                onCopyTemplate={() => runAction(() => budgetsApi.copyTemplate(month, true))}
                            />
                            <Tooltip title="Add a one-time budget line for this month only">
                                <IconButton onClick={() => setOneTimeOpen(true)} aria-label="add one-time budget line">
                                    <PlaylistAddIcon />
                                </IconButton>
                            </Tooltip>
                            <Tooltip title="Pull previous month's planned shortfall into Budget Adjustment">
                                <IconButton
                                    onClick={() => runAction(() => budgetsApi.pullPreviousShortfall(month, true))}
                                    aria-label="pull previous month shortfall"
                                >
                                    <TrendingDownIcon />
                                </IconButton>
                            </Tooltip>
                            <Tooltip title="Clear all">
                                <IconButton color="error" onClick={() => runAction(() => budgetsApi.clear(month, true))} aria-label="clear all">
                                    <DeleteSweepIcon />
                                </IconButton>
                            </Tooltip>
                        </>
                    )}
                </Box>
            </Box>

            <Box className={summary.leftToBudget < 0 ? `${styles.leftBanner} ${styles.leftBannerNeg}` : styles.leftBanner}>
                Left to budget {formatMoney(summary.leftToBudget)}
            </Box>

            {isPast && (
                <Typography variant="body2" className={styles.status}>
                    Past month — read only
                </Typography>
            )}

            <BudgetSection
                title="Income"
                subtitle={sectionSubtitle(summary.plannedIncome, summary.actualIncome)}
                lines={summary.income}
                planned={planned}
                onPlanned={setOne}
                onOpenCategory={setDrillLine}
                showHidden={!!shownHidden.income}
                onToggleHidden={() => toggleHidden("income")}
                readOnly={isPast}
                income
            />

            {summary.groups
                .filter((group) => group.categories.some((line) => !line.hidden))
                .map((group) => {
                return (
                    <BudgetSection
                        key={group.groupId ?? group.groupName}
                        title={group.groupName}
                        subtitle={sectionSubtitle(group.planned, group.actual)}
                        lines={group.categories}
                        planned={planned}
                        onPlanned={setOne}
                        onOpenCategory={setDrillLine}
                        collapsible={group.groupId != null}
                        collapsed={group.collapsed}
                        onToggleCollapse={
                            group.groupId != null ? () => toggleGroup(group.groupId!, !group.collapsed) : undefined
                        }
                        showHidden={!!shownHidden[String(group.groupId)]}
                        onToggleHidden={() => toggleHidden(String(group.groupId))}
                        readOnly={isPast}
                    />
                );
            })}

            <OneTimeCategoryModal
                open={oneTimeOpen}
                month={month}
                groups={groups}
                onClose={() => setOneTimeOpen(false)}
                onCreated={load}
            />

            <BudgetCategoryModal
                line={drillLine}
                month={month}
                categories={categories}
                merchants={merchants}
                onClose={() => setDrillLine(null)}
                onChanged={load}
            />
        </Box>
    );
}
