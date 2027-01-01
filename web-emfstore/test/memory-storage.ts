// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

import type { CopyStorage } from "emfstore-web-client";

/** What a browser keeps on the device, as text, so that only plain data survives. Node.js has no such storage. */
export class MemoryStorage implements CopyStorage {
  #values = new Map<string, string>();
  #locks = new Set<string>();
  isFull = false;
  /** What each write waits for. */
  before: () => Promise<void> = () => Promise.resolve();

  async get(key: string): Promise<unknown> {
    const text = this.#values.get(key);
    return text === undefined ? undefined : JSON.parse(text);
  }

  async keys(prefix: string): Promise<string[]> {
    return [...this.#values.keys()].filter((each) => each.startsWith(prefix));
  }

  async put(values: ReadonlyMap<string, unknown>): Promise<void> {
    await this.before();
    if (this.isFull && [...values.values()].some((each) => each !== undefined)) {
      throw new Error("The disk is full");
    }
    for (const [key, value] of values) {
      if (value === undefined) {
        this.#values.delete(key);
      } else {
        this.#values.set(key, JSON.stringify(value));
      }
    }
  }

  async lock(name: string): Promise<(() => void) | null> {
    if (this.#locks.has(name)) {
      return null;
    }
    this.#locks.add(name);
    return () => this.#locks.delete(name);
  }

  /** Changes a text in everything that is stored. */
  replace(text: string, by: string): void {
    this.#values.forEach((value, key) => this.#values.set(key, value.replaceAll(text, by)));
  }

  /** What a page finds that is loaded after all others ended without closing anything. */
  afterCrash(): MemoryStorage {
    const result = new MemoryStorage();
    result.#values = new Map(this.#values);
    return result;
  }
}
