import { useCallback, useEffect, useState } from "react";
import { RefreshCw } from "lucide-react";
import toast from "react-hot-toast";
import API from "../../services/api";

// Admin → AI Agents: what each agent did lately and how often users kept its
// answers. Counts only; the demo account is left out of every figure.

export const STATUS = {
    working: { label: "Working", color: "var(--good)" },
    quiet: { label: "Quiet", color: "var(--text-dim)" },
    check: { label: "Needs a look", color: "var(--warn)" },
    off: { label: "Off", color: "var(--text-dim)" },
};

const when = (iso) => {
    if (!iso) return null;
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? null : d.toLocaleString("en-IN", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
};

export function AgentCard({ agent }) {
    const s = STATUS[agent.status] || STATUS.quiet;
    const last = when(agent.lastActive);
    return (
        <article className="card" style={{ padding: 18, display: "flex", flexDirection: "column", gap: 12 }}>
            <div style={{ display: "flex", alignItems: "flex-start", gap: 10 }}>
                <div style={{ flex: 1, minWidth: 0 }}>
                    <h3 style={{ margin: 0, fontSize: 14, fontWeight: 700, color: "var(--text-primary)" }}>{agent.name}</h3>
                    <p style={{ margin: "4px 0 0", fontSize: 12, color: "var(--text-dim)", lineHeight: 1.5 }}>{agent.does}</p>
                </div>
                <span style={{ flexShrink: 0, display: "inline-flex", alignItems: "center", gap: 6, fontSize: 11, fontWeight: 700, color: s.color }}>
                    <span aria-hidden style={{ width: 7, height: 7, borderRadius: "50%", background: s.color }} />
                    {s.label}
                </span>
            </div>
            {agent.statusNote && (
                <p style={{ margin: 0, fontSize: 12, color: agent.status === "check" ? "var(--warn)" : "var(--text-primary)" }}>{agent.statusNote}</p>
            )}
            {agent.figures?.length > 0 && (
                <dl style={{ margin: 0, display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(130px, 1fr))", gap: "10px 16px" }}>
                    {agent.figures.map((f) => (
                        <div key={f.label}>
                            <dt style={{ fontSize: 11, color: "var(--text-dim)" }}>{f.label}</dt>
                            <dd style={{ margin: "2px 0 0", fontSize: 16, fontWeight: 650, color: "var(--text-primary)", fontVariantNumeric: "tabular-nums" }}>{f.value}</dd>
                        </div>
                    ))}
                </dl>
            )}
            {last && <p style={{ margin: 0, fontSize: 11, color: "var(--text-dim)" }}>Last active {last}</p>}
        </article>
    );
}

export default function AdminAgents() {
    const [agents, setAgents] = useState(null);
    const [loading, setLoading] = useState(false);

    const load = useCallback(async () => {
        setLoading(true);
        try {
            const { data } = await API.get("/admin/agents");
            setAgents(Array.isArray(data) ? data : []);
        } catch {
            toast.error("Couldn't load the agents");
            setAgents((a) => a || []);
        } finally {
            setLoading(false);
        }
    }, []);

    useEffect(() => { load(); }, [load]);

    const needsLook = (agents || []).filter((a) => a.status === "check").length;

    return (
        <div className="fade-in">
            <div style={{ display: "flex", alignItems: "center", gap: 12, marginBottom: 16, flexWrap: "wrap" }}>
                <p style={{ margin: 0, flex: 1, minWidth: 220, fontSize: 13, color: "var(--text-dim)" }}>
                    {agents == null ? "Loading…"
                        : needsLook ? `${needsLook} ${needsLook === 1 ? "agent needs" : "agents need"} a look.`
                        : "Every agent is running normally."}
                    {" "}Agents only suggest or record; every change they make to a user's data can be reviewed and undone.
                </p>
                <button type="button" className="ab ab-gray" onClick={load} disabled={loading}
                        style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>
                    <RefreshCw size={14} className={loading ? "spin" : undefined} /> Refresh
                </button>
            </div>
            <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(min(100%, 340px), 1fr))", gap: 14 }}>
                {(agents || []).map((a) => <AgentCard key={a.key} agent={a} />)}
            </div>
        </div>
    );
}
