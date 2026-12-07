import API from "./api";

/*
 * Credit cards. FinTwin's card agent reads each card's bill and payments from
 * the bank SMS and alert emails it already sees; a card can also be added by
 * hand. Only the last 4 digits are ever kept.
 */

export async function fetchCards() {
    const { data } = await API.get("/cards");
    return data || { cards: [], totalDue: 0, utilisation: null, nextDue: null };
}

/** form: { name, last4, limit, bill, minimum, dueDate } — blanks are sent as null. */
export async function saveCard(id, form) {
    const body = {};
    for (const k of ["name", "last4", "limit", "bill", "minimum", "dueDate"]) {
        if (k in form) {
            const v = typeof form[k] === "string" ? form[k].trim() : form[k];
            body[k] = v === "" || v == null ? null : ["limit", "bill", "minimum"].includes(k) ? Number(v) : v;
        }
    }
    const { data } = id ? await API.put(`/cards/${id}`, body) : await API.post("/cards", body);
    return data;
}

/** Without an amount: the rest of the bill. */
export async function markPaid(id, amount) {
    const { data } = await API.post(`/cards/${id}/paid`, amount ? { amount: Number(amount) } : {});
    return data;
}

export async function deleteCard(id) {
    await API.delete(`/cards/${id}`);
}

/** What the card's status reads as, and its badge tone. */
export function statusOf(card) {
    const d = card.daysLeft;
    switch (card.status) {
        case "PAID": return { tone: "good", badge: "Paid", text: "Bill paid in full" };
        case "OVERDUE": return { tone: "bad", badge: "Overdue", text: `Was due ${Math.abs(d)} ${Math.abs(d) === 1 ? "day" : "days"} ago` };
        case "PART_PAID": return { tone: "warn", badge: "Part paid", text: "Only part of the bill was paid" };
        case "DUE":
            if (d === 0) return { tone: "bad", badge: "Due today", text: "Due today" };
            if (d === 1) return { tone: "bad", badge: "Due tomorrow", text: "Due tomorrow" };
            return { tone: d <= 5 ? "warn" : "neutral", badge: d <= 5 ? "Due soon" : null, text: `Due in ${d} days` };
        default: return { tone: "neutral", badge: null, text: "No bill yet" };
    }
}

/** 0.624 → 62; a bar turns amber past 30% and red past 75%. */
export function limitTone(utilisation) {
    if (utilisation == null) return null;
    return utilisation >= 0.75 ? "bad" : utilisation >= 0.3 ? "warn" : "good";
}

/** Typical monthly card interest in India; the backend's CardMath uses the same. */
export const MONTHLY_RATE = 0.035;

/** What paying only the minimum leaves owing, and its interest a month. */
export function minimumOnly(card) {
    const minimumLeft = card.minimum != null ? Math.max(0, card.minimum - (card.paid || 0)) : 0;
    const rest = Math.max(0, (card.left || 0) - minimumLeft);
    return { minimumLeft, rest, interest: Math.round(rest * MONTHLY_RATE) };
}

