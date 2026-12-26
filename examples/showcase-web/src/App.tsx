// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// The Bindery showcase in the browser: the same libraries the desktop showcase edits, opened, edited, saved and moved
// between engines through Bindery's EDocument API (05-browser.md).
import { useCallback, useEffect, useState } from "react";
import {
  EDocumentException,
  recovery,
  type EDocument,
  type EDocumentDiagnostic,
} from "@humanfactor/bindery-web";
import type { VellumDocument } from "@humanfactor/bindery-web-vellum";
import { useDialogs } from "./dialogs.tsx";
import { Editor } from "./Editor.tsx";
import { createClassics } from "./samples.ts";
import { BROWSER_FOLDER, Showcase } from "./showcase.ts";
import { DEMO_SERVER } from "./vellum.ts";

/** A message to show the user, from an EDocumentException's catalog entry where there is one (03-errors.md). */
function describe(error: unknown): string {
  if (error instanceof EDocumentException) return `${error.message} (${error.code})`;
  if (error instanceof TypeError && /fetch/i.test(error.message)) {
    return `The Vellum server at ${DEMO_SERVER} can't be reached. Start the desktop showcase, which runs it, then try again.`;
  }
  if (error instanceof Error && error.name === "AbortError") return "";
  return error instanceof Error ? error.message : String(error);
}

function nameOf(uri: string): string {
  return decodeURIComponent(uri.slice(uri.lastIndexOf("/") + 1)).replace(/\.library$/, "");
}

function isVellum(document: EDocument | null): document is VellumDocument & EDocument {
  return document?.engine.id === "vellum";
}

