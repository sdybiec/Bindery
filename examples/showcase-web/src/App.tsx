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
import type { EmfStoreDocument } from "@humanfactor/bindery-web-emfstore";
import type { VellumDocument } from "@humanfactor/bindery-web-vellum";
import { ServerError } from "emfstore-web-client";
import { useDialogs } from "./dialogs.tsx";
import { Editor } from "./Editor.tsx";
import { EMFSTORE_SERVER, EMFSTORE_URL, type EmfStoreProjectEntry } from "./emfstore.ts";
import { createClassics } from "./samples.ts";
import { BROWSER_FOLDER, Showcase } from "./showcase.ts";
import { DEMO_SERVER } from "./vellum.ts";

/** A message to show the user, from an EDocumentException's catalog entry where there is one (03-errors.md). */
function describe(error: unknown): string {
  if (error instanceof EDocumentException) return `${error.message} (${error.code})`;
  if (error instanceof TypeError && /fetch/i.test(error.message)) {
    return `The Vellum server at ${DEMO_SERVER} can't be reached. Start the desktop showcase, which runs it, then try again.`;
  }
  if (error instanceof ServerError && error.status === 0) {
    return `The EMFStore server at ${EMFSTORE_SERVER} can't be reached. Libraries on this device still open.`;
  }
  if (error instanceof ServerError && error.sessionEnded) return "The user name or password is wrong. Try again.";
  if (error instanceof Error && error.name === "AbortError") return "";
  return error instanceof Error ? error.message : String(error);
}

function nameOf(uri: string): string {
  return decodeURIComponent(uri.slice(uri.lastIndexOf("/") + 1)).replace(/\.library$/, "");
}

/** A document with a local copy and a server to commit to. */
type SharedDocument = VellumDocument | EmfStoreDocument;

function isEmfStore(document: EDocument | null): document is EmfStoreDocument {
  return document?.engine.id === "emfstore";
}

function isShared(document: EDocument | null): document is SharedDocument {
  return document?.engine.id === "vellum" || isEmfStore(document);
}

