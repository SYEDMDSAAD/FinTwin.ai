import { useEffect, useState } from "react";
import { CreditCard, Plus, X, Pencil } from "lucide-react";
import toast from "react-hot-toast";
import { Badge, Button, EmptyState, Progress, SectionHeader, cx } from "../components/ui";
import { rupees } from "../utils/money";
import { deleteCard, fetchCards, limitTone, markPaid, minimumOnly, saveCard, statusOf } from "../services/cards";

const DAY = new Intl.DateTimeFormat("en-IN", { day: "numeric", month: "short" });
const day = (iso) => (iso ? DAY.format(new Date(`${iso}T00:00:00`)) : "");
const errorOf = (e, fallback) => e?.response?.data?.message || fallback;

const INPUT = "w-full h-11 rounded-control bg-surface-sunken border border-transparent px-3 text-body text-ink placeholder:text-ink-3 focus:outline-none focus:border-accent";

function Field({ label, children, wide }) {
    return (
        <label className={cx("block", wide && "col-span-2")}>
            <span className="block text-small text-ink-2 mb-1">{label}</span>
            {children}
        </label>
    );
}

function CardForm({ card, onClose, onSaved }) {
    const [form, setForm] = useState({
        name: card?.name || "", last4: card?.last4 || "", limit: card?.limit ?? "",
        bill: card?.bill ?? "", minimum: card?.minimum ?? "", dueDate: card?.dueDate || "",
    });
    const [saving, setSaving] = useState(false);
    const set = (k) => (e) => setForm({ ...form, [k]: e.target.value });
    const last4Ok = form.last4 === "" || /^\d{4}$/.test(form.last4);

    async function save() {
        setSaving(true);
        try {
            onSaved(await saveCard(card?.id, form));
            toast.success(card ? "Card updated" : "Card added");
        } catch (e) {
            toast.error(errorOf(e, "Couldn't save the card"));
        } finally {
            setSaving(false);
        }
    }

    return (
        <div className="fixed inset-0 z-[100] flex items-end sm:items-center justify-center bg-black/40 p-0 sm:p-4" role="dialog" aria-modal="true" aria-label={card ? "Edit card" : "Add a card"}>
            <div className="w-full max-w-md max-h-[90vh] overflow-y-auto rounded-t-[24px] sm:rounded-card bg-surface p-5">
                <div className="flex items-center justify-between mb-2">
                    <h3 className="text-title text-ink">{card ? "Edit card" : "Add a card"}</h3>
                    <button type="button" onClick={onClose} aria-label="Close" className="w-9 h-9 -mr-2 rounded-full flex items-center justify-center text-ink-3 hover:bg-surface-sunken"><X size={18} /></button>
                </div>
                <p className="text-small text-ink-3 mb-4">Only the last 4 digits. FinTwin never asks for the card number, CVV or login.</p>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="Card" wide><input className={INPUT} placeholder="HDFC Millennia" maxLength={60} value={form.name} onChange={set("name")} /></Field>
                    <Field label="Last 4 digits">
                        <input className={INPUT} inputMode="numeric" maxLength={4} placeholder="4821" value={form.last4}
                               onChange={(e) => setForm({ ...form, last4: e.target.value.replace(/\D/g, "") })} aria-invalid={!last4Ok} />
                    </Field>
                    <Field label="Limit ₹"><input type="number" inputMode="numeric" className={INPUT} placeholder="150000" value={form.limit} onChange={set("limit")} /></Field>
                    <Field label="This bill ₹"><input type="number" inputMode="numeric" className={INPUT} placeholder="18400" value={form.bill} onChange={set("bill")} /></Field>
                    <Field label="Minimum ₹"><input type="number" inputMode="numeric" className={INPUT} placeholder="920" value={form.minimum} onChange={set("minimum")} /></Field>
                    <Field label="Due on" wide><input type="date" className={INPUT} value={form.dueDate} onChange={set("dueDate")} /></Field>
                </div>
                <div className="flex gap-2 mt-5">
                    <Button variant="secondary" className="flex-1" onClick={onClose}>Cancel</Button>
                    <Button className="flex-1" disabled={!form.name.trim() || !last4Ok || saving} onClick={save}>
                        {saving ? "Saving…" : card ? "Save" : "Add card"}
                    </Button>
                </div>
            </div>
        </div>
    );
}

