import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import MockAdapter from "axios-mock-adapter";

import API from "../services/api";
import CreditCardsPage from "./CreditCardsPage";
import { limitTone, saveCard, statusOf } from "../services/cards";

const HDFC = {
    id: 1, name: "HDFC Bank card", last4: "4821", limit: 150000, bill: 18400, minimum: 920,
    dueDate: "2026-12-12", statementDate: "2026-11-22", paid: 0, left: 18400, status: "DUE",
    daysLeft: 4, utilisation: 0.123, interestPerMonth: 644, source: "ALERT",
};
const SBI = { ...HDFC, id: 2, name: "SBI Card", last4: "3310", bill: 9860, paid: 9860, left: 0, status: "PAID", daysLeft: -6, utilisation: 0, interestPerMonth: null };
const OVERVIEW = { cards: [HDFC, SBI], totalDue: 18400, utilisation: 0.087, nextDue: "2026-12-12" };

let mock;
beforeEach(() => { mock = new MockAdapter(API); });
afterEach(() => mock.restore());

describe("Credit cards page", () => {
    it("shows what's due, the cost of paying only the minimum, and the paid card", async () => {
        mock.onGet("/cards").reply(200, OVERVIEW);
        render(<CreditCardsPage />);
        expect(await screen.findByText("HDFC Bank card")).toBeInTheDocument();
        expect(screen.getByText("••4821")).toBeInTheDocument();
        expect(screen.getByText("Due soon")).toBeInTheDocument();
        // the same figure as the bell: 3.5% of what's left after the minimum
        expect(screen.getByText(/leaves ₹17,480, costing about ₹612 a month/)).toBeInTheDocument();
        expect(screen.getByText("Paid")).toBeInTheDocument();
        expect(screen.getByText(/Next due 12 Dec/)).toBeInTheDocument();
    });

    it("marks a bill paid", async () => {
        mock.onGet("/cards").reply(200, OVERVIEW);
        mock.onPost("/cards/1/paid").reply(200, { ...OVERVIEW, totalDue: 0, nextDue: null,
            cards: [{ ...HDFC, paid: 18400, left: 0, status: "PAID", interestPerMonth: null }, SBI] });
        const onChange = vi.fn();
        render(<CreditCardsPage onChange={onChange} />);
        fireEvent.click(await screen.findByRole("button", { name: "I paid it" }));
        await waitFor(() => expect(screen.getAllByText("Paid")).toHaveLength(2));
        expect(onChange).toHaveBeenCalledTimes(1);   // the bell drops its reminder
        expect(screen.getByText(/Nothing due right now/)).toBeInTheDocument();
    });

    it("explains what it does when there are no cards", async () => {
        mock.onGet("/cards").reply(200, { cards: [], totalDue: 0, utilisation: null, nextDue: null });
        render(<CreditCardsPage />);
        expect(await screen.findByText("No cards yet")).toBeInTheDocument();
    });
});

describe("cards service", () => {
    it("sends blanks as null and amounts as numbers", async () => {
        mock = new MockAdapter(API);
        let sent;
        mock.onPost("/cards").reply((c) => { sent = JSON.parse(c.data); return [200, OVERVIEW]; });
        await saveCard(null, { name: " Axis Ace ", last4: "7702", limit: "50000", bill: "", minimum: "", dueDate: "" });
        expect(sent).toEqual({ name: "Axis Ace", last4: "7702", limit: 50000, bill: null, minimum: null, dueDate: null });
    });

    it("reads status and limit use", () => {
        expect(statusOf({ status: "DUE", daysLeft: 1 }).badge).toBe("Due tomorrow");
        expect(statusOf({ status: "DUE", daysLeft: 9 }).badge).toBeNull();
        expect(statusOf({ status: "OVERDUE", daysLeft: -2 }).text).toBe("Was due 2 days ago");
        expect([0.1, 0.45, 0.8, null].map(limitTone)).toEqual(["good", "warn", "bad", null]);
    });
});
