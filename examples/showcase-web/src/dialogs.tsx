// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// The showcase's dialogs, each a promise the app awaits: sign in to a server, confirm a warning (05-browser.md, Asking
// the user), and ask for a name. Their buttons are named as verbs (03-errors.md, Message voice).
import { useState, type FormEvent, type ReactNode } from "react";

type Dialog =
  | { kind: "signIn"; server: string; resolve: (value: { user: string; password: string } | null) => void }
  | { kind: "confirm"; title: string; message: string; action: string; resolve: (value: boolean) => void }
  | { kind: "prompt"; title: string; label: string; value: string; action: string; resolve: (value: string | null) => void };

export interface Dialogs {
  signIn(server: string): Promise<{ user: string; password: string } | null>;
  confirm(title: string, message: string, action: string): Promise<boolean>;
  prompt(title: string, label: string, value: string, action: string): Promise<string | null>;
}

/** The dialogs, and the element that shows the open one. */
export function useDialogs(): [Dialogs, ReactNode] {
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const [dialogs] = useState<Dialogs>(() => ({
    signIn: (server) => new Promise((resolve) => setDialog({ kind: "signIn", server, resolve })),
    confirm: (title, message, action) =>
      new Promise((resolve) => setDialog({ kind: "confirm", title, message, action, resolve })),
    prompt: (title, label, value, action) =>
      new Promise((resolve) => setDialog({ kind: "prompt", title, label, value, action, resolve })),
  }));
  const close = () => setDialog(null);
  let element: ReactNode = null;
  if (dialog?.kind === "signIn") {
    element = <SignInDialog server={dialog.server} done={(value) => { close(); dialog.resolve(value); }} />;
  } else if (dialog?.kind === "confirm") {
    element = (
      <Modal title={dialog.title} onCancel={() => { close(); dialog.resolve(false); }}>
        <p>{dialog.message}</p>
        <div className="buttons">
          <button type="button" onClick={() => { close(); dialog.resolve(false); }}>Cancel</button>
          <button type="button" className="primary" autoFocus onClick={() => { close(); dialog.resolve(true); }}>
            {dialog.action}
          </button>
        </div>
      </Modal>
    );
  } else if (dialog?.kind === "prompt") {
    element = <PromptDialog dialog={dialog} done={(value) => { close(); dialog.resolve(value); }} />;
  }
  return [dialogs, element];
}

function Modal(props: { title: string; onCancel: () => void; children: ReactNode }) {
  return (
    <div className="backdrop" onKeyDown={(event) => event.key === "Escape" && props.onCancel()}>
      <div className="dialog" role="dialog" aria-label={props.title}>
        <h2>{props.title}</h2>
        {props.children}
      </div>
    </div>
  );
}

function SignInDialog(props: { server: string; done: (value: { user: string; password: string } | null) => void }) {
  const [user, setUser] = useState("demo");
  const [password, setPassword] = useState("demo");
  const submit = (event: FormEvent) => {
    event.preventDefault();
    props.done({ user, password });
  };
  return (
    <Modal title={`Sign in to ${props.server}`} onCancel={() => props.done(null)}>
      <form onSubmit={submit}>
        <p className="hint">The desktop showcase's demo server signs you in as demo / demo.</p>
        <label>User <input value={user} onChange={(event) => setUser(event.target.value)} autoFocus /></label>
        <label>
          Password <input type="password" value={password} onChange={(event) => setPassword(event.target.value)} />
        </label>
        <div className="buttons">
          <button type="button" onClick={() => props.done(null)}>Cancel</button>
          <button type="submit" className="primary">Sign In</button>
        </div>
      </form>
    </Modal>
  );
}

function PromptDialog(props: {
  dialog: Extract<Dialog, { kind: "prompt" }>;
  done: (value: string | null) => void;
}) {
  const [value, setValue] = useState(props.dialog.value);
  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (value.trim() !== "") props.done(value.trim());
  };
  return (
    <Modal title={props.dialog.title} onCancel={() => props.done(null)}>
      <form onSubmit={submit}>
        <label>{props.dialog.label} <input value={value} onChange={(event) => setValue(event.target.value)} autoFocus /></label>
        <div className="buttons">
          <button type="button" onClick={() => props.done(null)}>Cancel</button>
          <button type="submit" className="primary" disabled={value.trim() === ""}>{props.dialog.action}</button>
        </div>
      </form>
    </Modal>
  );
}
