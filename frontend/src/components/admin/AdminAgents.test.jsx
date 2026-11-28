import { describe, it, expect, vi } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

vi.mock("../../services/api", () => ({
    default: {
        get: vi.fn(async (url) => {
            if (url.startsWith("/admin/agents")) {
                return { data: [
                    { key: "sorting", name: "Sorting agent", does: "Sorts payments.", status: "working",
                      statusNote: "96% kept as sorted (50 answers)", figures: [{ label: "Payments sorted", value: "1,204" }],
                      lastActive: "2026-11-28T10:00:00" },
                    { key: "watch", name: "Watch agent", does: "Rings the bell.", status: "check",
                      statusNote: "70% confirmed unusual (20 answers): below 90%, worth a look", figures: [], lastActive: null },
                ] };
            }
            return { data: { summary: "Quiet day: 12 users.", summaryByAi: true, facts: ["12 users"],
                attention: [{ tone: "bad", text: "1 support ticket has waited more than 2 days", link: "tickets" }] } };
        }),
    },
}));
vi.mock("react-hot-toast", () => ({ default: { error: vi.fn() } }));

import AdminAgents from "./AdminAgents";
import AdminBriefing from "./AdminBriefing";

describe("Admin → AI Agents", () => {
    it("shows each agent with its status, note and figures, and counts the ones needing a look", async () => {
        render(<AdminAgents />);
        await waitFor(() => expect(screen.getByText("Sorting agent")).toBeInTheDocument());
        expect(screen.getByText("Working")).toBeInTheDocument();
        expect(screen.getByText("Needs a look")).toBeInTheDocument();
        expect(screen.getByText("1,204")).toBeInTheDocument();
        expect(screen.getByText(/1 agent needs a look/)).toBeInTheDocument();
    });
});

describe("Admin briefing", () => {
    it("shows the summary and opens the tab an attention item points at", async () => {
        const open = vi.fn();
        render(<AdminBriefing onOpenTab={open} />);
        await waitFor(() => expect(screen.getByText("Quiet day: 12 users.")).toBeInTheDocument());
        fireEvent.click(screen.getByRole("button", { name: "Open" }));
        expect(open).toHaveBeenCalledWith("tickets");
        expect(screen.getByText(/Written by FinTwin's briefing agent/)).toBeInTheDocument();
    });
});
