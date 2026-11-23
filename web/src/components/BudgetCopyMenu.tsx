import { useState } from "react";
import { IconButton, ListItemText, Menu, MenuItem, Tooltip } from "@mui/material";
import ContentCopyIcon from "@mui/icons-material/ContentCopy";
import dayjs from "dayjs";
import type { BudgetTemplateInfo } from "../lib/api";

interface Props {
    template: BudgetTemplateInfo | null;
    onCopyPrevious: () => void;
    onCopyTemplate: () => void;
}

/** The budget page's copy button: asks whether to copy the previous month or the saved template. */
const BudgetCopyMenu = ({ template, onCopyPrevious, onCopyTemplate }: Props) => {
    const [anchor, setAnchor] = useState<HTMLElement | null>(null);
    const sourceMonth = template?.sourceMonth ?? null;
    const templateDetail = sourceMonth
        ? `From ${dayjs(`${sourceMonth}-01`).format("MMMM YYYY")} · ${template?.categories ?? 0} categories`
        : "No template saved yet";

    const choose = (action: () => void) => {
        setAnchor(null);
        action();
    };

    return (
        <>
            <Tooltip title="Copy planned amounts from…">
                <IconButton onClick={(event) => setAnchor(event.currentTarget)} aria-label="copy planned amounts">
                    <ContentCopyIcon />
                </IconButton>
            </Tooltip>
            <Menu anchorEl={anchor} open={anchor !== null} onClose={() => setAnchor(null)}>
                <MenuItem onClick={() => choose(onCopyPrevious)}>
                    <ListItemText primary="Previous month" />
                </MenuItem>
                <MenuItem disabled={!sourceMonth} onClick={() => choose(onCopyTemplate)}>
                    <ListItemText primary="Template" secondary={templateDetail} />
                </MenuItem>
            </Menu>
        </>
    );
};

export default BudgetCopyMenu;
