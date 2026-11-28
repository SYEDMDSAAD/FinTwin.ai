import { useCallback, useEffect, useState } from "react";
import { RefreshCw, Sparkles } from "lucide-react";
import API from "../../services/api";

// The briefing agent on Admin → Overview: today in a few sentences, and what
// needs attention, each linking to the tab where it's handled.

const TONE = { bad: "var(--bad)", warn: "var(--warn)", info: "var(--info)" };

export default function AdminBriefing({ onOpenTab }) {
    const [b, setB] = useState(null);
    const [loading, setLoading] = useState(false);
    const [failed, setFailed] = useState(false);

    const load = useCallback(async (refresh = false) => {
        setLoading(true);
        try {
            const { data } = await API.get(`/admin/briefing${refresh ? "?refresh=true" : ""}`);
            setB(data);
            setFailed(false);
        } catch {
            setFailed(true);
        } finally {
            setLoading(false);
        }
    }, []);

    useEffect(() => { load(); }, [load]);

    return (
        <section className="card" style={{ padding: 20, marginBottom: 16 }} aria-label="Today's briefing">
            <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 10 }}>
                <Sparkles size={15} style={{ color: "var(--accent)" }} aria-hidden />
                <h2 style={{ margin: 0, fontSize: 13, fontWeight: 700, color: "var(--text-primary)", flex: 1 }}>Today's briefing</h2>
                <button type="button" className="ab ab-gray" onClick={() => load(true)} disabled={loading}
                        aria-label="Work the briefing out again" style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>
                    <RefreshCw size={13} className={loading ? "spin" : undefined} />
                </button>
            </div>
            {failed && !b && <p style={{ margin: 0, fontSize: 13, color: "var(--text-dim)" }}>The briefing couldn't be loaded.</p>}
            {!b && !failed && <p style={{ margin: 0, fontSize: 13, color: "var(--text-dim)" }}>Working it out…</p>}
            {b && (
                <>
                    <p style={{ margin: 0, fontSize: 14, lineHeight: 1.6, color: "var(--text-primary)" }}>{b.summary}</p>
                    {b.attention?.length > 0 && (
                        <ul style={{ listStyle: "none", margin: "14px 0 0", padding: 0, display: "flex", flexDirection: "column", gap: 8 }}>
                            {b.attention.map((a) => (
                                <li key={a.text} style={{ display: "flex", alignItems: "flex-start", gap: 10 }}>
                                    <span aria-hidden style={{ marginTop: 6, width: 7, height: 7, flexShrink: 0, borderRadius: "50%", background: TONE[a.tone] || TONE.info }} />
                                    <span style={{ flex: 1, fontSize: 13, color: "var(--text-primary)" }}>{a.text}</span>
                                    {a.link && onOpenTab && (
                                        <button type="button" className="ab ab-gray" style={{ fontSize: 12 }} onClick={() => onOpenTab(a.link)}>Open</button>
                                    )}
                                </li>
                            ))}
                        </ul>
                    )}
                    <p style={{ margin: "12px 0 0", fontSize: 11, color: "var(--text-dim)" }}>
                        {b.summaryByAi ? "Written by FinTwin's briefing agent from the figures below; numbers only, no user data." : "The figures as they stand (the AI summary wasn't available)."}
                    </p>
                    <details style={{ marginTop: 8 }}>
                        <summary style={{ cursor: "pointer", fontSize: 12, color: "var(--text-dim)" }}>The figures</summary>
                        <ul style={{ margin: "8px 0 0", paddingLeft: 18, fontSize: 12, color: "var(--text-dim)", lineHeight: 1.7 }}>
                            {(b.facts || []).map((f) => <li key={f}>{f}</li>)}
                        </ul>
                    </details>
                </>
            )}
        </section>
    );
}