export function App() {
  const [dialogs, dialog] = useDialogs();
  const [showcase, setShowcase] = useState<Showcase | null>(null);
  const [chosen, setChosen] = useState<EDocument | null>(null);
  // A closed document has nothing to show, and its `closed` event comes before the action that closed it ends.
  const document = chosen?.isOpen ? chosen : null;
  /** The documents that stayed open with unsaved changes when another one was shown. */
  const [left, setLeft] = useState<readonly EDocument[]>([]);
  const alsoOpen = left.filter((each) => each.isOpen && each !== document);
  const isUnsaved = [document, ...alsoOpen].some((each) => each?.isSaveNeeded);
  /**
   * Shows another document. The one before stays open if it has unsaved changes, and is listed until it is shown again.
   * Otherwise one on EMFStore is closed, since Check Out Again and Remove need that.
   */
  const setDocument = useCallback(async (next: EDocument | null) => {
    setChosen(next);
    setLeft((before) => [...new Set(document?.isSaveNeeded ? [...before, document] : before)].filter((each) => each.isOpen && each !== next));
    if (document !== next && isEmfStore(document) && !document.isSaveNeeded) await document.close("discard");
  }, [document]);
  const [revision, setRevision] = useState(0);
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [browserLibraries, setBrowserLibraries] = useState<string[]>([]);
  const [folder, setFolder] = useState<{ name: string; libraries: string[] } | null>(null);
  const [projects, setProjects] = useState<string[] | null>(null);
  const [emfProjects, setEmfProjects] = useState<EmfStoreProjectEntry[]>([]);
  /** The libraries of the EMFStore project the user picked, if it has several. */
  const [emfLibraries, setEmfLibraries] = useState<{ project: string; uris: string[] } | null>(null);

  const report = useCallback((failure: unknown) => setError(describe(failure)), []);
  const confirm = useCallback(async (diagnostic: EDocumentDiagnostic) => {
    const advice = recovery(diagnostic.error, diagnostic.values);
    // The recovery text leads with what to do ("Continue without it, or cancel"); its first clause names the button.
    const action = diagnostic.error.code === "EDOC-206" ? "Open Read-Only" : advice.split(",")[0].trim() || "Continue";
    return dialogs.confirm(diagnostic.error.name, `${diagnostic.message} ${advice}.`, action);
  }, [dialogs]);

  useEffect(() => {
    void Showcase.start((server) => dialogs.signIn(server)).then(setShowcase, report);
  }, [dialogs, report]);

  const refreshBrowser = useCallback(async () => {
    if (showcase) setBrowserLibraries(await showcase.browserLibraries());
  }, [showcase]);
  useEffect(() => { void refreshBrowser().catch(report); }, [refreshBrowser, report]);

  const refreshEmfStore = useCallback(async () => {
    if (showcase) setEmfProjects(await showcase.emfstore.projects());
  }, [showcase]);
  useEffect(() => { void refreshEmfStore().catch(report); }, [refreshEmfStore, report]);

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

  // The browser asks before it closes or reloads the page, which loses unsaved changes.
  useEffect(() => {
    if (!isUnsaved) return;
    const ask = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", ask);
    return () => window.removeEventListener("beforeunload", ask);
  }, [isUnsaved]);

  /** Runs an action, showing what it did or why it failed. */
  const run = useCallback(async (action: () => Promise<string | void>) => {
    setError("");
    setBusy(true);
    try {
      const done = await action();
      if (done) setStatus(done);
    } catch (failure) {
      setStatus("");
      report(failure);
    } finally {
      await refreshEmfStore().catch(report); // what waits on this device may have changed
      setBusy(false);
      setRevision((value) => value + 1);
    }
  }, [report, refreshEmfStore]);

  const open = (uri: string) => run(async () => {
    if (!showcase) return;
    const opened = await showcase.open(uri, confirm);
    await setDocument(opened);
    return `Opened ${opened.displayName}${opened.isReadOnly ? ", read-only" : ""}.`;
  });

  const createSample = () => run(async () => {
    if (!showcase) return;
    const name = await dialogs.prompt("Create the Classics", "Library name", "Classics", "Create");
    if (name === null) return;
    const created = await createClassics(showcase.engines, `${BROWSER_FOLDER}${encodeURIComponent(name)}.library`);
    await setDocument(created);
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

  const connectEmfStore = () => run(async () => {
    if (!showcase) return;
    await showcase.emfstore.connect();
    return `Connected to ${EMFSTORE_SERVER}.`;
  });

  /** Check Out Again and Remove need the project's libraries closed (EDOC-105). */
  const isOpenHere = (project: EmfStoreProjectEntry) =>
    [document, ...alsoOpen].some((each) => each?.uri.startsWith(`${project.uri}/`));

  const openProject = (project: EmfStoreProjectEntry) => run(async () => {
    if (!showcase) return;
    const uris = await showcase.emfstore.documents(project);
    setEmfLibraries(uris.length > 1 ? { project: project.uri, uris } : null);
    if (uris.length === 0) return `${project.name} has no libraries.`;
    if (uris.length > 1) return `${project.name} has ${uris.length} libraries. Choose one.`;
    const opened = await showcase.open(uris[0], confirm);
    await setDocument(opened);
    return `Opened ${opened.displayName}${opened.isReadOnly ? ", read-only" : ""}.`;
  });

  const checkOutAgain = (project: EmfStoreProjectEntry) => run(async () => {
    if (!showcase) return;
    // A copy that can't be opened any more can still be replaced, by the project's address if it has one library.
    const [first] = await showcase.emfstore.documents(project).catch(() => [project.uri]);
    if (first === undefined) return `${project.name} has no libraries.`;
    const opened = await showcase.emfstore.checkout(first, { confirm });
    await setDocument(opened);
    return `Checked out ${opened.displayName} again.`;
  });

  const removeCopy = (project: EmfStoreProjectEntry) => run(async () => {
    if (!showcase) return;
    await showcase.emfstore.engine.removeLocalCopy(project.uri, { confirm });
    setEmfLibraries(null);
    return `Removed ${project.name} from this device. The server still has it.`;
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
    await setDocument(null);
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
      await setDocument(await document.saveOn(uri, { confirm }, showcase!.xmi));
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
    await setDocument(shared);
    setProjects(await showcase.sessions.projects(DEMO_SERVER));
    return `Saved ${document.displayName} on Vellum as ${project}. The desktop showcase opens it with Open From... too.`;
  });

  const saveOnBrowser = () => run(async () => {
    if (!document || !showcase) return;
    const name = await dialogs.prompt(`Save ${document.displayName} On This Browser`, "Library name", document.displayName, "Save");
    if (name === null) return;
    const copy = await document.saveOn(`${BROWSER_FOLDER}${encodeURIComponent(name)}.library`, { confirm }, showcase.xmi);
    await setDocument(copy);
    await refreshBrowser();
    return `Saved a copy of ${document.displayName} in this browser.`;
  });

  const commit = () => run(async () => {
    if (!isShared(document)) return;
    const message = await dialogs.prompt(`Commit ${document.displayName}`, "Message", "Edited in the browser showcase", "Commit");
    if (message === null) return;
    if (document.isSaveNeeded) await document.save({ confirm });
    await online(document, () => document.commit(message));
    return `Committed ${document.displayName} to ${serverOf(document)}.`;
  });

  /** Runs an action that needs the document's server. Vellum's client signs in by itself. */
  const online = (shared: SharedDocument, action: () => Promise<void>) =>
    isEmfStore(shared) ? showcase!.emfstore.online(action) : action();
  const serverOf = (shared: SharedDocument) => (isEmfStore(shared) ? EMFSTORE_SERVER : DEMO_SERVER);

  const update = () => run(async () => {
    if (!isShared(document)) return;
    await online(document, () => document.update());
    return `Updated ${document.displayName} from ${serverOf(document)}.`;
  });

  const resolve = (choice: "KEEP_MINE" | "KEEP_THEIRS") => run(async () => {
    if (!isShared(document)) return;
    await online(document, () => document.resolve(choice));
    return choice === "KEEP_MINE" ? "Kept your changes." : "Kept the server's changes.";
  });

  const shared = isShared(document) ? document : null;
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
        <section>
          <h2>EMFStore on {EMFSTORE_SERVER}</h2>
          <button type="button" disabled={!showcase || busy} onClick={connectEmfStore}>
            {showcase?.emfstore.isSignedIn ? "Refresh" : "Connect…"}
          </button>
          <ul aria-label="EMFStore projects">
            {emfProjects.map((project) => (
              <li key={project.uri}>
                <button type="button" className="link" disabled={busy} onClick={() => openProject(project)}>{project.name}</button>
                {project.isOnDevice && (
                  <div className="copy">
                    <span>{project.hasPending ? "Changes to commit on this device" : "On this device"}</span>
                    <button type="button" className="link" disabled={busy || isOpenHere(project)}
                      title={isOpenHere(project) ? "Close its libraries first" : undefined} aria-label={`Check out ${project.name} again`}
                      onClick={() => checkOutAgain(project)}>Check Out Again…</button>
                    <button type="button" className="link" disabled={busy || isOpenHere(project)}
                      title={isOpenHere(project) ? "Close its libraries first" : undefined} aria-label={`Remove ${project.name} from this device`}
                      onClick={() => removeCopy(project)}>Remove</button>
                  </div>
                )}
                {emfLibraries?.project === project.uri && (
                  <ul>
                    {emfLibraries.uris.map((uri) => (
                      <li key={uri}><button type="button" className="link" disabled={busy} onClick={() => open(uri)}>{nameOf(uri)}</button></li>
                    ))}
                  </ul>
                )}
              </li>
            ))}
          </ul>
          {emfProjects.length === 0 && (
            <p className="hint">Libraries the desktop showcase saved On EMFStore. Once opened, they stay on this device and open without a connection.</p>
          )}
          {!showcase?.emfstore.isSignedIn && (
            <p className="hint">
              The desktop showcase runs this server. Before you connect the first time, <a href={EMFSTORE_URL} target="_blank"
                rel="noreferrer">open its address</a> and accept its certificate, which the showcase made itself.
            </p>
          )}
        </section>
        {alsoOpen.length > 0 && (
          <section>
            <h2>Also open</h2>
            <ul aria-label="Also open">
              {alsoOpen.map((each) => (
                <li key={each.uri}>
                  <button type="button" className="link" disabled={busy} onClick={() => run(() => setDocument(each))}>
                    {each.displayName}{each.isSaveNeeded ? " (unsaved changes)" : ""}
                  </button>
                </li>
              ))}
            </ul>
          </section>
        )}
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
            {shared && <button type="button" disabled={busy || shared.isReadOnly} onClick={commit}>Commit…</button>}
            {shared && <button type="button" disabled={busy || shared.isReadOnly} onClick={update}>Update</button>}
            <button type="button" disabled={busy} onClick={close}>Close</button>
          </div>
        )}
        {isEmfStore(document) && document.isUpgradeNeeded && (
          <div className="notice" role="status">
            The server has a newer version of this library's model, so your changes can't be committed. Save a copy On This
            Browser to keep them, or close the library and check it out again without them.
          </div>
        )}
        {shared?.isOutOfDate && !shared.isReadOnly && (
          <div className="notice" role="status">
            Another user committed to {shared.displayName}. <button type="button" onClick={update}>Update</button>
          </div>
        )}
        {shared && shared.conflictCount > 0 && (
          <div className="notice conflict" role="alert">
            {shared.conflictCount === 1 ? "One change conflicts" : `${shared.conflictCount} changes conflict`} with the server's.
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
                open them there, or open the desktop's libraries from its Showcase folder. Libraries you open from its
                EMFStore server stay on this device: you can edit and save them without a connection, and commit later.
              </p>
            </div>
          )}
        <footer role="status">{busy ? "Working…" : status}</footer>
      </main>
      {dialog}
    </div>
  );
}
