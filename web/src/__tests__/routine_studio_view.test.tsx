// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { RoutineStudioView } from "../components/RoutineStudioView";

afterEach(() => {
  vi.restoreAllMocks();
});

describe("RoutineStudioView v10", () => {
  it("renders non-truncating scrollable tabs, filter chips, and media presets", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(JSON.stringify({ ok: true, revision: 2, routines: [] }), { status: 200 })),
    );

    render(<RoutineStudioView />);

    expect(screen.getByRole("tab", { name: /Routines/i }).className).toContain("whitespace-nowrap");
    expect(screen.getByRole("tab", { name: /Templates/i }).className).toContain("whitespace-nowrap");
    expect(screen.getByRole("button", { name: "Media & TV" }).className).toContain("whitespace-nowrap");
    expect(screen.getByRole("button", { name: "Personal" }).className).toContain("whitespace-nowrap");

    expect(screen.getByText("Cinema Movie Start")).toBeTruthy();
  });

  it("opens visual step builder using RoutineStepCard and supports offline AI draft", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => {
        throw new Error("offline");
      }),
    );

    render(<RoutineStudioView />);

    fireEvent.click(screen.getByRole("tab", { name: /Templates/i }));
    const input = screen.getByPlaceholderText(/Cinema movie night/i);
    fireEvent.change(input, { target: { value: "Cinema movie night with Ambilight and EQ" } });
    fireEvent.click(screen.getByRole("button", { name: /Draft Routine/i }));

    await waitFor(() => {
      expect(screen.getByText("Visual Step Builder")).toBeTruthy();
    });

    expect(screen.getByText("Ambilight Preset")).toBeTruthy();
    expect(screen.getByText("Audio EQ Profile")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "+ Cast Transfer" }));
    expect(screen.getByText("Transfer Cast")).toBeTruthy();
  });
});
