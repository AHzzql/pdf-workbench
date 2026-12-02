import { useEffect, useRef } from "react";
import { AccountSheet } from "./components/AccountSheet";
import { CommandBar } from "./components/CommandBar";
import { Note } from "./components/Note";
import { Proof } from "./components/Proof";
import { Dock, Masthead } from "./components/Shell";
import { Stage } from "./components/Stage";
import { Ticket } from "./components/Ticket";
import { actions, getWorkspace, update, useWorkspace } from "./store";

function isTyping(target: EventTarget | null) {
  const element = target as HTMLElement | null;
  if (!element) return false;
  return (
    element.isContentEditable ||
    ["INPUT", "TEXTAREA", "SELECT"].includes(element.tagName)
  );
}

export function App() {
  const { stageHeight, ticketOpen, cmdOpen, accountOpen, noteOpen, toast } =
    useWorkspace();
  const work = useRef<HTMLDivElement>(null);
  const dragging = useRef(false);

  useEffect(() => {
    void actions.refreshSession();
  }, []);

  useEffect(() => {
    function keydown(event: KeyboardEvent) {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        update({ cmdOpen: !cmdOpen });
        return;
      }
      if ((event.metaKey || event.ctrlKey) && event.key === "Enter") {
        event.preventDefault();
        void actions.run();
        return;
      }
      if (event.key === "Escape") {
        if (cmdOpen || accountOpen || noteOpen) {
          event.preventDefault();
          update({ cmdOpen: false, accountOpen: false, noteOpen: false });
        }
        return;
      }
      if (isTyping(event.target) || cmdOpen || accountOpen) return;
      const state = getWorkspace();
      if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
        event.preventDefault();
        const next =
          state.page + (event.key === "ArrowLeft" ? -1 : 1);
        if (next >= 1) actions.setPage(next);
      }
    }
    window.addEventListener("keydown", keydown);
    return () => window.removeEventListener("keydown", keydown);
  }, [cmdOpen, accountOpen, noteOpen]);

  function pointerMove(event: PointerEvent) {
    if (!dragging.current || !work.current) return;
    const rect = work.current.getBoundingClientRect();
    const percent = ((event.clientY - rect.top) / rect.height) * 100;
    update({ stageHeight: Math.min(78, Math.max(26, percent)) });
  }

  function endDrag() {
    dragging.current = false;
    window.removeEventListener("pointermove", pointerMove);
    window.removeEventListener("pointerup", endDrag);
  }

  return (
    <div className={`app${ticketOpen ? " ticket-open" : ""}`}>
      <Masthead />
      <Dock />
      <div className="work" ref={work}>
        <Stage />
        <div
          className="splitter"
          role="separator"
          aria-label="调整台面与校样高度"
          aria-orientation="horizontal"
          tabIndex={0}
          onPointerDown={() => {
            dragging.current = true;
            window.addEventListener("pointermove", pointerMove);
            window.addEventListener("pointerup", endDrag);
          }}
          onKeyDown={(event) => {
            if (event.key === "ArrowUp" || event.key === "ArrowDown") {
              event.preventDefault();
              update({
                stageHeight: Math.min(
                  78,
                  Math.max(26, stageHeight + (event.key === "ArrowUp" ? 4 : -4)),
                ),
              });
            }
          }}
        />
        <Proof />
      </div>
      <Ticket />
      <CommandBar />
      <AccountSheet />
      <Note />
      {toast ? (
        <div
          role="status"
          style={{
            position: "fixed",
            left: "50%",
            bottom: 26,
            transform: "translateX(-50%)",
            zIndex: 800,
            padding: "9px 14px",
            background: "var(--ink)",
            color: "var(--paper)",
            border: "2px solid var(--ink)",
            boxShadow: "4px 4px 0 var(--red)",
            font: "700 9.5px/1.4 var(--f-mono)",
            letterSpacing: ".1em",
            textTransform: "uppercase",
          }}
        >
          {toast}
        </div>
      ) : null}
    </div>
  );
}
