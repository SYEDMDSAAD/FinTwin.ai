import { describe, it, expect, vi } from "vitest";

vi.mock("./api", () => ({
    default: {
        get: vi.fn(async () => ({
            data: [
                { goalId: 1, plan: { key: "plan:1", fromSip: false }, months: [] },
                { goalId: 1, plan: { key: "sip:4", fromSip: true }, months: [] },
                { goalId: 2, plan: { key: "sip:5", fromSip: true }, months: [] },
                { goalId: 2, plan: { key: "plan:9", fromSip: false }, months: [] },
            ],
        })),
    },
}));

import { fetchContributions, ordinal, monthLabel } from "./goalContributions";

describe("goal contributions", () => {
    it("keeps a goal's own plan over a SIP linked to it, whatever the order", async () => {
        const byGoal = await fetchContributions();
        expect(byGoal[1].plan.key).toBe("plan:1");
        expect(byGoal[2].plan.key).toBe("plan:9");
    });
    it("says the day of the month in words", () => {
        expect([1, 2, 3, 4, 11, 12, 13, 21, 22, 31].map(ordinal))
            .toEqual(["1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "31st"]);
    });
    it("names the month", () => {
        expect(monthLabel("2026-11")).toBe("Nov");
        expect(monthLabel("junk")).toBe("junk");
    });
});
