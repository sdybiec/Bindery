// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// The showcase's sample library, made with the EDocument API as the desktop showcase makes it (SampleLibraries):
// New with a model, then the covers as attachments (FS-04), then Save.
import { SetCommand } from "@emf-sapwood/edit";
import type { EDocument, EDocumentEngines } from "@humanfactor/bindery-web";
import { feature, items, make, registerLibrary } from "./model.ts";

const COVERS = import.meta.glob("../../com.humanfactor.emf.bindery.examples.showcase/samples/covers/*.png", {
  query: "?url",
  import: "default",
  eager: true,
}) as Record<string, string>;

interface Sample {
  readonly title: string;
  readonly author: string;
  readonly year: number;
  readonly cover: string;
  readonly summary: string;
}

const CLASSICS: readonly Sample[] = [
  { title: "Pride and Prejudice", author: "Jane Austen", year: 1813, cover: "pride-and-prejudice.png",
    summary: "Elizabeth Bennet and Mr. Darcy misjudge each other, then don't." },
  { title: "Emma", author: "Jane Austen", year: 1815, cover: "emma.png",
    summary: "A matchmaker learns to mind her own heart." },
  { title: "Frankenstein", author: "Mary Shelley", year: 1818, cover: "frankenstein.png",
    summary: "A scientist makes a creature and abandons it." },
  { title: "Jane Eyre", author: "Charlotte Brontë", year: 1847, cover: "jane-eyre.png",
    summary: "A governess, a locked attic, and a choice of her own." },
  { title: "Moby-Dick", author: "Herman Melville", year: 1851, cover: "moby-dick.png",
    summary: "A captain hunts the whale that maimed him." },
  { title: "Middlemarch", author: "George Eliot", year: 1871, cover: "middlemarch.png",
    summary: "A provincial town, a dozen ambitions." },
  { title: "Adventures of Huckleberry Finn", author: "Mark Twain", year: 1884, cover: "huckleberry-finn.png",
    summary: "Huck and Jim go down the Mississippi on a raft." },
  { title: "Dracula", author: "Bram Stoker", year: 1897, cover: "dracula.png",
    summary: "Letters and diaries track a count to London." },
];

async function coverBytes(file: string): Promise<Uint8Array> {
  const url = Object.entries(COVERS).find(([path]) => path.endsWith(`/${file}`))?.[1];
  if (url === undefined) throw new Error(`The showcase's cover ${file} is missing`);
  return new Uint8Array(await (await fetch(url)).arrayBuffer());
}

/** Creates the eight classics with their covers at `uri`, saves them, and returns the document open. */
export async function createClassics(engines: EDocumentEngines, uri: string): Promise<EDocument> {
  await registerLibrary();
  const library = make("Library", { name: "Classics" });
  const authors = new Map<string, any>();
  for (const sample of CLASSICS) {
    const book = make("Book", { title: sample.title, year: sample.year, summary: sample.summary });
    let author = authors.get(sample.author);
    if (author === undefined) {
      author = make("Author", { name: sample.author });
      authors.set(sample.author, author);
      (library.eGet(feature(library, "authors")) as any).add(author);
    }
    (book.eGet(feature(book, "authors")) as any).add(author);
    (library.eGet(feature(library, "books")) as any).add(book);
  }
  library.eSet(feature(library, "featured"), items(library.eGet(feature(library, "books")))[4]);
  const document = await engines.create(uri, library, { confirm: async () => true });
  try {
    const books = items(document.root.eGet(feature(document.root, "books")));
    for (let i = 0; i < CLASSICS.length; i++) {
      const sample = CLASSICS[i];
      const value = await document.attachments!.create(await coverBytes(sample.cover), "image/png", sample.cover);
      document.commandStack.execute(new SetCommand(document.editingDomain, books[i], feature(books[i], "cover"), value));
    }
    await document.save();
    document.commandStack.flush();
    return document;
  } catch (error) {
    await document.close("discard");
    throw error;
  }
}
