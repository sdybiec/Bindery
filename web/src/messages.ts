// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

import { EDocumentError, type EDocumentCode, type EDocumentErrorInfo } from "./errors.ts";

/** `{name}`, or `{name:singular/plural}` for a word that depends on the number `name`. */
const PLACEHOLDER = /\{(\w+)(?::([^/}]*)\/([^}]*))?\}/g;

const byCode = new Map<string, EDocumentErrorInfo>(Object.values(EDocumentError).map((e) => [e.code, e]));

/** The catalog entry for a code such as `EDOC-101`, or undefined for a code the catalog doesn't have. */
export function errorInfo(code: EDocumentCode | string): EDocumentErrorInfo | undefined {
  return byCode.get(code);
}

/**
 * Replaces each `{name}` in `template` with the matching value, and each `{name:singular/plural}` with the singular form
 * when the value is the number 1 and the plural form otherwise (03-errors.md, Localizable messages). A placeholder
 * without a value is left as written, so a missing value shows up in testing rather than as a blank. Matches Java's
 * `EDocumentMessages.fill`.
 */
export function fill(template: string, values: Readonly<Record<string, unknown>>): string {
  return template.replace(PLACEHOLDER, (whole: string, name: string, singular?: string, plural?: string) => {
    const value = values[name];
    if (value === undefined || value === null) {
      return whole;
    }
    if (singular !== undefined) {
      return isOne(value) ? singular : (plural ?? "");
    }
    return String(value);
  });
}

/** The message for an error, with `values` filled in. `{uri}` takes the document's display name (Message voice, rule 2). */
export function message(error: EDocumentErrorInfo, values: Readonly<Record<string, unknown>>): string {
  return fill(error.message, values);
}

/** The recovery text for an error, with `values` filled in. */
export function recovery(error: EDocumentErrorInfo, values: Readonly<Record<string, unknown>>): string {
  return fill(error.recovery, values);
}

function isOne(value: unknown): boolean {
  if (typeof value === "number" || typeof value === "bigint") {
    return Number(value) === 1;
  }
  return String(value).trim() === "1";
}
