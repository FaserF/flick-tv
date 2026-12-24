import { fireEvent, render, screen } from "@testing-library/react";
import React from "react";
import { describe, expect, it, vi } from "vitest";
import { HermesView } from "../components/HermesView";
import { ThreadMessageBubble } from "../components/ThreadMessageBubble";
import { I18nProvider } from "../i18n";
import { CANONICAL_TOPICS } from "../lib/chatTypes";

describe("HermesView ThreadChatWorkspace", () => {
  it("renders all 10 canonical topics in fallback mode", () => {
    expect(CANONICAL_TOPICS).toHaveLength(10);
    render(
      <I18nProvider>
        <HermesView />
      </I18nProvider>,
    );
    expect(screen.getByText("🛡️ Infra")).toBeTruthy();
    expect(screen.getByText("💻 Code")).toBeTruthy();
    expect(screen.getByText("🧹 Janitor")).toBeTruthy();
    expect(screen.getByText("✨ Assistenz")).toBeTruthy();
  });

  it("toggles collapsible expandable details and triggers inline actions", () => {
    const onAction = vi.fn();
    render(
      <ThreadMessageBubble
        msg={{
          msg_id: "m1",
          thread_id: "t1",
          role: "assistant",
          content: "Status ok\n<blockquote expandable>CPU 12% · RAM 34%</blockquote>",
          occurrence_count: 3,
          actions: [{ id: "fb:up", label: "👍 Hilfreich", callback_data: "fb:up" }],
        }}
        pendingConfirm={null}
        onAction={onAction}
        onConfirm={vi.fn()}
        onCancelConfirm={vi.fn()}
      />,
    );
    expect(screen.getByText("×3")).toBeTruthy();
    fireEvent.click(screen.getByText("Details (1)"));
    expect(screen.getByText("CPU 12% · RAM 34%")).toBeTruthy();
    fireEvent.click(screen.getByText("👍 Hilfreich"));
    expect(onAction).toHaveBeenCalledTimes(1);
  });
});
