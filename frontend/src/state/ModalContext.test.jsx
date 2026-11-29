import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import React from "react";
import { ModalProvider, useModal } from "./ModalContext.jsx";

function SampleModal({ title, onClose }) {
  return (
    <div>
      <span>{title}</span>
      <button onClick={onClose}>Close Modal</button>
    </div>
  );
}

function TriggerComponent() {
  const { openModal } = useModal();
  return (
    <div>
      <button
        onClick={() =>
          openModal((close) => <SampleModal title="Render Prop Modal" onClose={close} />)
        }
      >
        Open Via Callback
      </button>
      <button
        onClick={() => openModal(SampleModal, { title: "Component Props Modal" })}
      >
        Open Via Component And Props
      </button>
    </div>
  );
}

describe("ModalProvider and useModal", () => {
  it("opens modal via render callback and closes on button click", () => {
    render(
      <ModalProvider>
        <TriggerComponent />
      </ModalProvider>
    );

    fireEvent.click(screen.getByText("Open Via Callback"));
    expect(screen.getByText("Render Prop Modal")).toBeInTheDocument();

    fireEvent.click(screen.getByText("Close Modal"));
    expect(screen.queryByText("Render Prop Modal")).not.toBeInTheDocument();
  });

  it("opens modal via Component and props pattern safely", () => {
    render(
      <ModalProvider>
        <TriggerComponent />
      </ModalProvider>
    );

    fireEvent.click(screen.getByText("Open Via Component And Props"));
    expect(screen.getByText("Component Props Modal")).toBeInTheDocument();

    fireEvent.click(screen.getByText("Close Modal"));
    expect(screen.queryByText("Component Props Modal")).not.toBeInTheDocument();
  });
});