function CardRow({ card, onPaid, onEdit, onDelete }) {
    const s = statusOf(card);
    const use = card.utilisation;
    const open = card.status === "DUE" || card.status === "PART_PAID" || card.status === "OVERDUE";
    const { minimumLeft, rest, interest } = minimumOnly(card);
    return (
        <li className="px-4 py-4">
            <div className="flex items-start gap-3">
                <span aria-hidden className="shrink-0 w-10 h-10 rounded-full bg-surface-sunken text-ink-2 flex items-center justify-center"><CreditCard size={18} /></span>
                <span className="min-w-0 flex-1">
                    {/* A long name is cut short, never the digits that tell two cards apart */}
                    <span className="flex gap-1 text-body text-ink">
                        <span className="truncate">{card.name}</span>
                        {card.last4 && <span className="shrink-0">••{card.last4}</span>}
                    </span>
                    <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
                        <span className={cx("text-small", s.tone === "bad" ? "text-bad" : "text-ink-3")}>
                            {s.text}{card.dueDate && card.status !== "NO_BILL" ? ` · ${day(card.dueDate)}` : ""}
                        </span>
                        {s.badge && <Badge tone={s.tone}>{s.badge}</Badge>}
                    </span>
                </span>
                <span className="shrink-0 text-right">
                    <span className="block text-body font-semibold text-ink num">{rupees(open ? card.left : card.bill || 0)}</span>
                    <span className="block text-caption text-ink-3">{open ? "to pay" : card.status === "PAID" ? "last bill" : "no bill"}</span>
                </span>
            </div>

            {open && (
                <p className="mt-2 ml-[52px] text-small text-ink-2">
                    {minimumLeft > 0
                        ? <>Minimum {rupees(minimumLeft)}. Paying only that leaves {rupees(rest)}, costing about {rupees(interest)} a month in interest.</>
                        : <>What's left costs about {rupees(interest)} a month in interest until it's paid.</>}
                </p>
            )}

            {use != null && (
                <div className="mt-3 ml-[52px]">
                    <div className="flex flex-wrap justify-between gap-x-3 text-caption text-ink-3 mb-1">
                        <span>{Math.round(use * 100)}% of {rupees(card.limit)} limit used</span>
                        {use >= 0.3 && <span className="text-warn">Above 30% can lower your score</span>}
                    </div>
                    <Progress value={use * 100} tone={limitTone(use)} label={`${card.name} limit used`} />
                </div>
            )}

            <div className="mt-3 ml-[52px] flex flex-wrap gap-2">
                {open && <Button size="sm" onClick={() => onPaid(card)}>I paid it</Button>}
                <Button size="sm" variant="secondary" icon={Pencil} onClick={() => onEdit(card)}>{card.status === "NO_BILL" ? "Add bill" : "Edit"}</Button>
                <button type="button" onClick={() => onDelete(card)} className="h-8 px-3 rounded-full text-small text-ink-3 hover:bg-surface-sunken">Remove</button>
            </div>
        </li>
    );
}

/**
 * Spend → Cards: each credit card's bill, due date, what's paid and how much of the limit is used.
 * onChange: called after a card is saved, paid or removed, so the bell's reminders keep up.
 */
export default function CreditCardsPage({ onChange }) {
    const [data, setData] = useState(null);
    const [error, setError] = useState("");
    const [editing, setEditing] = useState(null); // null | {} (new) | card

    useEffect(() => {
        let live = true;
        fetchCards().then((d) => live && setData(d)).catch((e) => live && setError(errorOf(e, "Couldn't load your cards")));
        return () => { live = false; };
    }, []);

    async function paid(card) {
        try {
            setData(await markPaid(card.id));
            onChange?.();
            toast.success(`${card.name} marked paid`);
        } catch (e) {
            toast.error(errorOf(e, "Couldn't mark it paid"));
        }
    }

    async function remove(card) {
        try {
            await deleteCard(card.id);
            setData((d) => ({ ...d, cards: d.cards.filter((c) => c.id !== card.id) }));
            onChange?.();
            toast.success("Card removed");
        } catch (e) {
            toast.error(errorOf(e, "Couldn't remove the card"));
        }
    }

    const cards = data?.cards || [];

    return (
        <div className="max-w-2xl mb-8">
            {cards.length > 0 && (
                <section aria-label="Card bills" className="px-1 mb-8">
                    <p className="text-small text-ink-3">To pay on your cards</p>
                    <p className="text-hero text-ink num mt-1">{rupees(data.totalDue)}</p>
                    <p className="mt-2 text-body text-ink-2">
                        {data.nextDue ? <>Next due {day(data.nextDue)}</> : "Nothing due right now"}
                        {data.utilisation != null && <> · {Math.round(data.utilisation * 100)}% of your limits used</>}
                    </p>
                </section>
            )}

            <SectionHeader title="Credit cards" action={<Button size="sm" icon={Plus} onClick={() => setEditing({})}>Add card</Button>} />

            {error ? (
                <div className="rounded-card bg-surface border border-line px-6 py-10 text-center text-small text-bad">{error}</div>
            ) : !data ? (
                <div className="rounded-card bg-surface border border-line px-6 py-10 text-center text-small text-ink-3">Loading…</div>
            ) : cards.length === 0 ? (
                <EmptyState icon={CreditCard} title="No cards yet"
                            body="When your bank texts or emails a card bill, FinTwin adds the card here and reminds you 5 days and 1 day before it's due. You can also add one yourself." />
            ) : (
                <ul className="rounded-card bg-surface border border-line divide-y divide-line">
                    {cards.map((c) => <CardRow key={c.id} card={c} onPaid={paid} onEdit={setEditing} onDelete={remove} />)}
                </ul>
            )}

            <p className="mt-4 px-1 text-caption text-ink-3">
                Interest is worked out at about 3.5% a month, typical for Indian cards. Your card's own rate is on its statement.
            </p>

            {editing && (
                <CardForm card={editing.id ? editing : null} onClose={() => setEditing(null)}
                          onSaved={(d) => { setData(d); setEditing(null); onChange?.(); }} />
            )}
        </div>
    );
}
