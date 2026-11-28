import API from "./api";

/*
 * Recurring goal contributions ("₹5,000 into this goal on the 5th").
 * FinTwin's contributions agent matches each month's instalment to the bank
 * debit that paid it; months it can't find come back as "ASK".
 */

/** goalId -> { plan, months } */
export async function fetchContributions() {
    const { data } = await API.get("/goals/contributions");
    const byGoal = {};
    // A goal's own plan wins over a SIP linked to it
    (Array.isArray(data) ? data : []).forEach((v) => {
        if (!byGoal[v.goalId] || byGoal[v.goalId].plan?.fromSip) byGoal[v.goalId] = v;
    });
    return byGoal;
}

export async function saveContribution(goalId, { amount, day, payeeHint }) {
    const { data } = await API.put(`/goals/${goalId}/contribution`, {
        amount: Number(amount), day: Number(day), payeeHint: payeeHint?.trim() || null,
    });
    return data;
}

export async function stopContribution(goalId) {
    await API.delete(`/goals/${goalId}/contribution`);
}

/** answer: "paid" | "skip" | "undo" */
export async function answerContribution(goalId, month, answer) {
    const { data } = await API.post(`/goals/${goalId}/contribution/${month}`, { answer });
    return data;
}

const MONTH = new Intl.DateTimeFormat("en-IN", { month: "short" });

/** "2026-11" -> "Nov" */
export function monthLabel(ym) {
    const [y, m] = String(ym || "").split("-").map(Number);
    return y && m ? MONTH.format(new Date(y, m - 1, 1)) : ym;
}

/** What a month's status means, in words. */
export const STATUS = {
    MATCHED: { label: "Found in your bank", tone: "good" },
    CONFIRMED: { label: "Paid another way", tone: "good" },
    SKIPPED: { label: "Skipped", tone: "neutral" },
    ASK: { label: "Not found yet", tone: "warn" },
    WAITING: { label: "Looking for it", tone: "neutral" },
    UPCOMING: { label: "Coming up", tone: "neutral" },
};

/** "5" -> "5th" */
export function ordinal(n) {
    const v = Number(n);
    const s = ["th", "st", "nd", "rd"], r = v % 100;
    return v + (s[(r - 20) % 10] || s[r] || s[0]);
}