export function App() {
  const [dialogs, dialog] = useDialogs();
  const [showcase, setShowcase] = useState<Showcase | null>(null);
  const [document, setDocument] = useState<EDocument | null>(null);
  const [revision, setRevision] = useState(0);
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [browserLibraries, setBrowserLibraries] = useState<string[]>([]);
  const [folder, setFolder] = useState<{ name: string; libraries: string[] } | null>(null);
  const [projects, setProjects] = useState<string[] | null>(null);

  const report = useCallback((failure: unknown) => setError(describe(failure)), []);
  const confirm = useCallback(async (diagnostic: EDocumentDiagnostic) => {
    if (diagnostic.error.code === "EDOC-202") {
      // The browser can't upgrade: Open shows the copy read-only at its own version (05-browser.md, Model upgrades).
      return dialogs.confirm(diagnostic.error.name, `${diagnostic.message} Open your copy read-only to save its changes` +
        " to a file.", "Open Read-Only");
    }
    const advice = recovery(diagnostic.error, diagnostic.values);
    // The recovery text leads with what to do ("Continue without it, or cancel"); its first clause names the button.
    const action = advice.split(",")[0].trim() || "Continue";
    return dialogs.confirm(diagnostic.error.name, `${diagnostic.message} ${advice}.`, action);
  }, [dialogs]);

  useEffect(() => {
    void Showcase.start((server) => dialogs.signIn(server)).then(setShowcase, report);
  }, [dialogs, report]);

  const refreshBrowser = useCallback(async () => {
    if (showcase) setBrowserLibraries(await showcase.browserLibraries());
  }, [showcase]);
  useEffect(() => { void refreshBrowser().catch(report); }, [refreshBrowser, report]);

  // Redraw the toolbar and the element states when the document or its command stack changes (SPI-11).
  useEffect(() => {
    if (document === null) return;
    const bump = () => setRevision((value) => value + 1);
    const listener = { saved: bump, dirtyChanged: bump, serverChanged: bump, statesChanged: bump, closed: bump };
    document.addListener(listener);
    document.commandStack.addCommandStackListener(bump);
    return () => {
      document.removeListener(listener);
      document.commandStack.removeCommandStackListener(bump);
    };
  }, [document]);

  /** Runs an action, showing what it did or why it failed. */
  const run = useCallback(async (action: () => Promise<string | void>) => {
    setError("");
    setBusy(true);
    try {
      const done = await action();
      if (done) setStatus(done);
    } catch (failure) {
      report(failure);
    } finally {
      setBusy(false);
      setRevision((value) => value + 1);
    }
  }, [report]);

  const open = (uri: string) => run(async () => {
    if (!showcase) return;
    const opened = await showcase.open(uri, confirm);
    setDocument(opened);
    return `Opened ${opened.displayName}${opened.isReadOnly ? ", read-only" : ""}.`;
  });

  const createSample = () => run(async () => {
    if (!showcase) return;
    const name = await dialogs.prompt("Create the Classics", "Library name", "Classics", "Create");
    if (name === null) return;
    const created = await createClassics(showcase.engines, `${BROWSER_FOLDER}${encodeURIComponent(name)}.library`);
    setDocument(created);
    await refreshBrowser();
    return `Created ${created.displayName} with eight books and their covers.`;
  });

  const openFolder = () => run(async () => {
    if (!showcase) return;
    const picker = (window as any).showDirectoryPicker as undefined | ((options?: object) => Promise<FileSystemDirectoryHandle>);
    if (picker === undefined) {
      return "This browser can't open folders on this computer. Use Chrome or Edge, or keep libraries in this browser.";
    }
    const handle = await picker({ mode: "readwrite" });
    setFolder({ name: handle.name, libraries: await showcase.pickedLibraries(handle) });
  });

  const connect = () => run(async () => {
    if (!showcase) return;
    setProjects(await showcase.sessions.projects(DEMO_SERVER));
  });

  const close = () => run(async () => {
    if (!document) return;
    if (document.isSaveNeeded) {
      const discard = await dialogs.confirm(`Close ${document.displayName}`,
        `${document.displayName} has unsaved changes. Close it without saving them?`, "Discard Changes");
      if (!discard) return;
    }
    await document.close("discard");
    const name = document.displayName;
    setDocument(null);
    return `Closed ${name}.`;
  });

  const save = () => run(async () => {
    if (!document) return;
    await document.save({ confirm });
    return `Saved ${document.displayName}.`;
  });

  const saveAs = () => run(async () => {
    if (!document) return;
    const name = await dialogs.prompt(`Save ${document.displayName} As`, "New name", `${document.displayName} copy`, "Save");
    if (name === null) return;
    const base = document.engine.id === "xmi" ? document.uri.slice(0, document.uri.lastIndexOf("/") + 1) : BROWSER_FOLDER;
    const uri = `${base}${encodeURIComponent(name)}.library`;
    if (document.engine.id === "xmi") {
      await document.saveAs(uri, { confirm });
    } else {
      setDocument(await document.saveOn(uri, { confirm }, showcase!.xmi));
    }
    await refreshBrowser();
    return `Saved as ${name}.`;
  });

  const saveOnVellum = () => run(async () => {
    if (!document || !showcase) return;
    const project = await dialogs.prompt(`Save ${document.displayName} On Vellum`, `Project on ${DEMO_SERVER}`,
      document.displayName.replace(/[^A-Za-z0-9_-]/g, "-"), "Save On Vellum");
    if (project === null) return;
    const uri = `vellum://${DEMO_SERVER}/${encodeURIComponent(project)}/${encodeURIComponent(project)}`;
    const shared = await document.saveOn(uri, { confirm }, showcase.engines.engineFor(uri));
    setDocument(shared);
    setProjects(await showcase.sessions.projects(DEMO_SERVER));
    return `Saved ${document.displayName} on Vellum as ${project}. The desktop showcase opens it with Open From... too.`;
  });

  const saveOnBrowser = () => run(async () => {
    if (!document || !showcase) return;
    const name = await dialogs.prompt(`Save ${document.displayName} On This Browser`, "Library name", document.displayName, "Save");
    if (name === null) return;
    const copy = await document.saveOn(`${BROWSER_FOLDER}${encodeURIComponent(name)}.library`, { confirm }, showcase.xmi);
    setDocument(copy);
    await refreshBrowser();
    return `Saved a copy of ${document.displayName} in this browser.`;
  });

  const commit = () => run(async () => {
    if (!isVellum(document)) return;
    const message = await dialogs.prompt(`Commit ${document.displayName}`, "Message", "Edited in the browser showcase", "Commit");
    if (message === null) return;
    if (document.isSaveNeeded) await document.save();
    await document.commit(message);
    return `Committed ${document.displayName} to ${DEMO_SERVER}.`;
  });

  const update = () => run(async () => {
    if (!isVellum(document)) return;
    await document.update();
    return `Updated ${document.displayName} from ${DEMO_SERVER}.`;
  });

  const resolve = (choice: "KEEP_MINE" | "KEEP_THEIRS") => run(async () => {
    if (!isVellum(document)) return;
    await document.resolve(choice);
    return choice === "KEEP_MINE" ? "Kept your changes." : "Kept the server's changes.";
  });

  const vellum = isVellum(document) ? document : null;
  return (
    <div className="app" data-revision={revision}>
      <header>
        <img src={`${import.meta.env.BASE_URL}bindery.svg`} alt="" width={28} height={28} />
        <h1>Bindery Showcase</h1>
        <span className="tagline">One EDocument API, in the browser too</span>
      </header>
      <aside className="sidebar">
        <section>
          <h2>In This Browser</h2>
          <button type="button" disabled={!showcase || busy} onClick={createSample}>Create the Classics…</button>
          <ul>
            {browserLibraries.map((uri) => (
              <li key={uri}><button type="button" className="link" onClick={() => open(uri)}>{nameOf(uri)}</button></li>
            ))}
          </ul>
          {browserLibraries.length === 0 && <p className="hint">Libraries kept in this browser's private storage.</p>}
        </section>
        <section>
          <h2>On This Computer</h2>
          <button type="button" disabled={!showcase || busy} onClick={openFolder}>Open a Folder…</button>
          {folder && (
            <>
              <p className="hint">{folder.name}</p>
              <ul>
                {folder.libraries.map((uri) => (
                  <li key={uri}><button type="button" className="link" onClick={() => open(uri)}>{nameOf(uri)}</button></li>
                ))}
              </ul>
            </>
          )}
          {!folder && <p className="hint">Pick the desktop showcase's Showcase folder to open its libraries here, the large one included.</p>}
        </section>
        <section>
          <h2>Vellum on {DEMO_SERVER}</h2>
          <button type="button" disabled={!showcase || busy} onClick={connect}>{projects ? "Refresh" : "Connect…"}</button>
          {projects && (
            <ul>
              {projects.map((project) => (
                <li key={project}>
                  <button type="button" className="link"
                    onClick={() => open(`vellum://${DEMO_SERVER}/${encodeURIComponent(project)}/${encodeURIComponent(project)}`)}>
                    {project}
                  </button>
                </li>
              ))}
            </ul>
          )}
          {projects?.length === 0 && <p className="hint">No projects yet. Save a library On Vellum to share it.</p>}
          {!projects && <p className="hint">The desktop showcase runs this server. Start it first.</p>}
        </section>
      </aside>
      <main>
        {document && (
          <div className="toolbar" role="toolbar" aria-label="Document">
            <strong className="title">{document.displayName}{document.isSaveNeeded ? " *" : ""}</strong>
            <span className="engine">{document.engine.name}{document.isReadOnly ? ", read-only" : ""}</span>
            <button type="button" disabled={busy || !document.isSaveNeeded || document.isReadOnly} onClick={save}>Save</button>
            <button type="button" disabled={busy || document.partitions !== undefined} onClick={saveAs}>Save As…</button>
            <button type="button" disabled={busy || document.partitions !== undefined} onClick={saveOnVellum}>Save On Vellum…</button>
            {document.engine.id !== "xmi" && <button type="button" disabled={busy} onClick={saveOnBrowser}>Save On This Browser…</button>}
            <button type="button" disabled={busy || !document.commandStack.canUndo()} onClick={() => document.commandStack.undo()}>Undo</button>
            <button type="button" disabled={busy || !document.commandStack.canRedo()} onClick={() => document.commandStack.redo()}>Redo</button>
            {vellum && <button type="button" disabled={busy || vellum.isReadOnly} onClick={commit}>Commit…</button>}
            {vellum && <button type="button" disabled={busy} onClick={update}>Update</button>}
            <button type="button" disabled={busy} onClick={close}>Close</button>
          </div>
        )}
        {vellum?.isOutOfDate && (
          <div className="notice" role="status">
            Another user committed to {vellum.displayName}. <button type="button" onClick={update}>Update</button>
          </div>
        )}
        {vellum && vellum.conflictCount > 0 && (
          <div className="notice conflict" role="alert">
            {vellum.conflictCount === 1 ? "One change conflicts" : `${vellum.conflictCount} changes conflict`} with the server's.
            <button type="button" onClick={() => resolve("KEEP_MINE")}>Keep Mine</button>
            <button type="button" onClick={() => resolve("KEEP_THEIRS")}>Keep Theirs</button>
          </div>
        )}
        {error && <div className="notice error" role="alert">{error}</div>}
        {document
          ? <Editor key={document.uri} document={document} revision={revision} onError={report} />
          : (
            <div className="welcome">
              <h2>Welcome</h2>
              <p>
                This page edits libraries of books with Bindery, the EMF persistence framework, running on Sapwood in
                your browser. Create the Classics to start, then save them on the desktop showcase's Vellum server and
                open them there, or open the desktop's libraries from its Showcase folder.
              </p>
            </div>
          )}
        <footer role="status">{busy ? "Working…" : status}</footer>
      </main>
      {dialog}
    </div>
  );
}
