import { useState } from "react";
import { toast } from "react-hot-toast";
import { Repeat } from "lucide-react";
import { Button, Badge, cx } from "./ui";
import { saveContribution, stopContribution, answerContribution, monthLabel, STATUS, ordinal } from "../services/goalContributions";

const INPUT = "w-full min-w-0 h-11 rounded-control bg-surface border border-transparent px-3 text-body text-ink placeholder:text-ink-3 focus:outline-none focus:border-accent";
const inr = (n) => `₹${Math.round(Number(n) || 0).toLocaleString("en-IN")}`;

/**
 * "Every month" on a goal card: a standing contribution FinTwin checks against
 * the bank each month. view = { plan, months } from /goals/contributions, or
 * undefined when the goal has none. onChanged(view) after any write, so the
 * caller can refresh the goal's progress.
 */
export default function GoalMonthly({ goal, view, onChanged }) {
    const plan = view?.plan;
    const [editing, setEditing] = useState(false);
    const [form, setForm] = useState({ amount: "", day: "", payeeHint: "" });
    const [busy, setBusy] = useState(false);

    const open = () => {
        setForm({
            amount: plan?.amount ? String(Math.round(plan.amount)) : String(Math.round(goal.monthlyTarget || 0) || ""),
            day: plan?.day ? String(plan.day) : String(new Date().getDate()),
            payeeHint: plan?.payeeHint || "",
        });
        setEditing(true);
    };

    const run = async (fn, okMessage) => {
        setBusy(true);
        try {
            const next = await fn();
            if (okMessage) toast.success(okMessage);
            onChanged?.(next);
            return true;
        } catch (err) {
            toast.error(err?.response?.data?.message || "Couldn't save that. Try again.");
            return false;
        } finally {
            setBusy(false);
        }
    };

    const save = async () => {
        if (await run(() => saveContribution(goal.id, form), plan ? "Monthly contribution updated" : "FinTwin will look for it every month")) {
            setEditing(false);
        }
    };

    const amountOk = parseFloat(form.amount) >= 1;
    const dayOk = Number(form.day) >= 1 && Number(form.day) <= 31;

    if (editing) {
        return (
            <div className="mb-3 p-3 rounded-control bg-surface-sunken space-y-2">
                <p className="text-small text-ink-2">
                    How much goes into this goal each month, and on which day. FinTwin finds the payment in your bank
                    data and counts it here; if it can't, it asks you.
                </p>
                <div className="grid grid-cols-2 gap-2">
                    <input className={INPUT} type="number" inputMode="numeric" min="1" placeholder="Amount ₹"
                           aria-label="Monthly amount" value={form.amount} onChange={(e) => setForm((f) => ({ ...f, amount: e.target.value }))} />
                    <input className={INPUT} type="number" inputMode="numeric" min="1" max="31" placeholder="Day (1–31)"
                           aria-label="Day of the month" value={form.day} onChange={(e) => setForm((f) => ({ ...f, day: e.target.value }))} />
                </div>
                <input className={INPUT} placeholder="Words on the bank entry, e.g. RD or PPF (optional)" maxLength={60}
                       aria-label="Words on the bank entry" value={form.payeeHint} onChange={(e) => setForm((f) => ({ ...f, payeeHint: e.target.value }))} />
                <p className="text-small text-ink-3">
                    Without these words, only a transfer to your own account or an investment of exactly this amount counts.
                </p>
                <div className="flex gap-2">
                    <Button size="sm" disabled={busy || !amountOk || !dayOk} onClick={save}>{busy ? "Saving…" : "Save"}</Button>
                    <Button size="sm" variant="ghost" onClick={() => setEditing(false)}>Cancel</Button>
                    {plan && !plan.fromSip && (
                        <button type="button" className="ml-auto text-small text-bad" disabled={busy}
                                onClick={async () => { if (await run(async () => { await stopContribution(goal.id); return null; }, "Stopped")) setEditing(false); }}>
                            Stop
                        </button>
                    )}
                </div>
            </div>
        );
    }

    if (!plan) {
        return (
            <div className="mb-3">
                <Button size="sm" variant="secondary" icon={Repeat} onClick={open}>Every month</Button>
            </div>
        );
    }

    return (
        <div className="mb-3 p-3 rounded-control bg-surface-sunken">
            <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <p className="text-small text-ink-3">{plan.fromSip ? "Linked SIP, checked each month" : "Every month"}</p>
                    <p className="text-body text-ink num">
                        {inr(plan.amount)} on the {ordinal(plan.day)}
                        {plan.fromSip && plan.sipFund ? <> · {plan.sipFund}</> : plan.payeeHint ? <> · “{plan.payeeHint}”</> : null}
                    </p>
                </div>
                {!plan.fromSip && <Button size="sm" variant="ghost" className="-mr-2" onClick={open}>Change</Button>}
            </div>
            <ul className="mt-2 space-y-1.5">
                {(view.months || []).map((m) => {
                    const s = STATUS[m.status] || STATUS.WAITING;
                    // A month the agent matched would just be matched again, so only answers can be undone
                    const canUndo = ["CONFIRMED", "SKIPPED"].includes(m.status) && !plan.fromSip;
                    return (
                        <li key={m.month} className="flex flex-wrap items-center gap-2">
                            <span className="w-10 text-small text-ink-2">{monthLabel(m.month)}</span>
                            <Badge tone={s.tone}>{s.label}</Badge>
                            <span className="text-small text-ink-3 num">{inr(m.amount)}</span>
                            {m.status === "ASK" && !plan.fromSip && (
                                <span className="ml-auto flex gap-2">
                                    <Button size="sm" disabled={busy}
                                            onClick={() => run(() => answerContribution(goal.id, m.month, "paid"), "Counted")}>
                                        I paid it
                                    </Button>
                                    <Button size="sm" variant="ghost" disabled={busy}
                                            onClick={() => run(() => answerContribution(goal.id, m.month, "skip"), "Skipped this month")}>
                                        Skip
                                    </Button>
                                </span>
                            )}
                            {canUndo && (
                                <button type="button" className={cx("ml-auto text-small text-ink-3 underline")} disabled={busy}
                                        onClick={() => run(() => answerContribution(goal.id, m.month, "undo"))}>
                                    Undo
                                </button>
                            )}
                        </li>
                    );
                })}
            </ul>
        </div>
    );
}
