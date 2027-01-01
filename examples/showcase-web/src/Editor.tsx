// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// The library editor: a tree of the library's books and authors, and the selected element's properties, edited with
// commands on the document's command stack, so Undo, Redo and Save work as in the desktop editor.
import { useEffect, useState } from "react";
import { type EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { useEList, useFeature } from "@emf-sapwood/react";
import type { EDocument, EDocumentAttachment } from "@humanfactor/bindery-web";
import { feature, items, label } from "./model.ts";

const PAGE = 100;

export function Editor(props: { document: EDocument; revision: number; onError: (error: unknown) => void }) {
  const { document } = props;
  const [selection, setSelection] = useState<EObject | null>(document.root);
  useEffect(() => setSelection(document.root), [document]);
  return (
    <div className="editor">
      <div className="tree" role="tree" aria-label={`${document.displayName} contents`}>
        <Tree document={document} selection={selection} select={setSelection} revision={props.revision}
          onError={props.onError} />
      </div>
      <div className="properties" aria-label="Properties">
        {selection === null ? <p className="hint">Select a book or an author.</p> : (
          <Properties key={(selection as any).eID ?? label(selection)} document={document} object={selection}
            onError={props.onError} />
        )}
      </div>
    </div>
  );
}

function stateOf(document: EDocument, object: EObject): string | null {
  const state = document.objectState(object);
  return state === null || state === "CLEAN" ? null : state.toLowerCase().replace("_", " ");
}

function Row(props: { document: EDocument; object: EObject; depth: number; selected: boolean; select: () => void }) {
  useFeature(props.object, props.object.eClass().name === "Book" ? "title" : "name");
  const state = stateOf(props.document, props.object);
  return (
    <div role="treeitem" aria-selected={props.selected} className={`row depth-${props.depth}${props.selected ? " selected" : ""}`}
      onClick={props.select}>
      <span className={`icon ${(props.object.eClass().name ?? "").toLowerCase()}`} aria-hidden="true" />
      {label(props.object)}
      {state && <span className={`state ${state.replace(" ", "-")}`}>{state}</span>}
    </div>
  );
}

function Tree(props: {
  document: EDocument;
  selection: EObject | null;
  select: (object: EObject) => void;
  revision: number;
  onError: (error: unknown) => void;
}) {
  const { document } = props;
  const root = document.root;
  const books = useEList<EObject>(root, "books");
  const authors = useEList<EObject>(root, "authors");
  const [shown, setShown] = useState(PAGE);
  return (
    <>
      <Row document={document} object={root} depth={0} selected={props.selection === root} select={() => props.select(root)} />
      <div className="group">Books ({books.length})</div>
      {document.partitions === undefined
        ? books.map((book, i) => (
            <Row key={i} document={document} object={book} depth={1} selected={props.selection === book}
              select={() => props.select(book)} />
          ))
        : books.slice(0, shown).map((_, i) => (
            <PartitionedBook key={i} document={document} index={i} selection={props.selection} select={props.select}
              onError={props.onError} />
          ))}
      {document.partitions !== undefined && shown < books.length && (
        <button type="button" className="more" onClick={() => setShown(shown + PAGE)}>
          Show {Math.min(PAGE, books.length - shown)} More Books
        </button>
      )}
      <div className="group">Authors ({authors.length})</div>
      {authors.map((author, i) => (
        <Row key={i} document={document} object={author} depth={1} selected={props.selection === author}
          select={() => props.select(author)} />
      ))}
    </>
  );
}

/** A book of a library opened with an eviction budget: its partition is loaded when the row is shown. */
function PartitionedBook(props: {
  document: EDocument;
  index: number;
  selection: EObject | null;
  select: (object: EObject) => void;
  onError: (error: unknown) => void;
}) {
  const [book, setBook] = useState<EObject | null>(null);
  useEffect(() => {
    let live = true;
    props.document.partitions!.getAt(props.document.root, "books", props.index)
      .then((loaded) => live && setBook(loaded), props.onError);
    return () => { live = false; };
  }, [props.document, props.index]);
  if (book === null) return <div className="row depth-1 loading">Loading…</div>;
  return <Row document={props.document} object={book} depth={1} selected={props.selection === book}
    select={() => props.select(book)} />;
}

function set(document: EDocument, object: EObject, name: string, value: unknown) {
  document.commandStack.execute(new SetCommand(document.editingDomain, object, feature(object, name), value));
}

function TextProperty(props: { document: EDocument; object: EObject; name: string; label: string; multiline?: boolean; number?: boolean }) {
  const value = useFeature<unknown>(props.object, props.name);
  const shown = value === null || value === undefined ? "" : String(value);
  const [text, setText] = useState(shown);
  useEffect(() => setText(shown), [shown]);
  const commit = () => {
    if (text === shown) return;
    const next = props.number ? (text.trim() === "" ? 0 : Number.parseInt(text, 10)) : text;
    if (props.number && Number.isNaN(next)) {
      setText(shown);
      return;
    }
    set(props.document, props.object, props.name, next);
  };
  const common = {
    value: text,
    disabled: props.document.isReadOnly,
    onChange: (event: { target: { value: string } }) => setText(event.target.value),
    onBlur: commit,
  };
  return (
    <label>
      {props.label}
      {props.multiline
        ? <textarea rows={3} {...common} />
        : <input {...common} inputMode={props.number ? "numeric" : undefined}
            onKeyDown={(event) => event.key === "Enter" && commit()} />}
    </label>
  );
}

function Properties(props: { document: EDocument; object: EObject; onError: (error: unknown) => void }) {
  const { document, object } = props;
  const type = object.eClass().name;
  return (
    <form className="form" onSubmit={(event) => event.preventDefault()}>
      <h2>{type}</h2>
      {type === "Library" && <TextProperty document={document} object={object} name="name" label="Name" />}
      {type === "Author" && <TextProperty document={document} object={object} name="name" label="Name" />}
      {type === "Book" && (
        <>
          <Cover document={document} book={object} onError={props.onError} />
          <TextProperty document={document} object={object} name="title" label="Title" />
          <TextProperty document={document} object={object} name="isbn" label="ISBN" />
          <TextProperty document={document} object={object} name="year" label="Year" number />
          <TextProperty document={document} object={object} name="summary" label="Summary" multiline />
          <p className="related">
            By {items(object.eGet(feature(object, "authors"))).map((author: EObject) => label(author).replace(/^Author /, "")).join(", ") || "no one yet"}
          </p>
        </>
      )}
      {type === "Author" && (
        <p className="related">
          Wrote {items(object.eGet(feature(object, "books"))).map((book: EObject) => label(book).replace(/^Book /, "")).join(", ") || "nothing yet"}
        </p>
      )}
    </form>
  );
}

/** A book's cover: an attachment (FS-04), read from the document's attachment content and replaced with a new one. */
function Cover(props: { document: EDocument; book: EObject; onError: (error: unknown) => void }) {
  const { document, book } = props;
  const value = useFeature<EDocumentAttachment | null>(book, "cover");
  const [url, setUrl] = useState<string | null>(null);
  const [missing, setMissing] = useState(false);
  useEffect(() => {
    let created: string | null = null;
    setUrl(null);
    setMissing(false);
    if (value && document.attachments) {
      document.attachments.read(value).then((blob) => {
        created = URL.createObjectURL(blob);
        setUrl(created);
      }, () => setMissing(true));
    }
    return () => { if (created) URL.revokeObjectURL(created); };
  }, [value, document]);
  const replace = async (file: File | undefined) => {
    if (!file || !document.attachments) return;
    try {
      const created = await document.attachments.create(file, file.type || null, file.name);
      set(document, book, "cover", created);
    } catch (error) {
      props.onError(error);
    }
  };
  return (
    <div className="cover">
      {url ? <img src={url} alt={`Cover of ${String(book.eGet(feature(book, "title")) ?? "the book")}`} />
        : <div className="no-cover">{missing ? "Cover content isn't here" : !value ? "No cover" : document.attachments ? "Loading cover…" : "Covers on EMFStore show on the desktop only"}</div>}
      {document.attachments && !document.isReadOnly && (
        <label className="button">
          Replace Cover…
          <input type="file" accept="image/*" hidden onChange={(event) => void replace(event.target.files?.[0])} />
        </label>
      )}
    </div>
  );
}
