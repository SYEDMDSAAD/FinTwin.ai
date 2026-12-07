import { describe, it, expect } from "vitest";
import { render, screen } from "@testing-library/react";
import { PlanView, billsLabel } from "./PaydayPanel";

describe("salary split: what comes out first", () => {
    it("names card bills and SIPs only when there are some", () => {
        expect(billsLabel({})).toBe("Rent and bills");
        expect(billsLabel({ sips: 5000 })).toBe("Rent, bills and SIPs");
        expect(billsLabel({ cards: 18400, sips: 5000 })).toBe("Rent, bills, card bills and SIPs");
    });

    it("shows the card bill inside the set-aside amount", () => {
        render(<PlanView plan={{ salary: 60000, bills: 37900, cards: 18400, sips: 5000, goals: [], buffer: 2000, weekly: [5025, 5025, 5025, 5025] }} />);
        expect(screen.getByText(/Rent, bills, card bills and SIPs \(card bills ₹18,400, SIPs ₹5,000\)/)).toBeInTheDocument();
    });
});
