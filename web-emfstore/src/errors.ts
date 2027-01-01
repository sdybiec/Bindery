// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The EDOC exceptions for what the browser client of EMFStore reports (05-browser.md, EMFStore engine, Errors).
import type { EObject } from "@emf-sapwood/core";
import {
  attachmentValues,
  displayName,
  EDocumentError,
  type EDocumentEngine,
  type EDocumentErrorInfo,
  EDocumentException,
  type EDocumentOptions,
} from "@humanfactor/bindery-web";
import { CopyInUseError, ModelChangedError, ServerError, UnknownModelError } from "emfstore-web-client";

/** What a server before EMFStore 2.16.2 says with status 503 when it isn't in maintenance, which has the operator's own words. */
const OTHERS_COMMIT = ["Too many others commit. Try again", "Others commit all the time. Try again"];

/** Asks before a model with attachments is stored without their content, which this engine doesn't have (EDOC-801). */
export async function confirmWithoutAttachments(
  root: EObject,
  uri: string,
  target: EDocumentEngine,
  options: EDocumentOptions,
): Promise<void> {
  if (attachmentValues([root]).length > 0) {
    const values = { target: target.name, feature: "attachments", uri: displayName(uri) };
    const warning = new EDocumentException(EDocumentError.FEATURE_NOT_CARRIED, values);
    if (options.confirm === undefined || !(await options.confirm(warning.diagnostic))) {
      throw warning;
    }
  }
}

export function failure(
  e: unknown,
  uri: string,
  server: string,
  permission: "read" | "write",
  otherwise: EDocumentErrorInfo = EDocumentError.SAVE_FAILED,
): EDocumentException {
  if (e instanceof EDocumentException) {
    return e;
  }
  const name = displayName(uri);
  const detail = String((e as { message?: unknown })?.message ?? e).replace(/\.$/, "");
  const as = (error: EDocumentErrorInfo, values: Record<string, unknown>) =>
    new EDocumentException(error, { uri: name, server, ...values }, { cause: e });
  // a local copy with changes that were made with a model the app doesn't have any more
  const unknown = e instanceof ModelChangedError ? e.cause : e;
  if (unknown instanceof UnknownModelError) {
    return as(EDocumentError.UNKNOWN_CONTENT_TYPE, { nsUri: unknown.packages.join(", ") });
  }
  if (e instanceof CopyInUseError) {
    return as(EDocumentError.OPEN_IN_ANOTHER_WINDOW, {});
  }
  if (e instanceof ServerError) {
    switch (e.status) {
      case 0:
      case 502:
      case 504:
        return as(EDocumentError.SERVER_UNREACHABLE, {});
      case 401:
        return as(EDocumentError.SIGN_IN_NEEDED, {});
      case 403:
        return as(EDocumentError.ACCESS_DENIED, { permission });
      case 404:
        return as(EDocumentError.NOT_FOUND, {});
      case 409:
        return as(EDocumentError.OUT_OF_DATE, {});
      case 410:
        return as(EDocumentError.DIFFERENT_HISTORY, {});
      case 423:
        return as(EDocumentError.BUSY, {});
      case 503:
        if (OTHERS_COMMIT.includes(detail)) {
          return as(EDocumentError.BUSY, {});
        }
        return as(EDocumentError.IN_MAINTENANCE, { detail });
    }
  }
  return as(otherwise, { detail });
}
