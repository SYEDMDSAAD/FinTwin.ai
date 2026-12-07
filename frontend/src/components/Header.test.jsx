import { describe, it, expect, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

import Header from "./Header";

vi.mock("../context/ThemeContext", () => ({ useTheme: () => ({ isDark: false, toggleTheme: () => {} }) }));
vi.mock("../context/AuthContext", () => ({ useCurrentUser: () => ({ fullName: "Riya" }) }));

const open = (props) => {
    render(<MemoryRouter><Header {...props} /></MemoryRouter>);
    fireEvent.click(screen.getByRole("button", { name: /^Alerts/ }));
};

describe("Alerts menu", () => {
    it("doesn't say all caught up while alerts are still loading", () => {
        open({ alertsStatus: "loading" });
        expect(screen.getByText("Checking for alerts…")).toBeInTheDocument();
        expect(screen.queryByText(/all caught up/)).not.toBeInTheDocument();
        expect(screen.queryByText("0 alerts")).not.toBeInTheDocument();
    });

    it("says so when they couldn't be loaded", () => {
        open({ alertsStatus: "failed" });
        expect(screen.getByText(/Couldn't load your alerts/)).toBeInTheDocument();
        expect(screen.queryByText(/all caught up/)).not.toBeInTheDocument();
    });

    it("says all caught up only once loaded and empty", () => {
        open({ alertsStatus: "ready" });
        expect(screen.getByText("You're all caught up.")).toBeInTheDocument();
    });
});
